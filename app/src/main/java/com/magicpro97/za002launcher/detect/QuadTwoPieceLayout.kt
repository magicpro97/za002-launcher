package com.magicpro97.za002launcher.detect

import androidx.compose.runtime.Immutable
import kotlin.math.hypot
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle

/**
 * Pure-JVM Single Source of Truth for the 2-piece Camera 360 surround layout:
 * - Piece 1 (`FRONT`): full-width top strip `[0..W] × [0..frontSplitY]`.
 * - Piece 2 (`Cụm sau`): `LEFT` wing + `REAR` bottom triangle + `RIGHT` wing sharing the
 *   bottom `~64%` of viewport height, with the top-down VF3 car centered at `(W/2, H/2)`.
 *
 * Consumed 1:1 by all 5 4-cam surfaces:
 * 1. Home 4-Cam (`CarCenteredQuadViewport`)
 * 2. Fullscreen 360 4-Cam (`FullScreen360OverlayView`)
 * 3. Fullscreen 360 Mini-Quad (`FullScreen360OverlayView` in single-cam & reverse gear)
 * 4. Fullscreen 360 Compose Fallback (`FullScreen360ComposeFallback`)
 * 5. Settings 4-Cam Preview (`QuadTileCalibrationEditor`)
 */

/** Physical VinFast VF3 width/length aspect ratio (`1679 mm / 3190 mm = 0.526 ≈ 0.53`). */
internal const val VF3_ASPECT_W_OVER_H = 0.53f

/** Top strip height fraction for `FRONT`; leaves `64%` vertical height for the rear cluster. */
internal const val QUAD_TWO_PIECE_FRONT_SPLIT_FRAC = 0.36f

/**
 * Back-to-front draw order for the 2-piece feathered composite:
 * 1. `LEFT` & `RIGHT` opaque base wings (under-bleeding across both `frontSplitY` and the two
 *    bottom diagonals so zero black cracks can ever appear).
 * 2. `REAR` feathered over the two bottom diagonals `(cx, cy) → (0, H)` and `(cx, cy) → (W, H)`.
 * 3. `FRONT` feathered over the horizontal top seam `frontSplitY ± halfFeather`.
 */
internal val QUAD_TWO_PIECE_PAINT_ORDER: List<CameraViewAngle> = listOf(
    CameraViewAngle.LEFT,
    CameraViewAngle.RIGHT,
    CameraViewAngle.REAR,
    CameraViewAngle.FRONT,
)

@Immutable
internal data class Point2F(val x: Float, val y: Float)

@Immutable
internal data class QuadTwoPieceRegion(
    val angle: CameraViewAngle,
    /** Exact geometric polygon (CW, strictly convex) for sharp calibration clip, dim, and highlight. */
    val polygon: List<Point2F>,
    /** Sharp clip polygon for calibration mode (`calibrating == true`), with 1 px under-bleed on base wings. */
    val sharpClipPolygon: List<Point2F>,
    /** Axis-aligned bounding box of [polygon] (used for touch pan normalization). */
    val bounds: RegionRect,
    /** Expanded draw rect covering the full feather overlap band (identical in view & calib modes). */
    val drawBounds: RegionRect,
    /** Guaranteed visible point inside [polygon] and strictly outside [QuadTwoPieceLayout.centerCar]. */
    val visibleAnchor: Point2F,
)

@Immutable
internal data class QuadTwoPieceLayout(
    val width: Float,
    val height: Float,
    val frontSplitY: Float,
    val centerX: Float,
    val centerY: Float,
    val featherHalfPx: Float,
    val centerCar: RegionRect,
    val front: QuadTwoPieceRegion,
    val rear: QuadTwoPieceRegion,
    val left: QuadTwoPieceRegion,
    val right: QuadTwoPieceRegion,
) {
    fun region(angle: CameraViewAngle): QuadTwoPieceRegion = when (angle) {
        CameraViewAngle.FRONT -> front
        CameraViewAngle.REAR -> rear
        CameraViewAngle.LEFT -> left
        CameraViewAngle.RIGHT -> right
        CameraViewAngle.ALL_4 -> front
    }

    val regionsInPaintOrder: List<QuadTwoPieceRegion>
        get() = listOf(left, right, rear, front)
}

