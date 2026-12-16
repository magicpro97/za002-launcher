package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.withClip
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Hardware-accelerated GPU `ComposeShader` renderer for the 2-piece Camera 360 layout
 * (`FRONT` strip + `Cụm sau [LEFT + REAR + RIGHT]`), shared 1:1 by Android Canvas
 * (`FullScreen360OverlayView`) and Compose (`CarCenteredQuadViewport`).
 *
 * Performance guarantees for Android 10 (API 29, PowerVR GE8322, 10–15 fps):
 * - **Zero `canvas.saveLayer(...)`** (avoids 8–16 MB FBO bandwidth per frame).
 * - **Zero per-frame allocations** in steady state: `ALPHA_8` masks are computed once per
 *   `(width, height)` resize; 2-slot ping-pong `ComposeShader` caches match `ScreenCaptureService`'s
 *   double-buffered preview bitmaps.
 * - Automatically switches to crisp `0 px` hard-clip seams in Calibration mode (`calibrating = true`)
 *   with zero pixel shift between view and calibration modes.
 */
internal class QuadTwoPieceRenderer {

    private var cachedW = 0
    private var cachedH = 0
    private var cachedLayout: QuadTwoPieceLayout? = null
    private var frontMaskBitmap: Bitmap? = null
    private var frontMaskShader: BitmapShader? = null
    private var rearMaskBitmap: Bitmap? = null
    private var rearMaskShader: BitmapShader? = null
    private var rearMaskScaleX = 1f
    private var rearMaskScaleY = 1f

    private val frontShaderCache = PingPongShaderCache()
    private val rearShaderCache = PingPongShaderCache()

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val featherPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val camMatrix = Matrix()
    private val maskMatrix = Matrix()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val clipPath = Path()

    /** Returns the cached [QuadTwoPieceLayout] for `(w × h)`, recomputing masks only on size change. */
    fun ensureLayout(width: Float, height: Float): QuadTwoPieceLayout {
        val wi = width.roundToInt().coerceAtLeast(1)
        val hi = height.roundToInt().coerceAtLeast(1)
        val existing = cachedLayout
        if (existing != null && cachedW == wi && cachedH == hi) {
            return existing
        }
        val layout = quadTwoPieceLayout(width, height)
        rebuildMasks(wi, hi, layout)
        cachedW = wi
        cachedH = hi
        cachedLayout = layout
        return layout
    }

    /**
     * Draws all 4 camera regions inside `(originX, originY, width, height)` in canonical
     * [QUAD_TWO_PIECE_PAINT_ORDER] (`LEFT → RIGHT → REAR → FRONT`), followed by the center VF3 car.
     *
     * When [calibrating] is `false`, `REAR` and `FRONT` blend smoothly over `LEFT`/`RIGHT` via GPU
     * `ComposeShader(BitmapShader(cam), BitmapShader(alphaMask8), DST_IN)`.
     * When [calibrating] is `true`, all 4 regions render with crisp `0 px` polygon boundaries so
     * users can align seams pixel-accurately.
     */
    fun drawComposite(
        canvas: Canvas,
        originX: Float,
        originY: Float,
        width: Float,
        height: Float,
        bitmaps: (CameraViewAngle) -> Bitmap?,
        insets: (CameraViewAngle) -> QuadTileInset,
        calibrations: (CameraViewAngle) -> QuadTileCalibration,
        placeholderArgb: Int,
        calibrating: Boolean,
    ): QuadTwoPieceLayout {
        val layout = ensureLayout(width, height)
        for (region in layout.regionsInPaintOrder) {
            val angle = region.angle
            val bmp = bitmaps(angle)?.takeIf { !it.isRecycled }
            val inset = insets(angle)
            val warp = calibrations(angle)
            val useFeather = !calibrating &&
                layout.featherHalfPx > 0f &&
                (angle == CameraViewAngle.FRONT || angle == CameraViewAngle.REAR)

            if (bmp != null) {
                val drawBounds = region.drawBounds
                val localAnchorX = region.visibleAnchor.x - drawBounds.left
                val localAnchorY = region.visibleAnchor.y - drawBounds.top
                val (focusU, focusV) = defaultQuadSourceFocus(angle, bmp.width.toFloat(), bmp.height.toFloat())
                val tx = computeQuadTileImageTransform(
                    bmpW = bmp.width.toFloat(),
                    bmpH = bmp.height.toFloat(),
                    cellW = drawBounds.width,
                    cellH = drawBounds.height,
                    angle = angle,
                    inset = inset,
                    warp = warp,
                    anchorX = localAnchorX,
                    anchorY = localAnchorY,
                    sourceFocusU = focusU,
                    sourceFocusV = focusV,
                )
                if (useFeather) {
                    drawFeatheredRegion(canvas, originX, originY, region, bmp, tx)
                } else {
                    drawSharpRegion(
                        canvas = canvas,
                        originX = originX,
                        originY = originY,
                        region = region,
                        bmp = bmp,
                        tx = tx,
                        useFullDrawRectClip = !calibrating,
                    )
                }
            } else {
                // Fallback placeholder when a camera stream is not yet delivering frames.
                placeholderPaint.color = placeholderArgb
                setPolygonPath(clipPath, originX, originY, region.sharpClipPolygon)
                canvas.drawPath(clipPath, placeholderPaint)
            }
        }
        return layout
    }

