package com.magicpro97.za002launcher.domain.adas

import com.magicpro97.za002launcher.domain.camera.BodyLine
import kotlin.math.ceil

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
