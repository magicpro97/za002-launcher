package com.magicpro97.za002launcher.domain.camera

data class BodyLine(val points: List<Int>) {
    init { require(points.size == 7 && points.all { it in 0..100 }) }

    fun encode() = points.joinToString(":")

    companion object {
        fun decode(value: String): BodyLine? {
            val parts = value.split(':')
            if (parts.size != 7) return null
            return BodyLine(parts.map { token ->
                if (token.any { it !in '0'..'9' }) return null
                token.toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            })
        }

        val samples = mapOf(
            CameraViewAngle.FRONT to BodyLine(listOf(60, 80, 87, 89, 87, 79, 62)),
            CameraViewAngle.REAR to BodyLine(listOf(42, 72, 88, 93, 90, 78, 45)),
            CameraViewAngle.LEFT to BodyLine(listOf(68, 83, 87, 87, 78, 62, 35)),
            CameraViewAngle.RIGHT to BodyLine(listOf(35, 58, 77, 84, 84, 77, 62)),
        )

        fun x(index: Int) = (5 + 15 * index) / 100f
    }
}
