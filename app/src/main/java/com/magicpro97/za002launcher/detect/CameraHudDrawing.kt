package com.magicpro97.za002launcher.detect

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle

/* Marks shared by the camera screens. All of them are drawn here from plain shapes. */

internal const val DOCK_ARGB = 0xE110141C.toInt()
internal const val DOCK_INK_ARGB = 0xFFE8ECF2.toInt()
internal const val DOCK_ON_ARGB = 0xFFFFB020.toInt()
private const val BUTTON_ARGB = 0xCD141822.toInt()

internal val CAMERA_NAMES = mapOf(
    CameraViewAngle.FRONT to "Phía trước",
    CameraViewAngle.REAR to "Phía sau",
    CameraViewAngle.LEFT to "Bên trái",
    CameraViewAngle.RIGHT to "Bên phải",
)

internal fun drawCameraLabel(canvas: Canvas, text: String, centerX: Float, size: Float, d: Float, paint: Paint) {
    paint.textSize = size
    paint.color = Color.BLACK
    canvas.drawText(text, centerX + d, 52f * d, paint)
    paint.color = Color.WHITE
    canvas.drawText(text, centerX, 50f * d, paint)
}

/** The close button whose right margin starts at [right]. */
internal fun drawCloseButton(canvas: Canvas, right: Float, d: Float, fill: Paint, stroke: Paint) {
    val rect = closeRect(right, d)
    fill.color = BUTTON_ARGB
    canvas.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, 16f * d, 16f * d, fill)
    val arm = 10f * d
    stroke.color = Color.WHITE
    stroke.strokeWidth = 4f * d
    canvas.drawLine(rect.centerX - arm, rect.centerY - arm, rect.centerX + arm, rect.centerY + arm, stroke)
    canvas.drawLine(rect.centerX + arm, rect.centerY - arm, rect.centerX - arm, rect.centerY + arm, stroke)
}

/** A small car seen from above with a mark on the side the button shows. [top] is the roof line of that car. */
internal fun drawDockIcon(
    canvas: Canvas, item: DockItem, cx: Float, top: Float, d: Float, color: Int, fill: Paint, stroke: Paint,
) {
    fill.color = color
    stroke.color = color
    stroke.strokeWidth = 2.4f * d
    fun box(l: Float, t: Float, r: Float, b: Float, radius: Float, paint: Paint) =
        canvas.drawRoundRect(cx + l * d, top + t * d, cx + r * d, top + b * d, radius * d, radius * d, paint)
    fun triangle(vararg p: Float) = canvas.drawPath(Path().apply {
        moveTo(cx + p[0] * d, top + p[1] * d)
        lineTo(cx + p[2] * d, top + p[3] * d)
        lineTo(cx + p[4] * d, top + p[5] * d)
        close()
    }, fill)
    if (item != DockItem.SINGLE && item != DockItem.MORE) box(-8f, -1f, 8f, 27f, 5f, stroke)
    if (item == DockItem.LEFT || item == DockItem.SIDES) triangle(-13f, 3f, -13f, 23f, -24f, 13f)
    if (item == DockItem.RIGHT || item == DockItem.SIDES) triangle(13f, 3f, 13f, 23f, 24f, 13f)
    when (item) {
        DockItem.FRONT -> triangle(-12f, -5f, 12f, -5f, 0f, -15f)
        DockItem.REAR -> triangle(-9f, 31f, 9f, 31f, 0f, 38f)
        DockItem.WHEELS -> for (x in listOf(-14f, 8f)) for (y in listOf(2f, 16f)) box(x, y, x + 6f, y + 9f, 2f, fill)
        DockItem.SINGLE -> {
            box(-18f, 0f, 18f, 26f, 5f, stroke)
            canvas.drawCircle(cx, top + 13f * d, 6f * d, fill)
        }
        DockItem.MORE -> for (x in listOf(-14f, 0f, 14f)) canvas.drawCircle(cx + x * d, top + 13f * d, 3.5f * d, fill)
        else -> Unit
    }
}
