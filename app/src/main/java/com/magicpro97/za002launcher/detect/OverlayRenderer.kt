package com.magicpro97.za002launcher.detect

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.hypot

/**
 * Draws one detected frame over the camera view: lane lines, fading ghosts of boxes that left,
 * motion trails, the boxes with class + distance, and a direction arrow whose length follows the
 * measured pixel speed. Plain Canvas so the Compose pane and the emulator evidence harness draw the
 * exact same pixels.
 */
object OverlayRenderer {

    const val YELLOW = 0xFFFFC107.toInt()
    const val ORANGE = 0xFFFF9800.toInt()
    const val RED = 0xFFF44336.toInt()
    const val GREY = 0xFF9E9E9E.toInt()
    const val GREEN = 0xFF4CAF50.toInt()

    // Lane ladder, the owner's colours: white when holding, yellow when drifting, red when past the
    // line. White is the paint itself; nothing on the box ladder is white, so it cannot be misread.
    const val LANE_HOLD = 0xFFFFFFFF.toInt()
    const val LANE_DRIFT = 0xFFFFC107.toInt()
    const val LANE_OVER = 0xFFF44336.toInt()

    /** Below this the arrow is model jitter, not motion. */
    const val ARROW_MIN_PX_PER_S = 25f

    fun colorFor(level: WarnLevel): Int = when (level) {
        WarnLevel.NONE -> GREY
        WarnLevel.YELLOW -> YELLOW
        WarnLevel.ORANGE -> ORANGE
        WarnLevel.RED -> RED
    }

    fun colorFor(level: LaneLevel): Int = when (level) {
        LaneLevel.GREEN -> LANE_HOLD
        LaneLevel.YELLOW -> LANE_DRIFT
        LaneLevel.ORANGE -> LANE_OVER
    }

    /** Plain warnings, no tracking: the evidence harness and the soak test still call this. */
    fun draw(canvas: Canvas, warnings: List<Warning>, frameWidth: Int, frameHeight: Int) {
        val tracks = warnings.mapIndexed { i, w -> Track(i + 1, w, 0f, 0f, emptyList()) }
        draw(canvas, Scene(tracks, emptyList()), null, frameWidth, frameHeight)
    }

    fun draw(canvas: Canvas, scene: Scene, lane: LaneFit?, frameWidth: Int, frameHeight: Int) {
        val stroke = (frameHeight / 200f).coerceAtLeast(1.5f)
        val textSize = (frameHeight / 32f).coerceAtLeast(10f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (lane != null) drawLane(canvas, lane, paint, stroke * 2f, frameWidth, frameHeight)

        // Ghosts first: they belong behind everything the model sees right now.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        for (g in scene.ghosts) {
            paint.color = colorFor(g.warning.level)
            paint.alpha = (255 * g.alpha * 0.7f).toInt()
            canvas.drawRect(g.warning.left, g.warning.top, g.warning.right, g.warning.bottom, paint)
        }

        val box = RectF()
        for (t in scene.tracks) {
            val w = t.warning
            // Badge chip: blind spot / collision first, then the box + distance label.
            val label = w.badge?.let { "$it · ${w.label}" } ?: w.label
            // Trail: the same box as it was, older = fainter, so the eye reads where it came from.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = colorFor(w.level)
            for ((i, old) in t.trail.withIndex()) {
                paint.alpha = (40 + 40 * (i + 1)).coerceAtMost(120)
                canvas.drawRect(old.left, old.top, old.right, old.bottom, paint)
            }
            paint.alpha = 255
            box.set(w.left, w.top, w.right, w.bottom)
            canvas.drawRect(box, paint)

            paint.style = Paint.Style.FILL
            paint.textSize = textSize
            val tw = paint.measureText(label)
            // Above the box when it fits, inside its top edge otherwise.
            val baseline = if (w.top - stroke - textSize / 3f > textSize) w.top - stroke - textSize / 3f else w.top + textSize + stroke
            canvas.drawRect(
                w.left, baseline - textSize, w.left + tw + textSize * 0.4f, baseline + textSize * 0.25f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = colorFor(w.level) },
            )
            canvas.drawText(
                label, w.left + textSize * 0.2f, baseline,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.BLACK },
            )
            paint.color = colorFor(w.level)
            drawArrow(canvas, t, paint, stroke, frameHeight)
        }
    }

    /** A short ray from the box centre along the motion vector; length follows speed, capped. */
    private fun drawArrow(canvas: Canvas, t: Track, paint: Paint, stroke: Float, frameHeight: Int) {
        val speed = hypot(t.vxPxPerS, t.vyPxPerS)
        if (speed < ARROW_MIN_PX_PER_S) return
        val cx = (t.warning.left + t.warning.right) / 2f
        val cy = (t.warning.top + t.warning.bottom) / 2f
        val length = (speed * 0.06f).coerceAtMost(frameHeight * 0.18f)
        val ux = t.vxPxPerS / speed
        val uy = t.vyPxPerS / speed
        val tipX = cx + ux * length
        val tipY = cy + uy * length
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke * 1.5f
        paint.alpha = 255
        canvas.drawLine(cx, cy, tipX, tipY, paint)
        // Head: two short back-swept strokes, no trig beyond the unit vector we already have.
        val head = (length * 0.35f).coerceAtMost(frameHeight / 24f)
        canvas.drawLine(tipX, tipY, tipX - (ux * head + uy * head), tipY - (uy * head - ux * head), paint)
        canvas.drawLine(tipX, tipY, tipX - (ux * head - uy * head), tipY - (uy * head + ux * head), paint)
    }

    private fun drawLane(
        canvas: Canvas,
        lane: LaneFit,
        paint: Paint,
        stroke: Float,
        frameWidth: Int,
        frameHeight: Int,
    ) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.alpha = 255
        paint.color = colorFor(lane.level)
        val top = lane.topY.coerceIn(0f, frameHeight - 1f)
        val bottom = lane.bottomY.coerceIn(0f, frameHeight - 1f)
        val steps = 4
        for (edge in 0..1) {
            val path = Path()
            for (i in 0..steps) {
                val y = top + (bottom - top) * i / steps
                val x = if (edge == 0) lane.leftAt(y) else lane.rightAt(y)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, paint)
        }
        // The frame centre the offset is measured from, faint: makes the chip's claim checkable.
        paint.alpha = 90
        canvas.drawLine(frameWidth / 2f, top, frameWidth / 2f, bottom, paint)
        paint.alpha = 255

        // Named warning, in the lane's own cool colour: "the line moved colour" is not enough for a
        // driver to tell lane drift from a collision box.
        if (lane.level != LaneLevel.GREEN) {
            val text = "LỆCH LÀN ${"%.2f".format(kotlin.math.abs(lane.offset))}"
            val size = (frameHeight / 24f).coerceAtLeast(14f)
            paint.style = Paint.Style.FILL
            paint.textSize = size
            val w = paint.measureText(text)
            val baseline = bottom - stroke * 6f
            canvas.drawRect(
                frameWidth * 0.02f, baseline - size, frameWidth * 0.02f + w + size * 0.4f,
                baseline + size * 0.25f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = paint.color },
            )
            canvas.drawText(
                text, frameWidth * 0.02f + size * 0.2f, baseline,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.BLACK },
            )
        }
    }
}