/**
 * Computes the centered VF3 top-down footprint (`W/H = 0.53`) sized proportionally for every
 * viewport (`Home 480×286`, `Fullscreen 1576×640`, `Mini-Quad 594×640`, `Settings 342×204`).
 */
internal fun computeCenterCarRect(width: Float, height: Float): RegionRect {
    val safeW = width.coerceAtLeast(1f)
    val safeH = height.coerceAtLeast(1f)
    val maxHByWidth = (safeW * 0.19f) / VF3_ASPECT_W_OVER_H
    val carH = minOf(safeH * 0.36f, maxHByWidth).coerceAtLeast(minOf(safeH, safeW) * 0.18f)
    val carW = carH * VF3_ASPECT_W_OVER_H
    val cx = safeW * 0.5f
    val cy = safeH * 0.5f
    return RegionRect(
        left = cx - carW * 0.5f,
        top = cy - carH * 0.5f,
        right = cx + carW * 0.5f,
        bottom = cy + carH * 0.5f,
    )
}

/**
 * Computes the half-width (in px) of the smoothstep feather transition band, proportional to
 * viewport dimensions:
 * - Fullscreen `1576×640`: `~21.8 px` half (`~43.5 px` total transition band)
 * - Mini-Quad `594×640`: `~14.3 px` half (`~28.5 px` total)
 * - Home `480×286`: `~9.7 px` half (`~19.4 px` total)
 * - Settings `342×204`: `8.0 px` half (`16.0 px` total)
 */
internal fun computeFeatherHalfWidthPx(width: Float, height: Float): Float {
    val safeW = width.coerceAtLeast(1f)
    val safeH = height.coerceAtLeast(1f)
    val raw = minOf(minOf(safeW, safeH) * 0.034f, safeW * 0.024f)
    val maxSafe = minOf(safeW * 0.08f, safeH * 0.08f).coerceAtLeast(1f)
    return raw.coerceIn(minOf(8f, maxSafe), minOf(22f, maxSafe))
}

/** Hermite smoothstep mapping [x] from `[edge0..edge1]` into `[0..1]`. */
internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x < edge0) 0f else 1f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Alpha weight `[0..1]` for the top `FRONT` strip at vertical coordinate [y]:
 * `1.0` above `frontSplitY - halfFeather`, smoothly fading to `0.0` below `frontSplitY + halfFeather`.
 */
internal fun frontFeatherAlpha(y: Float, frontSplitY: Float, halfFeather: Float): Float {
    if (halfFeather <= 0f) return if (y <= frontSplitY) 1f else 0f
    return 1f - smoothstep(frontSplitY - halfFeather, frontSplitY + halfFeather, y)
}

/**
 * Alpha weight `[0..1]` for the bottom `REAR` triangle at `(x, y)`:
 * `1.0` deep inside the bottom wedge, `0.5` along both bottom diagonals `(cx, cy) → (0, H)` and
 * `(cx, cy) → (W, H)`, smoothly fading to `0.0` at perpendicular distance `-halfFeather` into
 * `LEFT` / `RIGHT`.
 */
internal fun rearFeatherAlpha(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    halfFeather: Float,
): Float {
    val safeW = width.coerceAtLeast(1f)
    val safeH = height.coerceAtLeast(1f)
    val cx = safeW * 0.5f
    val cy = safeH * 0.5f
    val dy = safeH - cy
    val len = hypot(cx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1e-4f)
    val nx = dy / len
    val ny = cx / len
    // Signed perpendicular distances into the REAR wedge (positive inside REAR).
    val dLeft = (x - cx) * nx + (y - cy) * ny
    val dRight = -(x - cx) * nx + (y - cy) * ny
    val signedDist = minOf(dLeft, dRight)
    if (halfFeather <= 0f) return if (signedDist >= 0f) 1f else 0f
    return smoothstep(-halfFeather, halfFeather, signedDist)
}

