package com.magicpro97.za002launcher.detect

/** Minimum mirror-px dimension to treat a pane crop as a usable camera/app view. */
internal const val MIN_PANE_CROP_PX = 32

/**
 * Maps an app pane [pane] (screen px, left/top/right/bottom) to a crop rectangle `[x, y, width, height]`
 * in the mirror bitmap (`w` x `h`), rounding inwards so no launcher pixels leak into the detector.
 * Returns `null` if the mapped region is smaller than [MIN_PANE_CROP_PX] in either axis.
 *
 * Cropping directly to the pane (instead of painting black bands around it on a 320x144 canvas)
 * ensures [FrameDetector]'s near/far ROIs and [mapBlob]'s centre-axis projection match the actual
 * camera pane rather than falling on black launcher mask pixels.
 */
internal fun paneCropBounds(pane: IntArray, screenW: Int, screenH: Int, w: Int, h: Int): IntArray? {
    if (pane.size < 4 || screenW <= 0 || screenH <= 0 || w <= 0 || h <= 0) return null
    val l = pane[0].coerceIn(0, screenW)
    val t = pane[1].coerceIn(0, screenH)
    val r = pane[2].coerceIn(0, screenW)
    val b = pane[3].coerceIn(0, screenH)
    val x0 = (l * w + screenW - 1) / screenW
    val y0 = (t * h + screenH - 1) / screenH
    val x1 = (r * w / screenW).coerceAtLeast(x0)
    val y1 = (b * h / screenH).coerceAtLeast(y0)
    val cw = x1 - x0
    val ch = y1 - y0
    if (cw < MIN_PANE_CROP_PX || ch < MIN_PANE_CROP_PX) return null
    return intArrayOf(x0, y0, cw, ch)
}

/**
 * The launcher's own drawing around the app pane [pane] (screen px, left/top/right/bottom), as bands
 * in the mirror's own pixels, four ints per band: left, top, right, bottom. Order above, below, left,
 * right; a zero-area band is dropped, so a pane covering the whole screen gives none.
 *
 * Everything outside the app window is this launcher: its rails, the still VF3 centre pane and the
 * widget cards. The model must not see any of it - it read that drawing as "Xe 4 bánh ~5 m" on every
 * frame - so the service paints these bands black before inference. The pane edges are rounded
 * inwards (ceil left/top, floor right/bottom) so a band never leaves a pixel of launcher showing.
 */
internal fun launcherMaskBands(pane: IntArray, screenW: Int, screenH: Int, w: Int, h: Int): IntArray {
    if (screenW <= 0 || screenH <= 0 || w <= 0 || h <= 0) return IntArray(0)
    val l = pane[0].coerceIn(0, screenW)
    val t = pane[1].coerceIn(0, screenH)
    val r = pane[2].coerceIn(0, screenW)
    val b = pane[3].coerceIn(0, screenH)
    val x0 = (l * w + screenW - 1) / screenW
    val y0 = (t * h + screenH - 1) / screenH
    val x1 = (r * w / screenW).coerceAtLeast(x0)
    val y1 = (b * h / screenH).coerceAtLeast(y0)
    val bands = ArrayList<Int>(16)
    fun band(left: Int, top: Int, right: Int, bottom: Int) {
        if (right > left && bottom > top) {
            bands += left
            bands += top
            bands += right
            bands += bottom
        }
    }
    band(0, 0, w, y0)
    band(0, y1, w, h)
    band(0, y0, x0, y1)
    band(x1, y0, w, y1)
    return bands.toIntArray()
}
