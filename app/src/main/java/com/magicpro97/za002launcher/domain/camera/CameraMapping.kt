package com.magicpro97.za002launcher.domain.camera

/**
 * Pure normalized Region of Interest `[left..right] × [top..bottom]` inside `[0..1] × [0..1]`.
 * Kept independent of `android.graphics.RectF` so JVM unit tests verify geometry without Android stubs.
 */
data class NormalizedRoi(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    companion object {
        val FULL = NormalizedRoi(0f, 0f, 1f, 1f)
        val QUAD_TOP_LEFT = NormalizedRoi(0f, 0f, 0.5f, 0.5f)
        val QUAD_TOP_RIGHT = NormalizedRoi(0.5f, 0f, 1f, 0.5f)
        val QUAD_BOTTOM_LEFT = NormalizedRoi(0f, 0.5f, 0.5f, 1f)
        val QUAD_BOTTOM_RIGHT = NormalizedRoi(0.5f, 0.5f, 1f, 1f)

        fun forQuadrant(q: CameraQuadrant): NormalizedRoi = when (q) {
            CameraQuadrant.TOP_LEFT -> QUAD_TOP_LEFT
            CameraQuadrant.TOP_RIGHT -> QUAD_TOP_RIGHT
            CameraQuadrant.BOTTOM_LEFT -> QUAD_BOTTOM_LEFT
            CameraQuadrant.BOTTOM_RIGHT -> QUAD_BOTTOM_RIGHT
        }
    }
}

internal data class CameraMapping(
    val roi: NormalizedRoi,
    val rotation: Int,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
) {
    fun uprightAspect(bufferWidth: Int, bufferHeight: Int): Float {
        val aspect = bufferWidth * roi.width / (bufferHeight * roi.height)
        return if (rotation == 90 || rotation == 270) 1f / aspect else aspect
    }
}
