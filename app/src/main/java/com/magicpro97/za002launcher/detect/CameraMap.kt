package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMapping
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
/**
 * Canonical physical routing and orientation for one camera angle inside the Camera2 mosaic.
 * Single Source of Truth consumed by YUV samplers, GPU TextureView matrix, ADAS, and all UI views.
 */
data class CameraSlot(
    val quadrant: Int,
    val rotationDeg: Int,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
)

@ConsistentCopyVisibility
data class CameraMap private constructor(private val slots: Map<CameraViewAngle, CameraSlot>) {
    fun slot(angle: CameraViewAngle): CameraSlot = slots.getValue(angle)
    fun quadrantOf(angle: CameraViewAngle): Int = slot(angle).quadrant
    fun rotationOf(angle: CameraViewAngle): Int = slot(angle).rotationDeg
    fun flipXOf(angle: CameraViewAngle): Boolean = slot(angle).flipX
    fun flipYOf(angle: CameraViewAngle): Boolean = slot(angle).flipY
    fun angleOf(quadrant: Int): CameraViewAngle = slots.entries.first { it.value.quadrant == quadrant }.key
    fun order(): List<Int> = angles.map(::quadrantOf)
    fun rotations(): List<Int> = angles.map(::rotationOf)
    fun flips(): List<Int> = angles.map { angle ->
        val s = slot(angle)
        (if (s.flipX) FLIP_X_BIT else 0) or (if (s.flipY) FLIP_Y_BIT else 0)
    }

    internal fun diagnosticOrder(): String {
        val positions = listOf("TL", "TR", "BL", "BR")
        return listOf("F", "R", "L", "Ri").zip(order()).joinToString(" ") { (label, position) ->
            "$label=${positions[position]}"
        }
    }

    /** Move the angle into the requested slot by swapping its position with the previous owner. */
    fun withSlot(
        angle: CameraViewAngle,
        quadrant: Int,
        rotationDeg: Int,
        flipX: Boolean = flipXOf(angle),
        flipY: Boolean = flipYOf(angle),
    ): CameraMap {
        require(quadrant in 0..3 && rotationDeg in rotationsAllowed)
        val previous = slot(angle)
        val displaced = angleOf(quadrant)
        return CameraMap(
            slots +
                (displaced to slot(displaced).copy(quadrant = previous.quadrant)) +
                (angle to CameraSlot(quadrant, rotationDeg, flipX, flipY)),
        )
    }

    /** Rotate one camera slot by [deltaDeg] (snapped to 90° steps) without moving other cameras. */
    fun withRotationStep(angle: CameraViewAngle, deltaDeg: Int): CameraMap {
        if (angle == CameraViewAngle.ALL_4) return this
        val cur = slot(angle)
        return CameraMap(slots + (angle to cur.copy(rotationDeg = normalizeQuadRotation(cur.rotationDeg + deltaDeg))))
    }

    /** Toggle horizontal mirror (in post-rotation upright space) for one camera angle. */
    fun withFlipXToggled(angle: CameraViewAngle): CameraMap {
        if (angle == CameraViewAngle.ALL_4) return this
        val cur = slot(angle)
        return CameraMap(slots + (angle to cur.copy(flipX = !cur.flipX)))
    }

    /** Toggle vertical mirror (in post-rotation upright space) for one camera angle. */
    fun withFlipYToggled(angle: CameraViewAngle): CameraMap {
        if (angle == CameraViewAngle.ALL_4) return this
        val cur = slot(angle)
        return CameraMap(slots + (angle to cur.copy(flipY = !cur.flipY)))
    }

    /**
     * Returns a new map where quadrant, rotation, and flips of [a] and [b] are exchanged
     * atomically, so orientation follows the physical camera rather than the display slot.
     */
    fun withSwap(a: CameraViewAngle, b: CameraViewAngle): CameraMap {
        if (a == b || a == CameraViewAngle.ALL_4 || b == CameraViewAngle.ALL_4) return this
        return CameraMap(slots + (a to slot(b)) + (b to slot(a)))
    }

