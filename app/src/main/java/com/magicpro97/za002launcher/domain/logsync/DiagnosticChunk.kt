package com.magicpro97.za002launcher.domain.logsync

import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal const val LOG_SYNC_MAX_SCAN_BYTES = 256 * 1024
internal const val LOG_SYNC_MAX_RECORDS = 64
private const val MAX_SEGMENTS = 128
private val segmentPattern = Regex("""^diagnostic-[a-f0-9]{32}-(\d{8})(?:-([1-9]\d{0,8}))?\.jsonl$""")
private val generationPattern = Regex("[0-9a-f]{32}")
internal fun matchesDiagnosticCaptureName(name: String, capture: String): Boolean =
    generationPattern.matches(capture) && name.startsWith("diagnostic-$capture-") && segmentPattern.matches(name)

/** Local-only opaque generation, persisted by a future adapter; never a device/account identifier. */
internal data class LocalLogSegmentId(val name: String, val generation: String) {
    private val match = requireNotNull(segmentPattern.matchEntire(name))
    val day = LocalDate.parse(match.groupValues[1], DateTimeFormatter.BASIC_ISO_DATE)
    val part = match.groupValues[2].ifEmpty { "0" }.toInt()
    init { require(generationPattern.matches(generation)) }
}

internal data class LocalLogSegment(val id: LocalLogSegmentId, val length: Long, val sealed: Boolean) {
    init { require(length >= 0) }
}

internal data class LogSyncCursor(
    val segment: LocalLogSegmentId,
    val offset: Long = 0,
    val discardingOversize: Boolean = false,
) {
    init { require(offset >= 0) }
}

internal data class SegmentSelection(val segment: LocalLogSegment, val cursor: LogSyncCursor, val gap: Boolean)
private val order = compareBy<LocalLogSegmentId>({ it.day }, { it.part })

/** Select one monotonic segment. A replaced same-name generation is a new source, not the old offset. */
internal fun selectLogSegment(cursor: LogSyncCursor?, segments: List<LocalLogSegment>): SegmentSelection? {
    require(segments.size <= MAX_SEGMENTS)
    require(segments.map { it.id.name }.distinct().size == segments.size)
    require(segments.map { it.id.generation }.distinct().size == segments.size)
    val sorted = segments.sortedWith(compareBy({ it.id.day }, { it.id.part }))
    if (cursor == null) return sorted.firstOrNull()?.let { SegmentSelection(it, LogSyncCursor(it.id), false) }
    val same = sorted.firstOrNull { it.id == cursor.segment }
    if (same != null) {
        check(same.length >= cursor.offset) { "Segment truncated; new generation required" }
        if (!same.sealed || same.length > cursor.offset) return SegmentSelection(same, cursor, false)
        return sorted.firstOrNull { order.compare(it.id, same.id) > 0 }
            ?.let { SegmentSelection(it, LogSyncCursor(it.id), false) }
    }
    return sorted.firstOrNull { order.compare(it.id, cursor.segment) >= 0 }
        ?.let { SegmentSelection(it, LogSyncCursor(it.id), true) }
}

/** Immutable bounded sanitized payload; id is an opaque digest, not source name/offset/generation. */
internal data class DiagnosticChunk(
    val id: String, val payload: String, val records: Int, val payloadSha256: String,
)
internal data class DiagnosticReceipt(val chunkId: String, val payloadSha256: String)
internal data class DiagnosticPlan(val start: LogSyncCursor, val next: LogSyncCursor, val chunk: DiagnosticChunk?)

private fun ByteArray.hexDigest() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

private fun chunkId(start: LogSyncCursor, end: LogSyncCursor, payload: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update("diagnostic-v1:${start.segment.generation}:${start.offset}:${start.discardingOversize}:${end.offset}:${end.discardingOversize}:".toByteArray(Charsets.US_ASCII))
    digest.update(payload)
    return digest.digest().hexDigest()
}

/**
 * Caller opens a stream positioned at cursor.offset for this exact generation and owns closing it.
 * One captured length, max 256 KiB source scan, 2 KiB line buffer, 4 KiB read buffer, max 64 records.
 * Partial live lines are retried from the last complete offset. Overlong lines are drained
 * across bounded plans with a persisted discard bit, never parsed by their suffix.
 */