/**
 * Computes the full 2-piece surround layout for a `(width × height)` viewport.
 * Every region's [QuadTwoPieceRegion.drawBounds] covers its full feather overlap so toggling
 * calibration mode (`feather = 0`) never shifts camera pixels by even 1 px.
 */
internal fun quadTwoPieceLayout(
    width: Float,
    height: Float,
    underBleedPx: Float = 1.0f,
): QuadTwoPieceLayout {
    val w = width.coerceAtLeast(1f)
    val h = height.coerceAtLeast(1f)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val splitY = h * QUAD_TWO_PIECE_FRONT_SPLIT_FRAC
    val feather = computeFeatherHalfWidthPx(w, h)
    val car = computeCenterCarRect(w, h)
    val bleed = underBleedPx.coerceIn(0f, minOf(w, h) * 0.05f)

    // Vertical offset needed to shift the bottom diagonals upward by perpendicular distance `d`.
    val dyRear = (h - cy).coerceAtLeast(1f)
    val diagLen = hypot(cx.toDouble(), dyRear.toDouble()).toFloat().coerceAtLeast(1f)
    val rearFeatherPadY = (feather * diagLen / cx) + 2f
    val sharpBleedX = (bleed * diagLen / dyRear).coerceAtMost(cx * 0.25f)

    // 1. FRONT: full-width top strip [0..W] × [0..splitY], feathered down to splitY + feather.
    val frontPoly = listOf(
        Point2F(0f, 0f),
        Point2F(w, 0f),
        Point2F(w, splitY),
        Point2F(0f, splitY),
    )
    val frontDrawBot = (splitY + feather + 1f).coerceAtMost(h)
    val frontVisTopH = minOf(splitY, car.top).coerceAtLeast(1f)
    val frontRegion = QuadTwoPieceRegion(
        angle = CameraViewAngle.FRONT,
        polygon = frontPoly,
        sharpClipPolygon = frontPoly,
        bounds = RegionRect(0f, 0f, w, splitY),
        drawBounds = RegionRect(0f, 0f, w, frontDrawBot),
        visibleAnchor = Point2F(cx, frontVisTopH * 0.5f),
    )

    // 2. REAR: bottom triangle (cx, cy) → (W, H) → (0, H), feathered upward past both diagonals.
    val rearPoly = listOf(
        Point2F(cx, cy),
        Point2F(w, h),
        Point2F(0f, h),
    )
    val rearDrawTop = (cy - rearFeatherPadY).coerceIn(0f, cy)
    val rearVisY = ((car.bottom.coerceAtLeast(cy) + h) * 0.5f).coerceIn(cy + 0.5f, h)
    val rearRegion = QuadTwoPieceRegion(
        angle = CameraViewAngle.REAR,
        polygon = rearPoly,
        sharpClipPolygon = rearPoly,
        bounds = RegionRect(0f, cy, w, h),
        drawBounds = RegionRect(0f, rearDrawTop, w, h),
        visibleAnchor = Point2F(cx, rearVisY),
    )

    // 3. LEFT: left wing (0, splitY) → (cx, splitY) → (cx, cy) → (0, H).
    // Opaque base drawBounds extend up to splitY - feather - 2 and across [0..cx + 1] × [top..H]
    // so FRONT and REAR feather transitions always blend over 100% opaque pixels (0 black cracks).
    val sideDrawTop = (splitY - feather - 2f).coerceAtLeast(0f)
    val leftPoly = listOf(
        Point2F(0f, splitY),
        Point2F(cx, splitY),
        Point2F(cx, cy),
        Point2F(0f, h),
    )
    val leftSharpTop = (splitY - bleed).coerceAtLeast(0f)
    val leftSharpClip = listOf(
        Point2F(0f, leftSharpTop),
        Point2F((cx + bleed).coerceAtMost(w), leftSharpTop),
        Point2F((cx + sharpBleedX).coerceAtMost(w), cy),
        Point2F(sharpBleedX.coerceAtMost(w), h),
        Point2F(0f, h),
    )
    val leftAnchorX = (car.left * 0.5f).coerceIn(0.5f, cx - 0.5f)
    val leftDiagYAtAnchor = h - (leftAnchorX / cx) * dyRear
    val leftAnchorY = ((splitY + leftDiagYAtAnchor) * 0.5f).coerceIn(splitY + 0.5f, leftDiagYAtAnchor - 0.5f)
    val leftRegion = QuadTwoPieceRegion(
        angle = CameraViewAngle.LEFT,
        polygon = leftPoly,
        sharpClipPolygon = leftSharpClip,
        bounds = RegionRect(0f, splitY, cx, h),
        drawBounds = RegionRect(0f, sideDrawTop, (cx + 1f).coerceAtMost(w), h),
        visibleAnchor = Point2F(leftAnchorX, leftAnchorY),
    )

    // 4. RIGHT: right wing (cx, splitY) → (W, splitY) → (W, H) → (cx, cy).
    val rightPoly = listOf(
        Point2F(cx, splitY),
        Point2F(w, splitY),
        Point2F(w, h),
        Point2F(cx, cy),
    )
    val rightSharpClip = listOf(
        Point2F((cx - bleed).coerceAtLeast(0f), leftSharpTop),
        Point2F(w, leftSharpTop),
        Point2F(w, h),
        Point2F((w - sharpBleedX).coerceAtLeast(0f), h),
        Point2F((cx - sharpBleedX).coerceAtLeast(0f), cy),
    )
    val rightAnchorX = ((car.right + w) * 0.5f).coerceIn(cx + 0.5f, w - 0.5f)
    val rightDiagYAtAnchor = h - ((w - rightAnchorX) / cx) * dyRear
    val rightAnchorY = ((splitY + rightDiagYAtAnchor) * 0.5f).coerceIn(splitY + 0.5f, rightDiagYAtAnchor - 0.5f)
    val rightRegion = QuadTwoPieceRegion(
        angle = CameraViewAngle.RIGHT,
        polygon = rightPoly,
        sharpClipPolygon = rightSharpClip,
        bounds = RegionRect(cx, splitY, w, h),
        drawBounds = RegionRect((cx - 1f).coerceAtLeast(0f), sideDrawTop, w, h),
        visibleAnchor = Point2F(rightAnchorX, rightAnchorY),
    )

    return QuadTwoPieceLayout(
        width = w,
        height = h,
        frontSplitY = splitY,
        centerX = cx,
        centerY = cy,
        featherHalfPx = feather,
        centerCar = car,
        front = frontRegion,
        rear = rearRegion,
        left = leftRegion,
        right = rightRegion,
    )
}

