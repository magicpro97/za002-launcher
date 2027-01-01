package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot

/** Offline replica of the split pane, never touches GL or holds a Camera2 image. */
internal fun surroundBmp(
    pixels: ByteArray, width: Int, height: Int, map: CameraMap,
    tiles: Map<CameraViewAngle, QuadTileCalibration>, insets: Map<CameraQuadrant, QuadTileInset>,
    allowed: () -> Boolean,
): ByteArray? {
    if (!allowed()) return null
    require(width in 4..1280 && height in 4..720 && width % 2 == 0 && height % 2 == 0)
    val size = width * height
    require(pixels.size == size * 3 / 2)
    val layout = quadTwoPieceLayout(SURROUND_W, 720f)
    val qw = width / 2
    val qh = height / 2
    val slots = CameraMap.angles.map { angle ->
        val slot = map.slot(angle)
        val quadrant = CameraQuadrant.fromIndex(slot.quadrant)
        val sideways = slot.rotationDeg == 90 || slot.rotationDeg == 270
        val sw = (if (sideways) qh else qw).toFloat()
        val sh = (if (sideways) qw else qh).toFloat()
        val region = layout.region(angle)
        val b = region.drawBounds
        val tile = computeQuadTileImageTransform(
            sw, sh, b.right - b.left, b.bottom - b.top, angle,
            insets[quadrant] ?: QuadTileInset(), tiles[angle] ?: QuadTileCalibration.IDENTITY,
            region.visibleAnchor.x - b.left, region.visibleAnchor.y - b.top,
        )
        val matrix = CameraGlMath.buildTilePxToQuadMatrix(
            tile, sw, sh, b.left, b.top, slot.rotationDeg, slot.flipX, slot.flipY,
        )
        quadrant to matrix
    }
    fun sample(index: Int, x: Float, y: Float): Int {
        val (q, m) = slots[index]
        val u = q.col * qw + ((m[0]*x + m[3]*y + m[6])*qw).toInt().coerceIn(0, qw-1)
        val v = q.row * qh + ((m[1]*x + m[4]*y + m[7])*qh).toInt().coerceIn(0, qh-1)
        val chroma = size + (v/2)*qw + u/2
        val luma = 298 * ((pixels[v*width+u].toInt() and 255) - 16) + 128
        val cb = (pixels[chroma].toInt() and 255) - 128
        val cr = (pixels[chroma+size/4].toInt() and 255) - 128
        val red = ((luma + 409*cr) shr 8).coerceIn(0, 255)
        val green = ((luma - 100*cb - 208*cr) shr 8).coerceIn(0, 255)
        val blue = ((luma + 516*cb) shr 8).coerceIn(0, 255)
        return (red shl 16) or (green shl 8) or blue
    }
    fun feather(distance: Float): Float {
        val t = (0.5f + distance / (2 * layout.featherHalfPx)).coerceIn(0f, 1f)
        return t*t*(3-2*t)
    }
    // Uncompressed 24-bit BMP: fixed allocation, 4-byte row alignment, bottom row first.
    val out = ByteBuffer.allocate(54 + 800 * 360).order(ByteOrder.LITTLE_ENDIAN)
    out.put(66).put(77).putInt(out.capacity()).putInt(0).putInt(54)
    out.putInt(40).putInt(266).putInt(360).putShort(1).putShort(24)
    val cx = layout.centerX
    val cy = layout.centerY
    val dy = layout.height - cy
    val length = hypot(cx, dy)
    for (row in 0 until 360) {
        if (row % 16 == 0 && !allowed()) return null
        out.position(54 + (359-row)*800)
        val y = row*2 + 1f
        val front = feather(layout.frontSplitY - y)
        for (col in 0 until 266) {
            val x = col*2 + 1f
            val rear = feather(((y-cy)*cx - abs(x-cx)*dy) / length)
            val f = if (front > 0) sample(0,x,y) else 0
            val b = if (front < 1 && rear > 0) sample(1,x,y) else 0
            val s = if (front < 1 && rear < 1) sample(if (x < cx) 2 else 3,x,y) else 0
            for (shift in 0..16 step 8) {
                val cluster = ((b shr shift) and 255)*rear + ((s shr shift) and 255)*(1-rear)
                out.put((((f shr shift) and 255)*front + cluster*(1-front) + 0.5f).toInt().toByte())
            }
        }
    }
    return out.array()
}