internal fun planDiagnosticChunk(segment: LocalLogSegment, cursor: LogSyncCursor, input: InputStream): DiagnosticPlan {
    require(segment.id == cursor.segment && cursor.offset <= segment.length)
    val scan = minOf(LOG_SYNC_MAX_SCAN_BYTES.toLong(), segment.length - cursor.offset).toInt()
    val buffer = ByteArray(4_096)
    val line = ByteArray(LOG_SYNC_MAX_LINE_BYTES)
    val payload = StringBuilder()
    var records = 0
    var read = 0
    var consumed = 0
    var completed = cursor.offset
    var lineSize = 0
    var discarding = cursor.discardingOversize
    loop@ while (read < scan) {
        val n = input.read(buffer, 0, minOf(buffer.size, scan - read))
        check(n > 0) { "Segment changed during bounded scan" }
        read += n
        for (i in 0 until n) {
            val byte = buffer[i]
            consumed++
            val at = cursor.offset + consumed
            if (discarding) {
                if (byte == 10.toByte()) discarding = false
                completed = at
            } else if (byte == 10.toByte()) {
                val typedRecord = String(line, 0, lineSize, Charsets.US_ASCII)
                val sanitized = typedRecord.takeIf { isSanitizedDiagnosticRecord(it, requireProvenance = true) }
                if (sanitized != null) {
                    payload.append(sanitized).append('\n')
                    records++
                }
                lineSize = 0
                completed = at
                if (records >= LOG_SYNC_MAX_RECORDS) break@loop
            } else if (lineSize == line.size) {
                lineSize = 0
                discarding = true
                completed = at
            } else {
                line[lineSize++] = byte
            }
        }
    }
    if (segment.sealed && cursor.offset + consumed == segment.length) {
        // The sealed tail cannot become a complete future record.
        completed = segment.length
        discarding = false
    }
    val next = LogSyncCursor(segment.id, completed, discarding)
    val content = payload.toString()
    val chunk = if (records == 0) null else {
        val payloadBytes = content.toByteArray(Charsets.US_ASCII)
        DiagnosticChunk(chunkId(cursor, next, payloadBytes), content, records,
            MessageDigest.getInstance("SHA-256").digest(payloadBytes).hexDigest())
    }
    return DiagnosticPlan(cursor, next, chunk)
}

/** External acknowledgement must refer to the exact immutable pending chunk; never assume success. */
internal fun acknowledgeDiagnosticPlan(
    committed: LogSyncCursor,
    plan: DiagnosticPlan,
    receipt: DiagnosticReceipt?,
): LogSyncCursor? {
    if (committed != plan.start) return null
    val expected = plan.chunk?.let { DiagnosticReceipt(it.id, it.payloadSha256) }
    return if (expected == receipt) plan.next else null
}

internal fun validDiagnosticChunk(chunk: DiagnosticChunk): Boolean {
    if (!Regex("[a-f0-9]{64}").matches(chunk.id) || !Regex("[a-f0-9]{64}").matches(chunk.payloadSha256) ||
        chunk.records !in 1..LOG_SYNC_MAX_RECORDS || chunk.payload.length > LOG_SYNC_MAX_RECORDS * (LOG_SYNC_MAX_LINE_BYTES + 1) ||
        !chunk.payload.endsWith('\n')) return false
    val records = chunk.payload.dropLast(1).split('\n')
    if (records.size != chunk.records || records.any { !isSanitizedDiagnosticRecord(it, requireProvenance = true) }) return false
    return MessageDigest.getInstance("SHA-256").digest(chunk.payload.toByteArray(Charsets.US_ASCII)).hexDigest() == chunk.payloadSha256
}

internal fun validDiagnosticPlan(plan: DiagnosticPlan): Boolean {
    val chunk = plan.chunk ?: return false
    if (plan.start.segment != plan.next.segment || plan.next.offset <= plan.start.offset ||
        plan.next.offset - plan.start.offset > LOG_SYNC_MAX_SCAN_BYTES || !validDiagnosticChunk(chunk)) return false
    return chunkId(plan.start, plan.next, chunk.payload.toByteArray(Charsets.US_ASCII)) == chunk.id
}

/** Nonpersonal versioned envelope; version is frozen with the pending package, not read on retry. */
internal fun diagnosticPackageBytes(chunk: DiagnosticChunk, versionCode: Int, versionName: String, sourceRevision: String): ByteArray? {
    if (!validDiagnosticChunk(chunk) || versionCode < 1 ||
        !Regex("[0-9]{1,5}(?:\\.[0-9]{1,5}){1,3}").matches(versionName) ||
        !Regex("[a-f0-9]{40}").matches(sourceRevision)) return null
    val header = "{\"schema\":\"za002-diagnostic-v1\",\"exporterVersionCode\":$versionCode," +
        "\"exporterVersionName\":\"$versionName\",\"exporterRevision\":\"$sourceRevision\",\"packageId\":\"${chunk.id}\"," +
        "\"recordCount\":${chunk.records},\"payloadSha256\":\"${chunk.payloadSha256}\"}\n"
    return (header + chunk.payload).toByteArray(Charsets.US_ASCII).takeIf { it.size <= 256 * 1024 }
}

/** A late receipt from a previous destination generation cannot consume the new destination cursor. */
internal fun acknowledgeDestinationPlan(
    committed: LogSyncCursor,
    plan: DiagnosticPlan,
    receipt: DiagnosticReceipt?,
    pendingGeneration: String,
    activeGeneration: String?,
): LogSyncCursor? =
    if (generationPattern.matches(pendingGeneration) && pendingGeneration == activeGeneration)
        acknowledgeDiagnosticPlan(committed, plan, receipt) else null

internal data class RetiredDiagnosticPending(val cursor: LogSyncCursor?, val clearPending: Boolean, val droppedGap: Boolean)

/** Retire an ambiguous attempted range only as explicitly dropped local export, never as a receipt. */
internal fun retireDiagnosticPending(
    committed: LogSyncCursor?,
    pending: DiagnosticPlan?,
    attempted: Boolean,
): RetiredDiagnosticPending {
    if (pending == null || !attempted) return RetiredDiagnosticPending(committed, true, false)
    if (committed != pending.start || !validDiagnosticPlan(pending)) {
        return RetiredDiagnosticPending(committed, false, false)
    }
    return RetiredDiagnosticPending(pending.next, true, true)
}