    private fun drawSharpRegion(
        canvas: Canvas,
        originX: Float,
        originY: Float,
        region: QuadTwoPieceRegion,
        bmp: Bitmap,
        tx: TileImageTransform,
        useFullDrawRectClip: Boolean,
    ) {
        val db = region.drawBounds
        srcRect.set(tx.srcLeft, tx.srcTop, tx.srcLeft + tx.srcWidth, tx.srcTop + tx.srcHeight)
        dstRect.set(
            originX + db.left + tx.baseDstLeft,
            originY + db.top + tx.baseDstTop,
            originX + db.left + tx.baseDstRight,
            originY + db.top + tx.baseDstBottom,
        )
        val px = originX + db.left + tx.pivotX
        val py = originY + db.top + tx.pivotY
        if (useFullDrawRectClip) {
            canvas.withClip(
                originX + db.left,
                originY + db.top,
                originX + db.right,
                originY + db.bottom,
            ) {
                translate(tx.translateX, tx.translateY)
                rotate(tx.rotDeg, px, py)
                scale(tx.warpScale, tx.warpScale, px, py)
                drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
            }
        } else {
            setPolygonPath(clipPath, originX, originY, region.sharpClipPolygon)
            canvas.withClip(clipPath) {
                translate(tx.translateX, tx.translateY)
                rotate(tx.rotDeg, px, py)
                scale(tx.warpScale, tx.warpScale, px, py)
                drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
            }
        }
    }

    private fun drawFeatheredRegion(
        canvas: Canvas,
        originX: Float,
        originY: Float,
        region: QuadTwoPieceRegion,
        bmp: Bitmap,
        tx: TileImageTransform,
    ) {
        val db = region.drawBounds
        val maskShader = if (region.angle == CameraViewAngle.FRONT) frontMaskShader else rearMaskShader
        val cache = if (region.angle == CameraViewAngle.FRONT) frontShaderCache else rearShaderCache
        if (maskShader == null) {
            drawSharpRegion(canvas, originX, originY, region, bmp, tx, useFullDrawRectClip = false)
            return
        }

        // Exact 1:1 matrix equivalence with drawSharpRegion's drawBitmap + scale/rotate/translate.
        camMatrix.reset()
        camMatrix.postTranslate(-tx.srcLeft.toFloat(), -tx.srcTop.toFloat())
        camMatrix.postScale(
            (tx.baseDstRight - tx.baseDstLeft) / tx.srcWidth.toFloat(),
            (tx.baseDstBottom - tx.baseDstTop) / tx.srcHeight.toFloat(),
        )
        camMatrix.postTranslate(tx.baseDstLeft, tx.baseDstTop)
        camMatrix.postScale(tx.warpScale, tx.warpScale, tx.pivotX, tx.pivotY)
        camMatrix.postRotate(tx.rotDeg, tx.pivotX, tx.pivotY)
        camMatrix.postTranslate(tx.translateX, tx.translateY)
        camMatrix.postTranslate(originX + db.left, originY + db.top)

        maskMatrix.reset()
        if (region.angle == CameraViewAngle.FRONT) {
            maskMatrix.postTranslate(originX, originY)
        } else {
            maskMatrix.postScale(rearMaskScaleX, rearMaskScaleY)
            maskMatrix.postTranslate(originX, originY + db.top)
        }
        maskShader.setLocalMatrix(maskMatrix)

        val pair = cache.getOrCreate(bmp, maskShader)
        pair.camShader.setLocalMatrix(camMatrix)
        featherPaint.shader = pair.composeShader
        canvas.drawRect(
            originX + db.left,
            originY + db.top,
            originX + db.right,
            originY + db.bottom,
            featherPaint,
        )
        featherPaint.shader = null
    }

