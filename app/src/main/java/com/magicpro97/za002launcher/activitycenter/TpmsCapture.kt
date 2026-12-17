package com.magicpro97.za002launcher.activitycenter

import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

enum class TireTestPhase(val label: String) {
    BASELINE("Mốc nền"), DEFLATE("Xả thử"), RESTORE("Phục hồi"),
}

data class TpmsDiagnosticDevice(
    val mac: String,
    val sid: Int?,
    val name: String?,
    val classification: String,
    val reason: String?,
    val count: Long,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val rssiMin: Int,
    val rssiMedian: Int,
    val rssiMax: Int,
    val changes: List<String>,
)

private data class AdKey(val type: Int?, val id: String?, val occurrence: Int)

internal class TireDeflateDiff {
    private data class DeviceKey(val sessionId: String, val mac: String, val sid: Int?)
    private class Observation(val firstSeen: Long) {
        var lastSeen = firstSeen
        var count = 0L
        var name: String? = null
        var classification: TpmsClassification = TpmsClassification.Unknown
        val rssi = sortedMapOf<Int, Long>()
        val frames = mutableMapOf<TireTestPhase, Map<AdKey, AdStructure>>()
    }

    private val observations = linkedMapOf<DeviceKey, Observation>()

    fun record(
        sessionId: String, phase: TireTestPhase, ad: RawBleAdvertisement, receivedAt: Long,
        structures: List<AdStructure>, classification: TpmsClassification,
    ) {
        val key = DeviceKey(sessionId, ad.macAddress, ad.sid)
        val seen = observations.getOrPut(key) { Observation(receivedAt) }
        seen.lastSeen = receivedAt
        seen.count++
        seen.name = ad.deviceName ?: seen.name
        if (classification !is TpmsClassification.Unknown || seen.classification is TpmsClassification.Unknown) {
            seen.classification = classification
        }
        seen.rssi.merge(ad.rssi, 1L, Long::plus)
        val occurrences = mutableMapOf<Pair<Int?, String?>, Int>()
        seen.frames[phase] = structures.associateBy { structure ->
            val id = structure.companyId?.let { "%04X".format(it) } ?: structure.uuid?.toString()
            val tuple = structure.type to id
            val occurrence = occurrences.getOrDefault(tuple, 0)
            occurrences[tuple] = occurrence + 1
            AdKey(structure.type, id, occurrence)
        }
    }

    fun devices(): List<TpmsDiagnosticDevice> = observations.entries
        .filter { it.value.classification !is TpmsClassification.VerifiedReading }
        .sortedWith(compareBy({ classificationPriority(it.value.classification) }, { -it.value.count }))
        .map { (key, observation) ->
            var total = 0L
            val median = observation.rssi.entries.first { (_, count) ->
                total += count
                total >= (observation.count + 1) / 2
            }.key
            TpmsDiagnosticDevice(
                key.mac, key.sid, observation.name, observation.classification.label(),
                observation.classification.reason(), observation.count, observation.firstSeen,
                observation.lastSeen, observation.rssi.firstKey(), median, observation.rssi.lastKey(),
                changes(observation.frames),
            )
        }

    private fun classificationPriority(classification: TpmsClassification) = when (classification) {
        is TpmsClassification.DiagnosticCandidate -> 0
        is TpmsClassification.KnownBackground -> 1
        else -> 2
    }

