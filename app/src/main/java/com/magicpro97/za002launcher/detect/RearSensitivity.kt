package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ObjectClass

internal const val REAR_LOW_LIGHT_SCORE = 0.36f

/** Sample the upper centre of the upright tile; the dark fisheye rim and bumper are not ambient light. */
internal fun isDimRearFrame(gray: IntArray, width: Int, height: Int): Boolean {
    if (width < 4 || height < 4 || height > gray.size / width) return false
    var total = 0L
    var samples = 0
    for (y in (height * 0.06f).toInt() until (height * 0.40f).toInt() step 8) {
        for (x in width / 4 until width * 3 / 4 step 8) {
            total += gray[y * width + x]
            samples++
        }
    }
    return samples > 0 && total <= 96L * samples
}

/** ponytail: only the replay-backed rear car case; preserve the day, far and side thresholds. */
internal fun allowsDimRearCar(score: Float, type: ObjectClass, left: Float, right: Float): Boolean =
    score >= REAR_LOW_LIGHT_SCORE && type == ObjectClass.CAR &&
        (left + right) * 0.5f in 0.33f..0.62f && right - left >= 0.14f