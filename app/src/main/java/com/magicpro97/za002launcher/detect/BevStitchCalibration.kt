package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-JVM Bird's-Eye-View (BEV) projective homography parameters per camera tile for the
 * 2-piece 4-camera 360° surround view.
 *
 * Calibrated from real VinFast VF3 in-car parking-stall imagery so the 4 yellow stall boundary
 * segments (FRONT, LEFT, RIGHT, REAR) rectify from perspective flare into a closed rectangle
 * around the centered VF3 graphic:
 * - [FRONT]: counteracts forward-pitch perspective convergence (`topWidthScale < bottomWidthScale`)
 *   so left/right parking lines become strictly vertical and meet the side wings at `frontSplitY`.
 * - [LEFT] / [RIGHT]: removes outward tilt (`+8.5°` / `-6.5°`) and mild vertical keystone so the
 *   side parking lines run parallel to the car flanks.
 * - [REAR]: mild keystone alignment so the rear horizontal line and side stubs close cleanly
 *   across the bottom diagonals.
 *
 * The resulting 3x3 column-major matrix maps destination tile normalized coordinates `(u', v')`
 * in `[0..1]²` to source rectilinear UV `(u, v)` in `[0..1]²` via homogeneous division `(h.xy / h.z)`.
 */
internal data class BevTileHomography(
    val topWidthScale: Float = 1f,
    val bottomWidthScale: Float = 1f,
    val rotDeg: Float = 0f,
    val shiftX: Float = 0f,
    val shiftY: Float = 0f,
) {
    /**
     * Builds the 3x3 column-major projective homography `H` mapping destination normalized UV
     * `(u', v') ∈ [0..1]²` -> source rectilinear UV `(u, v) ∈ [0..1]²`.
     *
     * Maps the 4 destination corners `(0,0), (1,0), (1,1), (0,1)` to the warped source quad
     * defined by [topWidthScale], [bottomWidthScale], [rotDeg], [shiftX], [shiftY].
     */
    fun toColumnMajorMat3(): FloatArray {
        if (this == IDENTITY) return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        val halfTop = 0.5f * topWidthScale
        val halfBot = 0.5f * bottomWidthScale
        val rad = Math.toRadians(rotDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()

        fun warpCorner(u: Float, v: Float): Pair<Float, Float> {
            val dx = u - 0.5f
            val dy = v - 0.5f
            val rx = dx * c - dy * s
            val ry = dx * s + dy * c
            return (0.5f + rx + shiftX) to (0.5f + ry + shiftY)
        }

        // Source quad corners corresponding to dst (0,0), (1,0), (1,1), (0,1)
        val (x0, y0) = warpCorner(0.5f - halfTop, 0f)
        val (x1, y1) = warpCorner(0.5f + halfTop, 0f)
        val (x2, y2) = warpCorner(0.5f + halfBot, 1f)
        val (x3, y3) = warpCorner(0.5f - halfBot, 1f)

        return unitSquareToQuadColumnMajor(x0, y0, x1, y1, x2, y2, x3, y3)
    }

    /** Evaluates the projective homography at destination `(u, v)` -> source `(uSrc, vSrc)`. */
    fun map(u: Float, v: Float): Pair<Float, Float> {
        val m = toColumnMajorMat3()
        val x = m[0] * u + m[3] * v + m[6]
        val y = m[1] * u + m[4] * v + m[7]
        val w = (m[2] * u + m[5] * v + m[8]).coerceAtLeast(1e-5f)
        return (x / w) to (y / w)
    }

    companion object {
        val IDENTITY = BevTileHomography()

        /** Default VF3 parking-stall BEV homography per camera angle. */
        fun defaultFor(angle: CameraViewAngle): BevTileHomography = when (angle) {
            // Pull far top narrower in source UV (wider on screen) to straighten converging `/` & `\` stall lines.
            CameraViewAngle.FRONT -> BevTileHomography(
                topWidthScale = 0.62f,
                bottomWidthScale = 1.08f,
                rotDeg = 0f,
                shiftX = 0f,
                shiftY = -0.02f,
            )
            // Straighten outward-tilted left stall line clockwise and align to left car flank.
            CameraViewAngle.LEFT -> BevTileHomography(
                topWidthScale = 0.94f,
                bottomWidthScale = 1.04f,
                rotDeg = 8.5f,
                shiftX = 0.02f,
                shiftY = 0f,
            )
            // Straighten outward-tilted right stall line counter-clockwise and align to right car flank.
            CameraViewAngle.RIGHT -> BevTileHomography(
                topWidthScale = 0.94f,
                bottomWidthScale = 1.04f,
                rotDeg = -6.5f,
                shiftX = -0.02f,
                shiftY = 0f,
            )
            // Mild rear keystone so the rear horizontal yellow line meets the side wings cleanly.
            CameraViewAngle.REAR -> BevTileHomography(
                topWidthScale = 1.06f,
                bottomWidthScale = 0.90f,
                rotDeg = 0f,
                shiftX = 0f,
                shiftY = 0.01f,
            )
            CameraViewAngle.ALL_4 -> IDENTITY
        }
    }
}

/**
 * Exact closed-form 3x3 projective homography mapping the unit square
 * `(0,0)->(x0,y0)`, `(1,0)->(x1,y1)`, `(1,1)->(x2,y2)`, `(0,1)->(x3,y3)`
 * in OpenGL column-major order `[m00, m10, m20, m01, m11, m21, m02, m12, m22]`.
 */
internal fun unitSquareToQuadColumnMajor(
    x0: Float, y0: Float,
    x1: Float, y1: Float,
    x2: Float, y2: Float,
    x3: Float, y3: Float,
): FloatArray {
    val dx1 = x1 - x2
    val dy1 = y1 - y2
    val dx2 = x3 - x2
    val dy2 = y3 - y2
    val sx = x0 - x1 + x2 - x3
    val sy = y0 - y1 + y2 - y3
    val det = dx1 * dy2 - dx2 * dy1
    if (abs(det) < 1e-6f) {
        return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }
    val g = (sx * dy2 - sy * dx2) / det
    val h = (dx1 * sy - dy1 * sx) / det
    val a = x1 - x0 + g * x1
    val b = x3 - x0 + h * x3
    val c = x0
    val d = y1 - y0 + g * y1
    val e = y3 - y0 + h * y3
    val f = y0
    return floatArrayOf(
        a, d, g,
        b, e, h,
        c, f, 1f,
    )
}

/** Multiplies two 3x3 column-major matrices `A * B`. */
internal fun mulMat3ColumnMajor(a: FloatArray, b: FloatArray): FloatArray {
    val out = FloatArray(9)
    for (col in 0 until 3) {
        val b0 = b[col * 3]
        val b1 = b[col * 3 + 1]
        val b2 = b[col * 3 + 2]
        out[col * 3] = a[0] * b0 + a[3] * b1 + a[6] * b2
        out[col * 3 + 1] = a[1] * b0 + a[4] * b1 + a[7] * b2
        out[col * 3 + 2] = a[2] * b0 + a[5] * b1 + a[8] * b2
    }
    return out
}