    private fun changes(frames: Map<TireTestPhase, Map<AdKey, AdStructure>>): List<String> {
        val baseline = frames[TireTestPhase.BASELINE] ?: return emptyList()
        val deflated = frames[TireTestPhase.DEFLATE]
        val restored = frames[TireTestPhase.RESTORE]
        if (deflated == null && restored == null) return emptyList()
        val changes = mutableListOf<Pair<Int, String>>()
        for (key in baseline.keys + deflated.orEmpty().keys + restored.orEmpty().keys) {
            val structures = listOf(baseline[key], deflated?.get(key), restored?.get(key))
            val samples = structures.map { it?.payload }
            val type = key.type?.let { "%02X".format(it) } ?: "SD"
            val label = "$type/${key.id ?: "–"}#${key.occurrence}"
            val lengths = samples.map { it?.size }
            if ((deflated != null && lengths[0] != lengths[1]) || (restored != null && lengths[0] != lengths[2])) {
                val display = lengths.joinToString(" → ") { it?.toString() ?: "thiếu" }
                changes += 0 to "$label · số byte $display"
            }
            val maxLength = samples.maxOf { it?.size ?: 0 }
            for (offset in 0 until maxLength) {
                val values = samples.map { it?.getOrNull(offset) }
                if (deflated != null && values[0] == values[1] && (restored == null || values[0] == values[2])) continue
                if (deflated == null && values[0] == values[2]) continue
                val rank = if (deflated != null && restored != null) (1..4).maxOf { width ->
                    if (listOf(false, true).any { bigEndian ->
                            val series = samples.map { sample -> sample?.numeric(offset, width, bigEndian) }
                            val before = series[0]
                            val during = series[1]
                            val after = series[2]
                            before != null && during != null && after != null && during < before && during < after
                        }) width else 0
                } else 0
                val rawOffsets = structures.joinToString("/") {
                    it?.payloadOffset?.plus(offset)?.takeIf { _ -> offset < it.payload.size }?.toString() ?: "–"
                }
                val display = values.joinToString(" → ") { it?.let { "%02X".format(it.toInt() and 255) } ?: "thiếu" }
                changes += rank to "$label [$offset] $display (raw $rawOffsets)"
            }
        }
        return changes.sortedByDescending { it.first }.map { it.second }
    }

    private fun ByteArray.numeric(offset: Int, width: Int, bigEndian: Boolean): Long? {
        if (width > size - offset) return null
        return (0 until width).fold(0L) { value, index ->
            val power = if (bigEndian) width - 1 - index else index
            value or ((this[offset + index].toLong() and 255) shl (8 * power))
        }
    }
}

internal fun TpmsClassification.label(): String = when (this) {
    is TpmsClassification.VerifiedReading -> "VerifiedReading"
    is TpmsClassification.DiagnosticCandidate -> family
    is TpmsClassification.KnownBackground -> "KnownBackground · $family"
    TpmsClassification.Unknown -> "Unknown"
}

internal fun TpmsClassification.reason(): String? = when (this) {
    is TpmsClassification.DiagnosticCandidate -> reason
    is TpmsClassification.KnownBackground -> family
    TpmsClassification.Unknown -> "Chưa rõ chuẩn TPMS"
    else -> null
}

internal data class TpmsRawFrame(
    val ad: RawBleAdvertisement,
    val generation: Long,
    val seq: Long,
    val receivedAtMs: Long,
    val structures: List<AdStructure>,
    val classification: TpmsClassification,
    val phase: TireTestPhase,
)

internal fun TpmsRawFrame.jsonLine(sessionId: String, sessionStartMs: Long): String {
    val raw = ad.rawBytes
    return jsonObject(
        "schema" to "tpms_raw_v2", "sessionId" to sessionId, "generation" to generation, "seq" to seq,
        "sessionStartInstantMs" to sessionStartMs, "timestampNanos" to ad.timestampNanos, "receivedAtMs" to receivedAtMs,
        "callbackSource" to ad.callbackSource, "mac" to ad.macAddress, "rssi" to ad.rssi,
        "phy" to mapOf("primary" to ad.primaryPhy, "secondary" to ad.secondaryPhy), "sid" to ad.sid,
        "connectable" to ad.connectable, "dataStatus" to ad.dataStatus, "txPower" to ad.txPower,
        "deviceName" to ad.deviceName, "cachedName" to ad.cachedName, "serviceUuids" to ad.serviceUuids,
        "msd" to ad.manufacturerData.map { (id, payload) -> mapOf("id" to id, "payloadHex" to payload.toCompactHex(payload.size)) },
        "sd" to ad.serviceData.map { (uuid, payload) -> mapOf("uuid" to uuid, "payloadHex" to payload.toCompactHex(payload.size)) },
        "rawHex" to raw?.toCompactHex(raw.size), "rawLength" to raw?.size,
        "adStructures" to structures.map {
            mapOf("offset" to it.offset, "type" to it.type, "len" to it.len, "uuidOrCompanyId" to (it.uuid ?: it.companyId),
                "uuids" to it.uuids, "payloadHex" to it.payload.toCompactHex(it.payload.size),
                "truncated" to it.truncated, "malformed" to it.malformed, "source" to it.source.name)
        },
        "classification" to when (classification) {
            is TpmsClassification.DiagnosticCandidate -> "DiagnosticCandidate"
            is TpmsClassification.KnownBackground -> "KnownBackground"
            else -> classification.label()
        },
        "family" to classification.label(), "rejectReason" to classification.reason(), "phase" to phase.name,
    )
}

