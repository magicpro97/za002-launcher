package com.magicpro97.za002launcher.logsync

import android.system.Os
import android.system.OsConstants
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import com.magicpro97.za002launcher.domain.logsync.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val MAX_STATE_BYTES = 512 * 1024

/** Local-only identity evidence, never serialized to the diagnostic payload. */
internal data class LogIdentity(val id: LocalLogSegmentId, val device: Long, val inode: Long,
    val anchorBytes: Int, val anchorHash: String, val lastLength: Long)
internal data class SyncPending(val plan: DiagnosticPlan, val destinationGeneration: String,
    val versionCode: Int, val versionName: String, val sourceRevision: String, val attempted: Boolean = false)
internal data class SyncStored(
    val enabled: Boolean = false, val destination: String? = null, val paused: Boolean = false,
    val ownedModes: Int = 0, val destinationGeneration: String? = null, val acquisitionPending: Boolean = false,
    val cursor: LogSyncCursor? = null, val identities: List<LogIdentity> = emptyList(),
    val pending: SyncPending? = null, val acceptedAt: Long? = null, val gaps: Int = 0,
    val lastBatchStartedAtMs: Long? = null, val consentMutation: String? = null,
)

/** Public SDK directory verification; no private/Linux-only numeric open flags. */
internal fun syncDiagnosticDirectory(directory: File) {
    val descriptor = Os.open(directory.path, OsConstants.O_RDONLY, 0)
    try {
        check(OsConstants.S_ISDIR(Os.fstat(descriptor).st_mode)) { "Diagnostic state parent is not a directory" }
        Os.fsync(descriptor)
    } finally {
        Os.close(descriptor)
    }
}

/** Explicit durable local replacement. No AtomicFile void finishWrite acknowledgement. */
internal class DurableDiagnosticState(
    private val dir: File,
    private val syncFile: (java.io.FileDescriptor) -> Unit = { it.sync() },
    private val replace: (File, File) -> Unit = { from, to ->
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    },
    private val syncDirectory: (File) -> Unit = ::syncDiagnosticDirectory,
) {
    private val state = File(dir, "diagnostic-sync-v1.json")
    private val temporary = File(dir, "diagnostic-sync-v1.json.pending")

    fun read(): ByteArray? {
        if (temporary.exists()) error("Interrupted diagnostic state replacement")
        if (!state.exists()) return null
        return readBounded(state)
    }

    private fun readBounded(file: File): ByteArray = file.inputStream().use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            check(n > 0 && out.size() + n <= MAX_STATE_BYTES)
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }

    /** Uncertain stages never authorize an external action. A leftover pending file vetoes restart. */
    fun write(bytes: ByteArray): Boolean = try {
        require(bytes.isNotEmpty() && bytes.size <= MAX_STATE_BYTES)
        temporary.outputStream().use { output ->
            output.write(bytes)
            output.flush()
            syncFile(output.fd)
        }
        // Make the recovery veto entry durable before attempting replacement.
        syncDirectory(dir)
        replace(temporary, state)
        syncDirectory(dir)
        check(!temporary.exists() && readBounded(state).contentEquals(bytes))
        true
    } catch (_: Exception) {
        // Do not delete a surviving pending marker and reveal old consent after a failure.
        false
    }
}

