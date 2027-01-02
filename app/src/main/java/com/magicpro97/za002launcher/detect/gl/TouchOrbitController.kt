package com.magicpro97.za002launcher.detect.gl

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure-Kotlin 3D touch-orbit camera controller for the ZA002 360° surround view.
 *
 * Supports:
 * - Smooth yaw/pitch drag around the VinFast VF3 center.
 * - Momentum/inertia after finger release with exponential velocity damping.
 * - One-tap smooth snap back to 2D-like top-down view (pitch = 88°, yaw = 0°).
 * - Pure-Kotlin 4×4 column-major View & Perspective Projection matrices (no Android Matrix
 *   dependency, 100% deterministic and JVM unit-testable).
 */
internal class TouchOrbitController(
    initialYawDeg: Float = DEFAULT_3D_YAW_DEG,
    initialPitchDeg: Float = DEFAULT_3D_PITCH_DEG,
    initialDistance: Float = DEFAULT_DISTANCE_M,
) {
    var yawDeg: Float = normalizeYaw(initialYawDeg)
        private set
    var pitchDeg: Float = initialPitchDeg.coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
        private set
    var distance: Float = initialDistance.coerceIn(MIN_DISTANCE_M, MAX_DISTANCE_M)
        private set

    private var velYawDegPerSec: Float = 0f
    private var velPitchDegPerSec: Float = 0f

    private var targetYawDeg: Float? = null
    private var targetPitchDeg: Float? = null
    private var targetDistance: Float? = null

    val isTopDown: Boolean
        get() = pitchDeg >= TOP_DOWN_PITCH_DEG - 2.0f

    /** Apply pointer drag delta in screen pixels. Cancels any active snap animation. */
    fun onDrag(dxPx: Float, dyPx: Float, dtSec: Float = 1f / 60f) {
        clearSnapTarget()
        val dYaw = -dxPx * DRAG_SENSITIVITY_DEG_PER_PX
        val dPitch = dyPx * DRAG_SENSITIVITY_DEG_PER_PX
        yawDeg = normalizeYaw(yawDeg + dYaw)
        pitchDeg = (pitchDeg + dPitch).coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
        if (dtSec > 1e-4f) {
            val clampedDt = dtSec.coerceIn(1f / 240f, 0.1f)
            velYawDegPerSec = (dYaw / clampedDt).coerceIn(-MAX_FLING_VEL_DEG_S, MAX_FLING_VEL_DEG_S)
            velPitchDegPerSec = (dPitch / clampedDt).coerceIn(-MAX_FLING_VEL_DEG_S, MAX_FLING_VEL_DEG_S)
        }
    }

    /** Apply pinch zoom scale factor (>1 zooms in, <1 zooms out). */
    fun onZoom(scaleFactor: Float) {
        if (scaleFactor <= 0f) return
        clearSnapTarget()
        distance = (distance / scaleFactor).coerceIn(MIN_DISTANCE_M, MAX_DISTANCE_M)
    }

    /** Smoothly animate to 2D-like top-down bird's-eye view. */
    fun snapToTopDown() {
        velYawDegPerSec = 0f
        velPitchDegPerSec = 0f
        targetYawDeg = 0f
        targetPitchDeg = TOP_DOWN_PITCH_DEG
        targetDistance = TOP_DOWN_DISTANCE_M
    }

    /** Smoothly animate to default 3D isometric orbit view. */
    fun snapTo3dIso() {
        velYawDegPerSec = 0f
        velPitchDegPerSec = 0f
        targetYawDeg = DEFAULT_3D_YAW_DEG
        targetPitchDeg = DEFAULT_3D_PITCH_DEG
        targetDistance = DEFAULT_DISTANCE_M
    }

    /** Toggle between 3D orbit and 2D top-down view. */
    fun toggleTopDown() {
        if (isTopDown) snapTo3dIso() else snapToTopDown()
    }

    /** Advance inertia or snap interpolation by [dtSec]. Returns true if camera moved. */
    fun step(dtSec: Float): Boolean {
        if (dtSec <= 0f) return false
        val dt = dtSec.coerceAtMost(0.1f)
        val tYaw = targetYawDeg
        val tPitch = targetPitchDeg
        val tDist = targetDistance

        if (tYaw != null && tPitch != null && tDist != null) {
            val alpha = 1f - exp(-SNAP_SPEED * dt)
            val dYaw = shortestAngleDelta(yawDeg, tYaw)
            val dPitch = tPitch - pitchDeg
            val dDist = tDist - distance
            yawDeg = normalizeYaw(yawDeg + dYaw * alpha)
            pitchDeg = (pitchDeg + dPitch * alpha).coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
            distance = (distance + dDist * alpha).coerceIn(MIN_DISTANCE_M, MAX_DISTANCE_M)
            if (abs(dYaw) < 0.05f && abs(dPitch) < 0.05f && abs(dDist) < 0.005f) {
                yawDeg = normalizeYaw(tYaw)
                pitchDeg = tPitch
                distance = tDist
                clearSnapTarget()
            }
            return true
        }

        if (abs(velYawDegPerSec) < 0.1f && abs(velPitchDegPerSec) < 0.1f) {
            velYawDegPerSec = 0f
            velPitchDegPerSec = 0f
            return false
        }

        yawDeg = normalizeYaw(yawDeg + velYawDegPerSec * dt)
        val nextPitch = pitchDeg + velPitchDegPerSec * dt
        if (nextPitch < MIN_PITCH_DEG || nextPitch > MAX_PITCH_DEG) {
            pitchDeg = nextPitch.coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
            velPitchDegPerSec = 0f
        } else {
            pitchDeg = nextPitch
        }

        val decay = exp(-INERTIA_DAMPING * dt)
        velYawDegPerSec *= decay
        velPitchDegPerSec *= decay
        return true
    }

    /** Compute camera eye position in glTF Y-up world coordinates. */
    fun eyePosition(): FloatArray {
        val yawRad = yawDeg * DEG_TO_RAD
        val pitchRad = pitchDeg * DEG_TO_RAD
        val cosP = cos(pitchRad)
        val sinP = sin(pitchRad)
        val x = distance * cosP * sin(yawRad)
        val y = TARGET_Y + distance * sinP
        val z = distance * cosP * cos(yawRad)
        return floatArrayOf(x, y, z)
    }

    /** Compute 4×4 column-major MVP matrix (Projection * View) for OpenGL ES. */
    fun computeMvpMatrix(aspect: Float, fovYDeg: Float = 45f, near: Float = 0.2f, far: Float = 40f): FloatArray {
        val proj = perspective(fovYDeg, aspect.coerceAtLeast(0.1f), near, far)
        val eye = eyePosition()
        val view = lookAt(eye[0], eye[1], eye[2], 0f, TARGET_Y, 0f, 0f, 1f, 0f)
        return multiply4x4(proj, view)
    }

    private fun clearSnapTarget() {
        targetYawDeg = null
        targetPitchDeg = null
        targetDistance = null
    }

    companion object {
        const val DEFAULT_3D_YAW_DEG = 32f
        const val DEFAULT_3D_PITCH_DEG = 34f
        const val DEFAULT_DISTANCE_M = 6.4f
        const val TOP_DOWN_PITCH_DEG = 88f
        const val TOP_DOWN_DISTANCE_M = 7.4f

        const val MIN_PITCH_DEG = 14f
        const val MAX_PITCH_DEG = 88f
        const val MIN_DISTANCE_M = 4.2f
        const val MAX_DISTANCE_M = 10.5f

        private const val TARGET_Y = 0.45f
        private const val DRAG_SENSITIVITY_DEG_PER_PX = 0.28f
        private const val MAX_FLING_VEL_DEG_S = 320f
        private const val INERTIA_DAMPING = 5.5f
        private const val SNAP_SPEED = 10.0f
        private const val DEG_TO_RAD = (PI / 180.0).toFloat()

        fun normalizeYaw(deg: Float): Float {
            var v = deg % 360f
            if (v < 0f) v += 360f
            return v
        }

        fun shortestAngleDelta(fromDeg: Float, toDeg: Float): Float {
            var d = (toDeg - fromDeg) % 360f
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            return d
        }

        fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
            val f = 1f / tan(fovYDeg * DEG_TO_RAD * 0.5f)
            val rangeInv = 1f / (near - far)
            return floatArrayOf(
                f / aspect, 0f, 0f, 0f,
                0f, f, 0f, 0f,
                0f, 0f, (far + near) * rangeInv, -1f,
                0f, 0f, 2f * far * near * rangeInv, 0f,
            )
        }

        fun lookAt(
            eyeX: Float, eyeY: Float, eyeZ: Float,
            centerX: Float, centerY: Float, centerZ: Float,
            upX: Float, upY: Float, upZ: Float,
        ): FloatArray {
            var fx = centerX - eyeX
            var fy = centerY - eyeY
            var fz = centerZ - eyeZ
            val fLen = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
            fx /= fLen; fy /= fLen; fz /= fLen

            var sx = fy * upZ - fz * upY
            var sy = fz * upX - fx * upZ
            var sz = fx * upY - fy * upX
            val sLen = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f)
            sx /= sLen; sy /= sLen; sz /= sLen

            val ux = sy * fz - sz * fy
            val uy = sz * fx - sx * fz
            val uz = sx * fy - sy * fx

            return floatArrayOf(
                sx, ux, -fx, 0f,
                sy, uy, -fy, 0f,
                sz, uz, -fz, 0f,
                -(sx * eyeX + sy * eyeY + sz * eyeZ),
                -(ux * eyeX + uy * eyeY + uz * eyeZ),
                (fx * eyeX + fy * eyeY + fz * eyeZ),
                1f,
            )
        }

        fun multiply4x4(a: FloatArray, b: FloatArray): FloatArray {
            val out = FloatArray(16)
            for (col in 0 until 4) {
                for (row in 0 until 4) {
                    var sum = 0f
                    for (k in 0 until 4) {
                        sum += a[k * 4 + row] * b[col * 4 + k]
                    }
                    out[col * 4 + row] = sum
                }
            }
            return out
        }
    }
}