private fun jsonObject(vararg entries: Pair<String, Any?>) = jsonValue(entries.toMap())

private fun jsonValue(value: Any?): String = when (value) {
    null -> "null"
    is Boolean, is Number -> value.toString()
    is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) -> "${jsonValue(k)}:${jsonValue(v)}" }
    is Iterable<*> -> value.joinToString(",", "[", "]") { jsonValue(it) }
    else -> buildString {
        append('"')
        for (char in value.toString()) {
            when (char) {
                '\\', '"' -> append('\\').append(char)
                in '\u0000'..'\u001F' -> append("\\u%04x".format(char.code))
                else -> append(char)
            }
        }
        append('"')
    }
}

internal class TpmsCapture(
    directory: File,
    private val startMs: Long,
    private val onFinished: (File?, String) -> Unit,
    private val byteBudget: Long = 32L * 1024 * 1024,
) {
    val id: String = UUID.randomUUID().toString()
    private val queue = Channel<TpmsRawFrame>(256)
    private val file = File(directory, "tpms_raw_v2-$id.jsonl")
    private var received = 0L
    private var finished = false
    private var finishReason = "closed"

    init {
        CoroutineScope(Dispatchers.IO).launch {
            var serialized = 0L
            var written = 0L
            var ioFailed = false
            var exhausted = false
            val opened = runCatching {
                directory.mkdirs()
                RandomAccessFile(file, "rw")
            }.getOrNull()
            try {
                for (frame in queue) {
                    val line = (frame.jsonLine(id, startMs) + "\n").toByteArray(Charsets.UTF_8)
                    serialized++
                    if (opened == null || ioFailed || exhausted) continue
                    val offset = opened.filePointer
                    if (offset + line.size > byteBudget) {
                        exhausted = true
                        continue
                    }
                    try {
                        opened.write(line)
                        written++
                    } catch (_: java.io.IOException) {
                        ioFailed = true
                        runCatching { opened.setLength(offset) }
                    }
                }
                val (total, reason) = synchronized(this@TpmsCapture) { received to finishReason }
                val summary = jsonObject(
                    "schema" to "tpms_raw_v2", "record" to "summary", "sessionId" to id,
                    "received" to total, "serialized" to serialized, "written" to written,
                    "dropped" to total - written, "missingSeqCount" to total - written,
                    "finishReason" to reason, "budgetExhausted" to exhausted,
                    "ioFailed" to (ioFailed || opened == null),
                )
                val saved = opened != null && runCatching {
                    opened.write((summary + "\n").toByteArray(Charsets.UTF_8))
                    opened.fd.sync()
                }.isSuccess
                onFinished(file.takeIf { saved }, summary)
            } finally {
                opened?.close()
            }
        }
    }

    @Synchronized
    fun record(frame: TpmsRawFrame) {
        if (!finished) queue.trySend(frame.copy(seq = ++received))
    }

    @Synchronized
    fun finish(reason: String) {
        if (finished) return
        finished = true
        finishReason = reason
        queue.close()
    }
}