/** One bounded atomic app-private file. Coordinator serializes local state writes only. */
internal class DiagnosticSyncStore(dir: File, private val durable: DurableDiagnosticState = DurableDiagnosticState(dir)) {
    fun load(): SyncStored {
        val bytes = durable.read() ?: return SyncStored()
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val identities = json.getJSONArray("identities").let { array ->
            require(array.length() <= 128)
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                LogIdentity(id(o), o.getLong("device"), o.getLong("inode"), o.getInt("anchorBytes"),
                    o.getString("anchorHash"), o.getLong("length"))
            }
        }
        val pending = json.optJSONObject("pending")?.let { o ->
            val chunk = DiagnosticChunk(o.getString("id"), o.getString("payload"), o.getInt("records"), o.getString("digest"))
            require(chunk.id.matches(Regex("[a-f0-9]{64}")) && chunk.payloadSha256.matches(Regex("[a-f0-9]{64}")))
            require(chunk.payload.length <= LOG_SYNC_MAX_RECORDS * (LOG_SYNC_MAX_LINE_BYTES + 1))
            require(chunk.records in 1..LOG_SYNC_MAX_RECORDS && validDiagnosticChunk(chunk))
            val plan = DiagnosticPlan(cursor(o.getJSONObject("start")), cursor(o.getJSONObject("next")), chunk)
            require(validDiagnosticPlan(plan))
            val generation = o.getString("destinationGeneration")
            val versionCode = o.getInt("versionCode")
            val versionName = o.getString("versionName")
            val sourceRevision = o.getString("sourceRevision")
            require(generation.matches(Regex("[a-f0-9]{32}")) && diagnosticPackageBytes(chunk, versionCode, versionName, sourceRevision) != null)
            SyncPending(plan, generation, versionCode, versionName, sourceRevision, o.getBoolean("attempted"))
        }
        val committed = json.optJSONObject("cursor")?.let(::cursor)
        require(pending == null || pending.plan.start == committed)
        val generation = json.optString("destinationGeneration").takeUnless { it.isEmpty() }
        val modes = json.optInt("ownedModes", 0)
        require(modes in 0..3 && (generation == null || generation.matches(Regex("[a-f0-9]{32}"))))
        require(pending == null || pending.attempted || generation == pending.destinationGeneration)
        return SyncStored(enabled = json.getBoolean("enabled"),
            destination = json.optString("destination").takeUnless { it.isEmpty() },
            paused = json.getBoolean("paused"), ownedModes = modes, destinationGeneration = generation,
            acquisitionPending = json.optBoolean("acquisitionPending", false),
            cursor = committed, identities = identities, pending = pending,
            acceptedAt = if (json.has("acceptedAt")) json.getLong("acceptedAt") else null, gaps = json.optInt("gaps", 0),
            lastBatchStartedAtMs = if (json.has("lastBatchStartedAtMs")) json.getLong("lastBatchStartedAtMs").takeIf { it in 0..Long.MAX_VALUE - 900_000L } else null,
            consentMutation = json.optString("consentMutation").takeUnless { it.isEmpty() }?.also { require(it.matches(Regex("[a-f0-9]{32}"))) })
    }

    fun save(value: SyncStored): Boolean {
        return try {
            val json = JSONObject().put("enabled", value.enabled).put("destination", value.destination ?: "")
                .put("paused", value.paused).put("gaps", value.gaps)
                .put("consentMutation", value.consentMutation ?: "").put("ownedModes", value.ownedModes).put("destinationGeneration", value.destinationGeneration ?: "")
                .put("acquisitionPending", value.acquisitionPending)
            value.cursor?.let { json.put("cursor", encodeCursor(it)) }
            val identities = JSONArray()
            value.identities.forEach { i ->
                identities.put(encodeId(i.id).put("device", i.device).put("inode", i.inode)
                    .put("anchorBytes", i.anchorBytes).put("anchorHash", i.anchorHash).put("length", i.lastLength))
            }
            json.put("identities", identities)
            value.acceptedAt?.let { json.put("acceptedAt", it) }
            value.lastBatchStartedAtMs?.let { json.put("lastBatchStartedAtMs", it) }
            value.pending?.let { p ->
                val chunk = requireNotNull(p.plan.chunk)
                json.put("pending", JSONObject().put("id", chunk.id).put("payload", chunk.payload)
                    .put("records", chunk.records).put("digest", chunk.payloadSha256)
                    .put("start", encodeCursor(p.plan.start)).put("next", encodeCursor(p.plan.next))
                    .put("attempted", p.attempted).put("destinationGeneration", p.destinationGeneration)
                    .put("versionCode", p.versionCode).put("versionName", p.versionName).put("sourceRevision", p.sourceRevision))
            }
            val bytes = json.toString().toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_STATE_BYTES && value.identities.size <= 128)
            durable.write(bytes)
        } catch (_: Exception) {
            false
        }
    }

    private fun encodeId(id: LocalLogSegmentId) = JSONObject().put("name", id.name).put("generation", id.generation)
    private fun id(o: JSONObject) = LocalLogSegmentId(o.getString("name"), o.getString("generation"))
    private fun encodeCursor(cursor: LogSyncCursor) = encodeId(cursor.segment)
        .put("offset", cursor.offset).put("discarding", cursor.discardingOversize)
    private fun cursor(o: JSONObject) = LogSyncCursor(id(o), o.getLong("offset"), o.getBoolean("discarding"))
}
