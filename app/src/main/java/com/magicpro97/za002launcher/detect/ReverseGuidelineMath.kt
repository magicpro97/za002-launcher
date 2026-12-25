package com.magicpro97.za002launcher.detect

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

internal object ReverseGuidelineMath {
    data class GuideLine(val points: List<Point2F>, val color: Int)

    private val yellow = 0xFFFFC24D.toInt()
    private val green = 0xFF69F0AE.toInt()
    private val red = 0xFFFF5252.toInt()

    fun guides(rect: RegionRect, rawAngle: Int?): List<GuideLine> {
        val rails = ackermann(rect, rawAngle ?: 0)
        val railColor = if (rawAngle == null) yellow else green
        return buildList {
            for (rail in rails) add(GuideLine(rail, railColor))
            if (rawAngle == null) add(GuideLine(staticBumper(rect), yellow))
            // Reference bars along the same path, without unverified metric labels.
            fun bar(step: Int, color: Int) = GuideLine(listOf(rails[0][step], rails[1][step]), color)
            add(bar(8, red))
            add(bar(16, yellow))
            add(bar(24, green))
        }
    }

    fun staticBumper(rect: RegionRect): List<Point2F> = listOf(
        project(rect, 0.20f, 0.87f), project(rect, 0.20f, 0.94f),
        project(rect, 0.80f, 0.94f), project(rect, 0.80f, 0.87f),
    )

    /**
     * Illustrative ground-plane projection in wheelbase units.
     *
     * Polarity is measured, do not flip it again (c73e735 and 455d0ef did, by eye). VF3 logs of
     * 2026-12-24 and 25: the largest rawAngle while signalling in D was positive in 41 of 45 left turns
     * and negative in 36 of 37 right turns, so POSITIVE = steering LEFT. The reverse picture is
     * mirrored like a rear-view mirror (588f59a), so the car's left is screen left and a positive
     * angle must bend LEFT. Only a change of the picture's mirroring may change this sign.
     */
    fun ackermann(rect: RegionRect, rawAngle: Int): List<List<Point2F>> {
        val curvature = tan(Math.toRadians(-rawAngle.coerceIn(-540, 540) / 10.0))
        return listOf(-0.30, 0.30).map { side ->
            (0..24).map { step ->
                val travel = step / 24.0 * 0.85
                val heading = travel * curvature
                val distance = if (curvature == 0.0) travel else sin(heading) / curvature
                val offset = if (curvature == 0.0) 0.0 else (1 - cos(heading)) / curvature
                val depth = distance - side * sin(heading)
                val lateral = offset + side * cos(heading)
                val perspective = 1.0 + depth * 0.75
                project(rect, (0.5 + lateral / perspective).toFloat(), (0.94 - depth / perspective * 0.65).toFloat())
            }
        }
    }

    private fun project(rect: RegionRect, u: Float, v: Float) =
        Point2F(rect.left + rect.width * u.coerceIn(0.04f, 0.96f), rect.top + rect.height * v.coerceIn(0.04f, 0.96f))
}
