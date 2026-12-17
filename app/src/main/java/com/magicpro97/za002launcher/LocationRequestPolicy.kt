package com.magicpro97.za002launcher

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

internal fun LatLng.speedLimitCell(bearing: Double?): String {
    val sector = bearing?.let { (((it + 22.5) % 360 + 360) % 360 / 45).toInt() }
    return "${gridCell(lat, lon)}:$sector"
}

internal class SpeedLimitCache {
    private data class Entry(val value: SpeedLimit?, val until: Long, val failures: Int)
    private val entries = object : LinkedHashMap<String, Entry>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 256
    }

    fun read(key: String, now: Long): Pair<Boolean, SpeedLimit?> {
        val cached = entries[key]?.takeIf { now < it.until } ?: return false to null
        return true to cached.value
    }

    fun record(key: String, now: Long, value: SpeedLimit?, status: Int) {
        val count = ((entries[key]?.failures ?: 0) + 1).coerceAtMost(7)
        val ttl = when {
            value != null -> 300_000L
            status in 200..299 -> (60_000L shl (count - 1)).coerceAtMost(900_000L)
            status == 429 -> (30_000L shl (count - 1)).coerceAtMost(300_000L)
            else -> (15_000L shl (count - 1)).coerceAtMost(300_000L)
        }
        entries[key] = Entry(value, now + ttl, if (value == null) count else 0)
    }
}
