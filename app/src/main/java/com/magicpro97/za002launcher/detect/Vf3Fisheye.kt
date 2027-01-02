package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.FisheyeEstimate
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class FisheyeValidity { VALID, CLIPPED, OUT_OF_RANGE, DISAGREEMENT }

internal data class FisheyeReading(val estimate: FisheyeEstimate?, val validity: FisheyeValidity)
internal data class FisheyePoint(val x: Double, val y: Double)
private data class GroundRay(val right: Double, val down: Double, val forward: Double)

internal fun supportsFrontRange(slot: CameraSlot): Boolean =
    slot == CameraMap.DEFAULT.slot(CameraViewAngle.FRONT) || slot == CameraSlot(1, 270) || slot == CameraSlot(0, 0)

/**
 * OEM 720p FRONT coefficients. The inverse theta table uses the same radial polynomial checked
 * against ivicar's 0.brp, without bundling vendor data. Inputs are upright tile edge coordinates.
 */
internal class Vf3Fisheye(pitchDeg: Double = 19.0, private val heightM: Double = 0.483) {
    private val pitch = Math.toRadians(pitchDeg)
    private val pitchSin = sin(pitch)
    private val pitchCos = cos(pitch)
    private val inverse = DoubleArray(1025) { index ->
        val radius = MAX_RADIUS * index / 1024
        var low = 0.0
        var high = Math.PI / 2
        repeat(24) {
            val middle = (low + high) / 2
            if (distort(middle) < radius) low = middle else high = middle
        }
        (low + high) / 2
    }

    fun measure(
        box: Warning,
        roi: Roi,
        width: Int,
        height: Int,
        override: FisheyeRange?,
        useDefaultPose: Boolean = true,
    ): FisheyeReading {
        val x = ((box.left + box.right) / (2f * width)).toDouble()
        val top = box.top.toDouble() / height
        val bottom = box.bottom.toDouble() / height
        // Fit evidence is for central, upright front vehicles with a visible road contact.
        if (x !in 0.35..0.65 || bottom >= 0.84 || bottom <= top ||
            box.left <= roi.x + 1 || box.right >= roi.x + roi.w - 1 ||
            box.bottom >= roi.y + roi.h - 1
        ) return FisheyeReading(null, FisheyeValidity.CLIPPED)
        override?.estimate(x.toFloat(), bottom.toFloat())?.let {
            return FisheyeReading(FisheyeEstimate(it, it * 0.2f, FisheyeEstimate.Source.CSV), FisheyeValidity.VALID)
        }

        if (!useDefaultPose) return FisheyeReading(null, FisheyeValidity.OUT_OF_RANGE)
        val foot = ray(x, bottom) ?: return FisheyeReading(null, FisheyeValidity.OUT_OF_RANGE)
        val head = ray(x, top)
        val ground = ground(foot)
        val angular = if (head != null && box.top > roi.y + 1 && head.forward > 0 && foot.forward > 0) {
            val heightOverDepth = foot.down / foot.forward - head.down / head.forward
            (box.objectClass.realHeightM / heightOverDepth).takeIf { it.isFinite() && it > 0 }
        } else null
        // A plausible roof alone can read ~2.5 m with the contact point at 4 m.
        // Require independent in-study estimates before overriding box depth for FCW.
        if (angular == null || angular !in STUDY_MIN_M..STUDY_MAX_M ||
            ground == null || ground !in STUDY_MIN_M..STUDY_MAX_M
        ) return FisheyeReading(null, FisheyeValidity.OUT_OF_RANGE)

        val angularSigma = angular * 0.25
        val pixelDelta = 1.0 / height
        val groundLow = ray(x, bottom + pixelDelta)?.let(::ground) ?: ground
        val groundHigh = ray(x, bottom - pixelDelta)?.let(::ground) ?: ground
        val groundSigma = hypot((groundHigh - groundLow) / 2, ground * 0.4)
        if (kotlin.math.abs(ground - angular) > hypot(groundSigma, angularSigma)) {
            return FisheyeReading(null, FisheyeValidity.DISAGREEMENT)
        }
        val wg = 1 / (groundSigma * groundSigma)
        val wa = 1 / (angularSigma * angularSigma)
        // Shared camera pose means the two estimates have correlated error.
        val sigma = maxOf(angular * 0.20, sqrt(1 / (wg + wa)))
        return FisheyeReading(
            FisheyeEstimate(((wg * ground + wa * angular) / (wg + wa)).toFloat(), sigma.toFloat(), FisheyeEstimate.Source.HYBRID),
            FisheyeValidity.VALID,
        )
    }

    private fun ground(ray: GroundRay): Double? =
        if (ray.down <= 0.01 || ray.forward <= 0) null else heightM * ray.forward / ray.down

    private fun ray(x: Double, y: Double): GroundRay? {
        val nx = (x * Vf3FisheyeLens.REF_WIDTH - 0.5 - Vf3FisheyeLens.CX) / Vf3FisheyeLens.FX
        val ny = (y * Vf3FisheyeLens.REF_HEIGHT - 0.5 - Vf3FisheyeLens.CY) / Vf3FisheyeLens.FY
        val radius = hypot(nx, ny)
        if (radius > MAX_RADIUS) return null
        val i = radius * 1024 / MAX_RADIUS
        val j = i.toInt().coerceAtMost(1023)
        val theta = inverse[j] + (inverse[j + 1] - inverse[j]) * (i - j)
        val scale = if (radius > 1e-8) sin(theta) / radius else 0.0
        val down = ny * scale
        val forward = cos(theta)
        return GroundRay(nx * scale, down * pitchCos + forward * pitchSin, forward * pitchCos - down * pitchSin)
    }

    /** Metres to the right ([FisheyePoint.x]) and forward ([FisheyePoint.y]) of the road under a picture point; null above it. */
    fun groundPoint(x: Double, y: Double): FisheyePoint? {
        val ray = ray(x, y) ?: return null
        val forward = ground(ray) ?: return null
        return FisheyePoint(ray.right * heightM / ray.down, forward)
    }

    /** Experimental ground projection used for lane evidence in the upright front tile. */
    fun projectGround(x: Double, z: Double): FisheyePoint {
        val y = heightM * pitchCos - z * pitchSin
        val forward = heightM * pitchSin + z * pitchCos
        val radius = hypot(x, y)
        val scale = if (radius > 1e-8) distort(atan2(radius, forward)) / radius else 0.0
        return FisheyePoint(
            (Vf3FisheyeLens.CX + 0.5 + Vf3FisheyeLens.FX * x * scale) / Vf3FisheyeLens.REF_WIDTH,
            (Vf3FisheyeLens.CY + 0.5 + Vf3FisheyeLens.FY * y * scale) / Vf3FisheyeLens.REF_HEIGHT,
        )
    }

    private fun distort(theta: Double): Double = Vf3FisheyeLens.distort(theta)

    private companion object {
        const val MAX_RADIUS = 1.43
        // Supported by shape references in the rain clip. This is provisional, not a field calibration.
        const val STUDY_MIN_M = 1.6
        const val STUDY_MAX_M = 3.2
    }
}
