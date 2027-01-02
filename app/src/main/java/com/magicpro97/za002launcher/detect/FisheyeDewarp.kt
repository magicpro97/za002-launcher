package com.magicpro97.za002launcher.detect

import kotlin.math.atan
import kotlin.math.hypot

/**
 * Single Source of Truth for the OEM ZA002/VF3 720p fisheye camera intrinsics and radial
 * distortion polynomial (OpenCV equidistant model, verified against ivicar's `0.brp`).
 *
 * Shared by:
 * - [Vf3Fisheye] (ADAS near-field distance & BEV lane projection)
 * - [com.magicpro97.za002launcher.detect.gl.CameraGlShaders] / [com.magicpro97.za002launcher.detect.gl.CameraGlEngine]
 *   (unified GPU dewarping across all 4 cameras and all view modes)
 */
internal object Vf3FisheyeLens {
    const val REF_WIDTH = 1280.0
    const val REF_HEIGHT = 720.0

    const val FX = 363.5836
    const val FY = 360.069
    const val CX = 648.0
    const val CY = 375.0

    const val K1 = -0.06014845
    const val K2 = 0.01594891

    /**
     * Virtual rectilinear focal length (in 1280×720 reference pixels) for dewarped output.
     * Chosen so 100% of the `[0..1] × [0..1]` rectified quadrant maps strictly inside the valid
     * fisheye sensor area (zero black corners/vignette) while preserving wide ~136° H × ~108° V FOV.
     */
    const val RECT_FOCAL_PX = 260.0

    /** Normalized fisheye intrinsics `(fx, fy, cx, cy)` for `[0..1] × [0..1]` sensor coordinates. */
    val fxNorm: Float = (FX / REF_WIDTH).toFloat()
    val fyNorm: Float = (FY / REF_HEIGHT).toFloat()
    val cxNorm: Float = ((CX + 0.5) / REF_WIDTH).toFloat()
    val cyNorm: Float = ((CY + 0.5) / REF_HEIGHT).toFloat()

    /** Inverse normalized rectilinear focal lengths `(1/fx_out, 1/fy_out)`. */
    val invFxOut: Float = (REF_WIDTH / RECT_FOCAL_PX).toFloat()
    val invFyOut: Float = (REF_HEIGHT / RECT_FOCAL_PX).toFloat()

    /** Uniform vec4 `(fxNorm, fyNorm, cxNorm, cyNorm)` for GL fragment shader. */
    val intrinsicUniform: FloatArray = floatArrayOf(fxNorm, fyNorm, cxNorm, cyNorm)

    /** Uniform vec4 `(invFxOut, invFyOut, k1, k2)` for GL fragment shader. */
    val rectUniform: FloatArray = floatArrayOf(invFxOut, invFyOut, K1.toFloat(), K2.toFloat())

    /** OpenCV equidistant radial distortion polynomial `theta_d(theta)`. */
    fun distort(theta: Double): Double {
        val t2 = theta * theta
        return theta * (1.0 + t2 * (K1 + t2 * K2))
    }

    /**
     * Pure-JVM inverse mapping matching `dewarpUv` in `CameraGlShaders.fragment` 1:1.
     * Maps a rectified quadrant coordinate `(uRect, vRect)` in `[0..1]^2` to the corresponding
     * distorted fisheye sensor coordinate `(uFisheye, vFisheye)` in `[0..1]^2`.
     */
    fun dewarpQuadUv(uRect: Float, vRect: Float): Pair<Float, Float> {
        val px = (uRect - 0.5f) * invFxOut
        val py = (vRect - 0.5f) * invFyOut
        val r = hypot(px.toDouble(), py.toDouble())
        val scale = if (r > 1e-5) {
            val theta = atan(r)
            (distort(theta) / r).toFloat()
        } else {
            1f
        }
        return (cxNorm + fxNorm * px * scale) to (cyNorm + fyNorm * py * scale)
    }
}
