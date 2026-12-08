package com.magicpro97.za002launcher

import android.util.Log
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A log line summarises the reply, it never copies it: the result field is cut at this many chars. */
internal const val LOG_RESULT_MAX = 200

/** Logs are kept 30 days, then pruned. */
internal const val LOG_RETENTION_MS = 30L * 24 * 60 * 60 * 1000

/** Log chunk length: a new file every 15 minutes. */
internal const val LOG_CHUNK_MINUTES = 15

/** How often the chunk on disk is copied out to Downloads; the owner reads it while the app runs. */
internal const val LOG_MIRROR_MS = 10_000L

/**
 * The chunk a line lands in: `app-yyyyMMdd-HHmm.log` on the local clock, minutes 00/15/30/45.
 * Pure, so the slot boundaries are pinned by a test instead of by waiting 15 minutes.
 */
internal fun logChunkName(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
    val t = at.atZone(zone)
    val slot = t.minute / LOG_CHUNK_MINUTES * LOG_CHUNK_MINUTES
    return "app-%04d%02d%02d-%02d%02d.log".format(t.year, t.monthValue, t.dayOfMonth, t.hour, slot)
}

/** True when a file that old is past the 30-day window and gets deleted. Pure, for the test. */
internal fun logExpired(ageMs: Long): Boolean = ageMs > LOG_RETENTION_MS

/**
 * Append-only app log under `filesDir/logs`, chunked every 15 minutes and pruned to 30 days whenever
 * a new chunk opens. One short line per API attempt — ISO time, level, provider, HTTP status or
 * exception class, latency, lat/lon at 3 decimals, result. Never the key, the URL or the body.
 *
 * Called from the address/goong IO coroutines only; the append is a few hundred bytes, so no queue
 * and no flush timer are needed.
 */
internal class AppLog(
    private val dir: File,
    private val mirror: ((name: String, file: File) -> String?)? = null,
) {

    private var lastChunk: String? = null
    private var mirroredAt = 0L

    @Synchronized
    fun write(
        level: String,
        provider: String,
        status: String,
        latencyMs: Long,
        lat: Double,
        lon: Double,
        result: String,
    ) {
        append(
            "$level provider=$provider status=$status latencyMs=$latencyMs " +
                "lat=${"%.3f".format(lat)} lon=${"%.3f".format(lon)} " +
                "result=${result.take(LOG_RESULT_MAX)}",
        )
    }

    /** One car-probe line: `ISO tag=carprobe <text>` in the same 15-minute chunk. */
    @Synchronized
    fun writeProbe(text: String) = append("tag=carprobe $text")

    /** Append one physical line, rolling to a new chunk (and pruning) first when the slot changed. */
    private fun append(body: String) {
        runCatching {
            val now = Instant.now()
            val name = logChunkName(now)
            dir.mkdirs()
            if (name != lastChunk) {
                lastChunk = name
                prune(now)
            }
            File(dir, name).appendText("${DateTimeFormatter.ISO_INSTANT.format(now)} $body\n")
            val ms = now.toEpochMilli()
            if (ms - mirroredAt >= LOG_MIRROR_MS) {
                // Stamp before copying: a failing mirror writes its own line, and that line must
                // not be mirrored again on the same pass.
                mirroredAt = ms
                mirror?.invoke(name, File(dir, name))
            }
        }.onFailure { Log.w(ADDRESS_LOG, "log write failed: ${it.message}") }
    }

    /** Delete chunk files last written more than 30 days ago; runs once per chunk, not per line. */
    private fun prune(now: Instant) {
        val nowMs = now.toEpochMilli()
        dir.listFiles()?.forEach { file ->
            if (logExpired(nowMs - file.lastModified())) file.delete()
        }
    }
}
