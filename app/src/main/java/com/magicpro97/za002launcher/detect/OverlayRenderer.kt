package com.magicpro97.za002launcher.detect

import android.graphics.Canvas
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

            // Shape-only badge: no text ever. Blind spot = double border, collision = double border
            // plus a concentric inner ring, so the two read apart without a label.
            if (w.badge != null) {
                paint.strokeWidth = stroke * 2f
                canvas.drawRect(box, paint)
                if (!w.blind) {
                    canvas.drawCircle(
                        box.centerX(), box.centerY(),
                        box.width().coerceAtMost(box.height()) * 0.28f, paint,
                    )
                }
                paint.strokeWidth = stroke
            }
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
        // The frame centre the offset is measured from, faint: the lane bars' symmetry is readable.
        paint.alpha = 90
        canvas.drawLine(frameWidth / 2f, top, frameWidth / 2f, bottom, paint)
        paint.alpha = 255
    }
}
