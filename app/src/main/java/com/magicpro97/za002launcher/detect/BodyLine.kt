package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import kotlin.math.ceil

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

// Sample the centre of each column in the upright frame. Extend both ends horizontally.
internal fun bodyShare(box: Warning, line: BodyLine, width: Int, height: Int): Float {
    val w = box.right - box.left
    val h = box.bottom - box.top
    if (w <= 0 || h <= 0) return 0f
    val columns = ceil(w).toInt()
    var sum = 0.0
    for (i in 0 until columns) {
        val x = box.left + (i + 0.5) * w / columns
        val pos = ((100 * x / width - 5) / 15).coerceIn(0.0, 6.0)
        val k = pos.toInt().coerceAtMost(5)
        val y = line.points[k] + (line.points[k + 1] - line.points[k]) * (pos - k)
        sum += (box.bottom - y * height / 100).coerceIn(0.0, h.toDouble())
    }
    return (sum / columns / h).toFloat()
}

internal fun Warning.onBody(line: BodyLine?, width: Int, height: Int) =
    line != null && bodyShare(this, line, width, height) >= 0.5f