    fun normalizedRoi(feedMode: CameraFeedMode, angle: CameraViewAngle): NormalizedRoi =
        if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) NormalizedRoi.FULL
        else NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(quadrantOf(angle)))

    fun rotationFor(feedMode: CameraFeedMode, angle: CameraViewAngle): Int =
        if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) 0 else rotationOf(angle)

    fun flipXFor(feedMode: CameraFeedMode, angle: CameraViewAngle): Boolean =
        if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) false else flipXOf(angle)

    fun flipYFor(feedMode: CameraFeedMode, angle: CameraViewAngle): Boolean =
        if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) false else flipYOf(angle)

    /** Canonical mapping (ROI + CW rotation + post-rotation H/V flips) for every consumer. */
    internal fun mappingFor(feedMode: CameraFeedMode, angle: CameraViewAngle): CameraMapping = CameraMapping(
        roi = normalizedRoi(feedMode, angle),
        rotation = rotationFor(feedMode, angle),
        flipX = flipXFor(feedMode, angle),
        flipY = flipYFor(feedMode, angle),
    )

    /** Convert the legacy front-only and side overrides, retaining just a single bijection. */
    fun withLegacyOverrides(front: CameraQuadrant?, left: Pair<Int?, Int?>, right: Pair<Int?, Int?>): CameraMap {
        val base = if (front != null) withSlot(CameraViewAngle.FRONT, front.index, rotationOf(CameraViewAngle.FRONT)) else this
        var result = base
        // If both old sides chose the same source, the RIGHT assignment wins the position.
        for ((angle, override) in listOf(CameraViewAngle.LEFT to left, CameraViewAngle.RIGHT to right)) {
            val position = override.first?.takeIf { it in 0..3 && it != base.quadrantOf(angle) }
            val rotation = override.second?.takeIf { it in rotationsAllowed && it != base.rotationOf(angle) }
            if (position != null || rotation != null) {
                val current = result.slot(angle)
                result = result.withSlot(angle, position ?: current.quadrant, rotation ?: current.rotationDeg)
            }
        }
        return result
    }

    companion object {
        internal const val FLIP_X_BIT = 1
        internal const val FLIP_Y_BIT = 2
        // Storage order is independent of the UI cycling order. These values were verified on the car.
        internal val angles = listOf(CameraViewAngle.FRONT, CameraViewAngle.REAR, CameraViewAngle.LEFT, CameraViewAngle.RIGHT)
        private val rotationsAllowed = setOf(0, 90, 180, 270)
        private val defaultFlips = listOf(0, 0, 0, 0)
        val DEFAULT = build(listOf(0, 3, 2, 1), listOf(270, 90, 270, 90), defaultFlips)

        fun from(order: List<Int>?, rotations: List<Int>?, flips: List<Int>? = null): CameraMap {
            val validFlips = when {
                flips == null -> defaultFlips
                isValidQuadFlips(flips) -> flips
                else -> return DEFAULT
            }
            if (order == null && rotations == null) {
                return if (validFlips == defaultFlips) DEFAULT else build(DEFAULT.order(), DEFAULT.rotations(), validFlips)
            }
            return if (isValidQuadOrder(order) && isValidQuadRotations(rotations)) {
                build(requireNotNull(order), requireNotNull(rotations), validFlips)
            } else {
                DEFAULT
            }
        }

        private fun build(order: List<Int>, rotations: List<Int>, flips: List<Int>) = CameraMap(
            angles.mapIndexed { i, angle ->
                val mask = flips[i]
                angle to CameraSlot(
                    quadrant = order[i],
                    rotationDeg = rotations[i],
                    flipX = (mask and FLIP_X_BIT) != 0,
                    flipY = (mask and FLIP_Y_BIT) != 0,
                )
            }.toMap(),
        )
    }
}

/** Returns `true` iff [flips] has 4 bitmasks each in `0..3` (`bit 0 = flipX`, `bit 1 = flipY`). */
internal fun isValidQuadFlips(flips: List<Int>?): Boolean {
    if (flips == null || flips.size != 4) return false
    for (f in flips) {
        if (f !in 0..3) return false
    }
    return true
}

/** Encodes a 4-angle `[FRONT, REAR, LEFT, RIGHT]` flip bitmask list as `"m0:m1:m2:m3"`. */
internal fun encodeQuadFlips(flips: List<Int>): String {
    val clean = if (isValidQuadFlips(flips)) flips else listOf(0, 0, 0, 0)
    return "${clean[0]}:${clean[1]}:${clean[2]}:${clean[3]}"
}

/** Decodes a persisted `"m0:m1:m2:m3"` flip bitmask string, or returns `null` when absent or malformed. */
internal fun parseQuadFlipsOrNull(raw: String?): List<Int>? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split(':')
    if (parts.size != 4) return null
    val parsed = ArrayList<Int>(4)
    for (p in parts) {
        val v = p.trim().toIntOrNull() ?: return null
        parsed.add(v)
    }
    return if (isValidQuadFlips(parsed)) parsed else null
}
