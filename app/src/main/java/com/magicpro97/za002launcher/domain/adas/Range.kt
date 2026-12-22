package com.magicpro97.za002launcher.domain.adas

import kotlin.math.roundToInt

/**
 * Legal minimum following distance, Thông tư 31/2019/TT-BGTVT Điều 11 (mặt đường khô ráo):
 * V ≤ 60 → 35 m, 60..80 → 55 m, 80..100 → 70 m, 100..120 → 100 m. Never promises more than that.
 */
fun legalSafeM(speedKmh: Float): Float = when {
    speedKmh <= 60f -> 35f
    speedKmh <= 80f -> 55f
    speedKmh <= 100f -> 70f
    else -> 100f
}

/**
 * `cropW ≤ 14400 / d`, so the width is truncated, never rounded: rounding 261.8 up to 262 puts a 55 m
 * car at 20.98 px, one sliver under the floor. 411 px at 35 m, 261 at 55, 205 at 70, 144 at 100.
 */
fun farCropWidth(distanceM: Float): Int = (14400f / distanceM).toInt().coerceIn(140, 600)

/** Band and crop for one speed reading; `clamped` marks a speed past the table's 120 km/h. */
data class FarCrop(val distanceM: Float, val widthPx: Int, val clamped: Boolean) {
    val scale: Float get() = 300f / widthPx
}

/** The far tile for a speed, or the 55 m band when the car gives no speed at all. */
fun farCropFor(speedKmh: Float?): FarCrop =
    farCropForBand(speedKmh?.let(::legalSafeM) ?: 55f)

/** The far tile for a legal band: 14400 / band clamped to 140..600 native px. */
fun farCropForBand(distanceM: Float): FarCrop {
    val raw = (14400f / distanceM).toInt()
    return FarCrop(distanceM, raw.coerceIn(140, 600), clamped = raw < 140)
}

/** A band only moves when the speed clears its boundary by this much: 60/80/100 km/h must not flap. */
const val BAND_HYSTERESIS_KMH = 3f

/** Upper speed of each band; 100 m has no upper bound. */
private fun bandCeilingM(band: Float): Float = when (band) {
    35f -> 60f
    55f -> 80f
    70f -> 100f
    else -> Float.MAX_VALUE
}

/**
 * One-second average speed folded into a legal band, with 3 km/h hysteresis at 60/80/100 so a crop
 * does not jump every frame at a boundary. One tile per band, so a change costs one crop, not a redo.
 */
class SpeedBand(private val windowMs: Long = 1000L) {

    var bandM = 55f
        private set

    private val samples = ArrayDeque<Pair<Long, Float>>()

    /** Feed one reading (null when the unit reports nothing) and get the band to use now. */
    fun update(speedKmh: Float?, nowMs: Long): Float {
        if (speedKmh == null) {
            samples.clear()
            return bandM
        }
        samples.addLast(nowMs to speedKmh)
        while (samples.isNotEmpty() && nowMs - samples.first().first > windowMs) samples.removeFirst()
        val avg = samples.sumOf { it.second.toDouble() }.toFloat() / samples.size
        val target = legalSafeM(avg)
        if (target > bandM) {
            if (avg > bandCeilingM(bandM) + BAND_HYSTERESIS_KMH) bandM = target
        } else if (target < bandM) {
            if (avg < bandCeilingM(target) - BAND_HYSTERESIS_KMH) bandM = target
        }
        return bandM
    }
}
