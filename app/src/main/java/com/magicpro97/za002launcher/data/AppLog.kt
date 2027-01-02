package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import java.util.concurrent.atomic.AtomicBoolean
import com.magicpro97.za002launcher.work.StorageQuota
import com.magicpro97.za002launcher.work.pruneFiles
import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A log line summarises the reply, it never copies it: the result field is cut at this many chars. */
internal const val LOG_RESULT_MAX = 200

/** Logs are kept 30 days, then pruned. */
private const val LOG_SEGMENT_BYTES = 4L * 1024 * 1024

internal const val LOG_RETENTION_MS = 30L * 24 * 60 * 60 * 1000

/**
 * The chunk a line lands in: `app-yyyyMMdd.log` on the local clock. One file per day, so a whole
 * day of probe data survives a crash and the owner can hand over a single file.
 * Pure, so the day boundary is pinned by a test instead of by waiting a day.
 */
internal fun logChunkName(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
    val t = at.atZone(zone)
    return "app-%04d%02d%02d.log".format(t.year, t.monthValue, t.dayOfMonth)
}

/** True when a file that old is past the 30-day window and gets deleted. Pure, for the test. */
internal fun logExpired(ageMs: Long): Boolean = ageMs > LOG_RETENTION_MS

/**
 * Strict allowlist of critical crash/lifecycle/capture lines that flush immediately to the
 * Downloads mirror; all routine telemetry/heartbeat lines coalesce on [MIRROR_COALESCE_MS].
 */
internal fun isUrgentMirrorLine(body: String): Boolean =
    body.startsWith("FATAL ") ||
        body.startsWith("tag=carprobe cap ") ||
        body.startsWith("tag=carprobe cam ") ||
        body.startsWith("tag=carprobe usb can first ") ||
        body.startsWith("tag=carprobe boot ") ||
        body.startsWith("tag=carprobe restore ")

/**
 * Append-only app log under `filesDir/logs`, chunked per day and pruned to 30 days whenever a new
 * chunk opens. One short line per API attempt — ISO time, level, provider, HTTP status or
 * exception class, latency, lat/lon at 3 decimals, result. Never the key, the URL or the body.
 *
 * Admitted urgent lines mirror immediately; routine lines coalesce on append (not on a timer), because the process is
 * killed without notice on this unit and the private file is unreadable off-device: the mirror is
 * the only copy the owner can pull over ssh. A failed mirror is logcat-only, once per distinct
 * reason, so it can never append to the log it is copying.
 */
