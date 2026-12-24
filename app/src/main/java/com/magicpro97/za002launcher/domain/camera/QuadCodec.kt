package com.magicpro97.za002launcher.domain.camera

/** Normalizes any angle in degrees to `{0, 90, 180, 270}` clockwise. */
internal fun normalizeQuadRotation(deg: Int): Int {
    val mod = ((deg % 360) + 360) % 360
    return when (mod) {
        0, 90, 180, 270 -> mod
        else -> (((mod + 45) / 90) * 90) % 360
    }
}

/** 1-tap clockwise rotation cycle: `0° → 90° → 180° → 270° → 0°`. */
internal fun cycleQuadRotation(deg: Int): Int = when (normalizeQuadRotation(deg)) {
    0 -> 90
    90 -> 180
    180 -> 270
    else -> 0
}

/** Returns `true` iff [rotations] has 4 elements each strictly in `{0, 90, 180, 270}`. */
internal fun isValidQuadRotations(rotations: List<Int>?): Boolean {
    if (rotations == null || rotations.size != 4) return false
    for (r in rotations) {
        if (r != 0 && r != 90 && r != 180 && r != 270) return false
    }
    return true
}

/** Returns `true` iff [order] is a valid 4-element permutation of quadrant indices `0..3`. */
internal fun isValidQuadOrder(order: List<Int>?): Boolean {
    if (order == null || order.size != 4) return false
    val q0 = order[0]
    val q1 = order[1]
    val q2 = order[2]
    val q3 = order[3]
    if (q0 !in 0..3 || q1 !in 0..3 || q2 !in 0..3 || q3 !in 0..3) return false
    return ((1 shl q0) or (1 shl q1) or (1 shl q2) or (1 shl q3)) == 0b1111
}