    private fun rebuildMasks(w: Int, h: Int, layout: QuadTwoPieceLayout) {
        releaseMasks()
        val half = layout.featherHalfPx

        // 1. FRONT alpha mask: depends only on Y -> 4 × frontH ALPHA_8 strip (< 2 KB RAM).
        val frontH = ceil(layout.front.drawBounds.bottom.toDouble()).toInt().coerceIn(2, h)
        val fMaskW = 4
        val fBytes = ByteArray(fMaskW * frontH)
        for (y in 0 until frontH) {
            val a = (frontFeatherAlpha(y + 0.5f, layout.frontSplitY, half) * 255f)
                .roundToInt()
                .coerceIn(0, 255)
                .toByte()
            val row = y * fMaskW
            fBytes[row] = a
            fBytes[row + 1] = a
            fBytes[row + 2] = a
            fBytes[row + 3] = a
        }
        val fBmp = Bitmap.createBitmap(fMaskW, frontH, Bitmap.Config.ALPHA_8).apply {
            copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(fBytes))
        }
        frontMaskBitmap = fBmp
        frontMaskShader = BitmapShader(fBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)

        // 2. REAR alpha mask: 1/2 resolution ALPHA_8 (~135 KB on 1576×640) with GPU bilinear filter.
        val rearTop = layout.rear.drawBounds.top
        val rearH = (layout.rear.drawBounds.bottom - rearTop).coerceAtLeast(2f)
        val rMaskW = ((w + 1) / 2).coerceAtLeast(2)
        val rMaskH = ((ceil(rearH.toDouble()).toInt() + 1) / 2).coerceAtLeast(2)
        rearMaskScaleX = w.toFloat() / rMaskW.toFloat()
        rearMaskScaleY = rearH / rMaskH.toFloat()
        val rBytes = ByteArray(rMaskW * rMaskH)
        for (my in 0 until rMaskH) {
            val vy = rearTop + (my + 0.5f) * rearMaskScaleY
            val row = my * rMaskW
            for (mx in 0 until rMaskW) {
                val vx = (mx + 0.5f) * rearMaskScaleX
                val a = (rearFeatherAlpha(vx, vy, layout.width, layout.height, half) * 255f)
                    .roundToInt()
                    .coerceIn(0, 255)
                    .toByte()
                rBytes[row + mx] = a
            }
        }
        val rBmp = Bitmap.createBitmap(rMaskW, rMaskH, Bitmap.Config.ALPHA_8).apply {
            copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(rBytes))
        }
        rearMaskBitmap = rBmp
        rearMaskShader = BitmapShader(rBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }

    fun release() {
        releaseMasks()
        cachedLayout = null
        cachedW = 0
        cachedH = 0
    }

    private fun releaseMasks() {
        frontShaderCache.clear()
        rearShaderCache.clear()
        frontMaskShader = null
        rearMaskShader = null
        frontMaskBitmap?.let { if (!it.isRecycled) it.recycle() }
        frontMaskBitmap = null
        rearMaskBitmap?.let { if (!it.isRecycled) it.recycle() }
        rearMaskBitmap = null
    }

    private class CachedPair(
        val bitmap: Bitmap,
        val maskShader: BitmapShader,
        val camShader: BitmapShader,
        val composeShader: ComposeShader,
    )

    /** 2-slot cache matching ping-pong preview bitmaps for 0 allocs/frame in steady state. */
    private class PingPongShaderCache {
        private var slot0: CachedPair? = null
        private var slot1: CachedPair? = null
        private var nextEvict = 0

        fun getOrCreate(bitmap: Bitmap, maskShader: BitmapShader): CachedPair {
            slot0?.let { if (it.bitmap === bitmap && it.maskShader === maskShader) return it }
            slot1?.let { if (it.bitmap === bitmap && it.maskShader === maskShader) return it }
            val camShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val composed = ComposeShader(camShader, maskShader, PorterDuff.Mode.DST_IN)
            val created = CachedPair(bitmap, maskShader, camShader, composed)
            if (nextEvict == 0) {
                slot0 = created
                nextEvict = 1
            } else {
                slot1 = created
                nextEvict = 0
            }
            return created
        }

        fun clear() {
            slot0 = null
            slot1 = null
            nextEvict = 0
        }
    }
}

/** Populates [out] with the closed polygon [points] translated by `(originX, originY)`. */
internal fun setPolygonPath(
    out: Path,
    originX: Float,
    originY: Float,
    points: List<Point2F>,
) {
    out.reset()
    if (points.isEmpty()) return
    out.moveTo(originX + points[0].x, originY + points[0].y)
    for (i in 1 until points.size) {
        out.lineTo(originX + points[i].x, originY + points[i].y)
    }
    out.close()
}