@Singleton
class AppLog internal constructor(
    private val dir: File,
    private val executor: BoundedLogExecutor?,
    private val mirror: ((name: String, file: File) -> String?)?,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        dir = File(context.filesDir, "logs"),
        executor = BoundedLogExecutor(),
        mirror = LogMirror(context)::mirror,
    )

    constructor(
        dir: File,
        mirror: ((name: String, file: File) -> String?)? = null,
    ) : this(dir, executor = null, mirror = mirror)

    private var lastMirrorError: String? = null
    private var lastMirrorAtMs: Long = 0L
    private var unmirroredCount: Int = 0

    fun write(
        level: String,
        provider: String,
        status: String,
        latencyMs: Long,
        lat: Double,
        lon: Double,
        result: String,
    ) {
        enqueue(
            "$level provider=$provider status=$status latencyMs=$latencyMs " +
                (if (level == "INFO") "lat=${"%.3f".format(lat)} lon=${"%.3f".format(lon)} " else "") +
                "result=${result.take(LOG_RESULT_MAX)}",
        )
    }

    /** One car-probe line: `ISO tag=carprobe <text>` in the same day chunk. */
    @Volatile internal var currentFile: File? = null
        private set

    fun writeProbe(text: String) = enqueue("tag=carprobe $text")

    private val journal by lazy { DiagnosticJournal(File(dir.parentFile, "diagnostic-sync-records")) }
    @Volatile private var capture: DiagnosticCapture? = null
    private val typedPending = AtomicBoolean(false)
    internal val currentDiagnosticFileName: String? get() = if (capture == null) null else journal.currentFileName
    internal fun setDiagnosticCapture(value: DiagnosticCapture?) { capture = value }
    /** Opaque generation identity for optional producer deduplication only; never log it. */
    internal fun diagnosticCaptureIdentity(): Any? = capture

    /** Preserve raw local log and attach at most ONE typed record to the existing IO queue. */
    internal fun writeDiagnostic(marker: DiagnosticMarker, rawText: String = marker.probeText()) {
        val active = capture
        if (active == null || !typedPending.compareAndSet(false, true)) {
            writeProbe(rawText)
            return
        }
        submitTyped(active, marker, "tag=carprobe $rawText")
    }

    /** Optional availability evidence: share the existing single slot even without capture.
     * No fallback queue on contention, no retry; reject a capture boundary change. */
    internal fun tryWriteOptionalDiagnostic(marker: DiagnosticMarker, expectedCapture: Any?, ownerCurrent: () -> Boolean = { true }): Boolean {
        val active = capture
        if (active !== expectedCapture || !ownerCurrent() || !typedPending.compareAndSet(false, true)) return false
        if (capture !== active || !ownerCurrent()) {
            typedPending.set(false)
            return false
        }
        // Admission was current. It is now a historical observation, not a current state claim.
        return submitTyped(active, marker, "tag=carprobe ${marker.probeText()}", urgent = false)
    }

    /** The typed slot is already acquired; release it on rejection or worker completion.
     * Raw and typed records share one bounded FIFO; no alternate path on overflow. */
    private fun submitTyped(
        active: DiagnosticCapture?,
        marker: DiagnosticMarker,
        body: String,
        urgent: Boolean = isUrgentMirrorLine(body),
    ): Boolean {
        val now = Instant.now()
        val afterAppend = {
            if (active != null && capture === active) runCatching { journal.append(active, marker, now) }
            Unit
        }
        return try {
            val exec = executor
            if (exec != null) {
                val admitted = exec.submitWithCompletion(now, body, urgent, ::append, afterAppend) {
                    typedPending.set(false)
                }
                if (!admitted) typedPending.set(false)
                admitted
            } else {
                try {
                    append(now, body, forceMirror = urgent)
                    afterAppend()
                    true
                } finally {
                    typedPending.set(false)
                }
            }
        } catch (_: RuntimeException) {
            typedPending.set(false)
            false
        }
    }

    /**
     * Synchronously appends and mirrors an uncaught crash stack trace on the calling thread before
     * the process terminates (the background `applog-io` daemon thread would otherwise be killed
     * before flushing).
     */
    fun writeCrashSync(threadName: String, throwable: Throwable) {
        val trace = throwable.stackTraceToString().trimEnd().replace("\r\n", "\n")
        append(
            Instant.now(),
            "FATAL thread=$threadName ${throwable.javaClass.name}: ${throwable.message}\n$trace",
            forceMirror = true,
        )
    }

    private fun enqueue(body: String) {
        val now = Instant.now()
        val urgent = isUrgentMirrorLine(body)
        val exec = executor
        if (exec != null) exec.submit(now, body, urgent, ::append) else append(now, body, forceMirror = urgent)
    }

    /**
     * Append one physical line, rolling to a new day (and pruning) first when the day changed.
     *
     * On the async production executor, burst lines (such as the 60-key `settings ns=` startup
     * dump) coalesce mirror copies every 8 seconds (or every 24 lines), drastically
     * reducing flash wear and `MediaProvider` IPC during 8–10 h/day operation while still mirroring
     * urgent lifecycle/CAN/ADAS/crash events immediately. Synchronous unit-test instances
     * (`executor == null`) always mirror every line.
     */
    @Synchronized
    private fun append(now: Instant, body: String, forceMirror: Boolean = false) {
        runCatching {
            val base = logChunkName(now)
            val line = "${DateTimeFormatter.ISO_INSTANT.format(now)} $body\n".toByteArray()
            if (line.size > LOG_SEGMENT_BYTES) return
            val file = synchronized(StorageQuota.LOGS) {
                dir.mkdirs()
                val stem = base.removeSuffix(".log")
                val newest = dir.listFiles()?.mapNotNull { candidate ->
                    when {
                        candidate.name == base -> 0
                        candidate.name.startsWith("$stem-") && candidate.extension == "log" ->
                            candidate.nameWithoutExtension.removePrefix("$stem-").toIntOrNull()
                        else -> null
                    }
                }?.maxOrNull() ?: 0
                fun segment(index: Int) = File(dir, if (index == 0) base else "$stem-$index.log")
                val current = segment(newest)
                val target = if (current.length() + line.size > LOG_SEGMENT_BYTES) segment(newest + 1) else current
                if (!StorageQuota.LOGS.pruneFiles(dir, now.toEpochMilli(), line.size.toLong(), target).allowed) return
                target.appendBytes(line)
                currentFile = target
                target
            }
            val name = file.name
            unmirroredCount++
            val nowMs = now.toEpochMilli()
            val shouldMirror = executor == null || forceMirror ||
                unmirroredCount >= MIRROR_COALESCE_LINES ||
                nowMs - lastMirrorAtMs >= MIRROR_COALESCE_MS
            if (shouldMirror) {
                unmirroredCount = 0
                lastMirrorAtMs = nowMs
                mirror?.invoke(name, file)?.let { reason ->
                    // One line per distinct failure: the mirror cannot log into the file it mirrors.
                    if (reason != lastMirrorError) {
                        lastMirrorError = reason
                        Log.w(ADDRESS_LOG, "log mirror failed: $reason")
                    }
                } ?: run { lastMirrorError = null }
            }
        }.onFailure { Log.w(ADDRESS_LOG, "log write failed: ${it.message}") }
    }

    companion object {
        internal const val MIRROR_COALESCE_MS = 8_000L
        internal const val MIRROR_COALESCE_LINES = 24
    }
}
