package com.magicpro97.za002launcher.domain

import com.magicpro97.za002launcher.data.LatLng
import com.magicpro97.za002launcher.data.SpeedLimit
import com.magicpro97.za002launcher.data.gridCell
import com.magicpro97.za002launcher.data.metersBetween

internal const val SPEED_LIMIT_LRU_PER_PROVIDER = 256

internal class LocationRequestGate(private val minGapMs: Long, private val minDistanceM: Double) {
    private var last: LatLng? = null
    private var attemptedAt = 0L

    fun admit(fix: LatLng, now: Long, moving: Boolean): Boolean {
        val previous = last
        if (previous != null && (!moving || now - attemptedAt < minGapMs ||
                metersBetween(previous, fix) < minDistanceM)
        ) return false
        last = fix
        attemptedAt = now
        return true
    }
}

/**
 * Fallback motion classifier when CAN speed is unknown/stale: requires accurate GPS
 * and two consecutive fixes exceeding jitter noise before declaring motion.
 */
internal class GpsMotionFilter {
    private var anchor: LatLng? = null
    private var consecutiveMoves = 0

    fun reset() {
        anchor = null
        consecutiveMoves = 0
    }

    fun update(fix: LatLng, accuracyM: Float, gpsSpeedMs: Float?): Boolean {
        if (accuracyM !in 1f..30f) {
            consecutiveMoves = 0
            return false
        }
        val prev = anchor
        val moved = (gpsSpeedMs != null && gpsSpeedMs > 1.5f) ||
            (prev != null && metersBetween(prev, fix) > maxOf(18.0, accuracyM * 2.0))
        anchor = fix
        consecutiveMoves = if (moved) (consecutiveMoves + 1).coerceAtMost(2) else 0
        return consecutiveMoves >= 2
    }
}

internal fun LatLng.speedLimitCell(bearing: Double?): String {
    val sector = bearing?.let { (((it + 22.5) % 360 + 360) % 360 / 45).toInt() }
    return "${gridCell(lat, lon)}:$sector"
}

internal class SpeedLimitCache(private val maxPerProvider: Int = SPEED_LIMIT_LRU_PER_PROVIDER) {
    private data class Entry(val value: SpeedLimit?, val until: Long, val failures: Int)

    private val byProvider = LinkedHashMap<String, LinkedHashMap<String, Entry>>()

    private fun bucket(provider: String): LinkedHashMap<String, Entry> =
        byProvider.getOrPut(provider) {
            object : LinkedHashMap<String, Entry>(maxPerProvider, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) =
                    size > maxPerProvider
            }
        }

    private fun splitKey(key: String): Pair<String, String> {
        val sep = key.indexOf(':')
        return if (sep > 0) key.substring(0, sep) to key.substring(sep + 1) else "default" to key
    }

    @Synchronized
    fun read(key: String, now: Long): Pair<Boolean, SpeedLimit?> {
        val (provider, segment) = splitKey(key)
        val cached = byProvider[provider]?.get(segment)?.takeIf { now < it.until } ?: return false to null
        return true to cached.value
    }

    @Synchronized
    fun record(
        key: String,
        now: Long,
        value: SpeedLimit?,
        status: Int,
        retryAfterSec: Long? = null,
    ) {
        val (provider, segment) = splitKey(key)
        val map = bucket(provider)
        val count = ((map[segment]?.failures ?: 0) + 1).coerceAtMost(7)
        val ttl = when {
            value != null -> 300_000L
            status in 200..299 -> (60_000L shl (count - 1)).coerceAtMost(900_000L)
            status == 429 -> retryAfterSec?.let { (it * 1_000L).coerceIn(15_000L, 300_000L) }
                ?: (30_000L shl (count - 1)).coerceAtMost(300_000L)
            else -> (15_000L shl (count - 1)).coerceAtMost(300_000L)
        }
        map[segment] = Entry(value, now + ttl, if (value == null) count else 0)
    }
}