/**
 * Deterministic, division-free hit test partitioning 100% of `[0..width] × [0..height]` into the
 * 4 regions (`FRONT`, `LEFT`, `RIGHT`, `REAR`) of [QuadTwoPieceLayout], with zero dead pixels.
 * Returns `null` strictly outside `[0..width] × [0..height]` or for degenerate dimensions.
 */
internal fun hitTestQuadRegion(
    px: Float,
    py: Float,
    width: Float,
    height: Float,
): CameraViewAngle? {
    if (width <= 0f || height <= 0f || px < 0f || px > width || py < 0f || py > height) {
        return null
    }
    val splitY = height * QUAD_TWO_PIECE_FRONT_SPLIT_FRAC
    if (py <= splitY) return CameraViewAngle.FRONT

    val cx = width * 0.5f
    val cy = height * 0.5f
    val dyRear = height - cy
    return if (px <= cx) {
        // Below/on bottom-left diagonal (cx, cy) -> (0, H) belongs to REAR; above belongs to LEFT.
        if ((py - cy) * cx >= (cx - px) * dyRear) CameraViewAngle.REAR else CameraViewAngle.LEFT
    } else {
        // Below/on bottom-right diagonal (cx, cy) -> (W, H) belongs to REAR; above belongs to RIGHT.
        if ((py - cy) * (width - cx) >= (px - cx) * dyRear) CameraViewAngle.REAR else CameraViewAngle.RIGHT
    }
}

/** Returns `true` iff `(px, py)` lies inside [rect] (inclusive). */
internal fun RegionRect.containsPoint(px: Float, py: Float): Boolean =
    px >= left && px <= right && py >= top && py <= bottom
