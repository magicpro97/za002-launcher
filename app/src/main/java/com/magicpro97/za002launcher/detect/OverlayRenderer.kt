package com.magicpro97.za002launcher.detect

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * Draws warnings over a frame: box, class label, estimated distance, colour from the warn level.
 * Plain Canvas so the Compose pane and the emulator evidence harness draw the exact same pixels.
 */
object OverlayRenderer {

    const val YELLOW = 0xFFFFC107.toInt()
    const val ORANGE = 0xFFFF9800.toInt()
    const val RED = 0xFFF44336.toInt()
    const val GREY = 0xFF9E9E9E.toInt()

    fun colorFor(level: WarnLevel): Int = when (level) {
        WarnLevel.NONE -> GREY
        WarnLevel.YELLOW -> YELLOW
        WarnLevel.ORANGE -> ORANGE
        WarnLevel.RED -> RED
    }

    fun draw(canvas: Canvas, warnings: List<Warning>, frameWidth: Int, frameHeight: Int) {
        val stroke = (frameHeight / 200f).coerceAtLeast(1.5f)
        val textSize = (frameHeight / 32f).coerceAtLeast(10f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val box = RectF()
        for (w in warnings) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = colorFor(w.level)
            box.set(w.left, w.top, w.right, w.bottom)
            canvas.drawRect(box, paint)

            paint.style = Paint.Style.FILL
            paint.textSize = textSize
            val label = w.label
            val tw = paint.measureText(label)
            // Above the box when it fits, inside its top edge otherwise.
            val baseline = if (w.top - stroke - textSize / 3f > textSize) w.top - stroke - textSize / 3f else w.top + textSize + stroke
            canvas.drawRect(
                w.left, baseline - textSize, w.left + tw + textSize * 0.4f, baseline + textSize * 0.25f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = colorFor(w.level) },
            )
            canvas.drawText(label, w.left + textSize * 0.2f, baseline, paint.apply { color = Color.BLACK })
            paint.color = colorFor(w.level)
        }
    }
}
