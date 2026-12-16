package com.magicpro97.za002launcher.detect

/** Source position and clockwise rotation in the Camera2 mosaic. */
data class CameraSlot(val quadrant: Int, val rotationDeg: Int)

@ConsistentCopyVisibility
data class CameraMap private constructor(private val slots: Map<CameraViewAngle, CameraSlot>) {
    fun slot(angle: CameraViewAngle): CameraSlot = slots.getValue(angle)
    fun quadrantOf(angle: CameraViewAngle): Int = slot(angle).quadrant
    fun rotationOf(angle: CameraViewAngle): Int = slot(angle).rotationDeg
    fun angleOf(quadrant: Int): CameraViewAngle = slots.entries.first { it.value.quadrant == quadrant }.key
    fun order(): List<Int> = angles.map(::quadrantOf)
    fun rotations(): List<Int> = angles.map(::rotationOf)

    internal fun diagnosticOrder(): String {
        val positions = listOf("TL", "TR", "BL", "BR")
        return listOf("F", "R", "L", "Ri").zip(order()).joinToString(" ") { (label, position) ->
            "$label=${positions[position]}"
        }
    }

    /** Move the angle into the requested slot by swapping its position with the previous owner. */
    fun withSlot(angle: CameraViewAngle, quadrant: Int, rotationDeg: Int): CameraMap {
        require(quadrant in 0..3 && rotationDeg in rotationsAllowed)
        val previous = slot(angle)
        val displaced = angleOf(quadrant)
        return CameraMap(slots + (displaced to slot(displaced).copy(quadrant = previous.quadrant)) +
            (angle to CameraSlot(quadrant, rotationDeg)))
    }

    /**
     * Returns a new map where the quadrant **and** rotation of [a] and [b] are both exchanged
     * atomically, so calibration can follow the camera rather than the display slot.
     */
    fun withSwap(a: CameraViewAngle, b: CameraViewAngle): CameraMap {
        val newOrder = angles.map { when (it) { a -> quadrantOf(b); b -> quadrantOf(a); else -> quadrantOf(it) } }
        val newRots  = angles.map { when (it) { a -> rotationOf(b); b -> rotationOf(a); else -> rotationOf(it) } }
        return from(newOrder, newRots)
    }

    fun normalizedRoi(feedMode: CameraFeedMode, angle: CameraViewAngle): NormalizedRoi =
        if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) NormalizedRoi.FULL
        else NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(quadrantOf(angle)))

    fun rotationFor(feedMode: CameraFeedMode, angle: CameraViewAngle): Int =
        if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) 0 else rotationOf(angle)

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
        // Storage order is independent of the UI cycling order. These values were verified on the car.
        internal val angles = listOf(CameraViewAngle.FRONT, CameraViewAngle.REAR, CameraViewAngle.LEFT, CameraViewAngle.RIGHT)
        private val rotationsAllowed = setOf(0, 90, 180, 270)
        val DEFAULT = build(listOf(0, 3, 2, 1), listOf(270, 90, 270, 90))

        fun from(order: List<Int>?, rotations: List<Int>?): CameraMap =
            if (isValidQuadOrder(order) && isValidQuadRotations(rotations)) build(requireNotNull(order), requireNotNull(rotations))
            else DEFAULT

        private fun build(order: List<Int>, rotations: List<Int>) =
            CameraMap(angles.mapIndexed { i, angle -> angle to CameraSlot(order[i], rotations[i]) }.toMap())
    }
}
