package com.magicpro97.za002launcher.detect

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

internal object ReverseGuidelineMath {
    fun guides(rect: RegionRect, rawAngle: Int?): List<List<Point2F>> {
        val rails = ackermann(rect, rawAngle ?: 0)
        return buildList {
            addAll(rails)
            if (rawAngle == null) add(staticBumper(rect))
            // Reference bars along the same path, without unverified metric labels.
            for (step in listOf(8, 16, 24)) add(listOf(rails[0][step], rails[1][step]))
        }
    }

    fun staticBumper(rect: RegionRect): List<Point2F> = listOf(
        project(rect, 0.20f, 0.87f), project(rect, 0.20f, 0.94f),
        project(rect, 0.80f, 0.94f), project(rect, 0.80f, 0.87f),
    )

    /**
     * Illustrative ground-plane projection in wheelbase units. Positive raw angles turn
     * toward screen right in the fixture. Vehicle sign and projection require validation.
     */
    fun ackermann(rect: RegionRect, rawAngle: Int): List<List<Point2F>> {
        val curvature = tan(Math.toRadians(rawAngle.coerceIn(-540, 540) / 10.0))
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
