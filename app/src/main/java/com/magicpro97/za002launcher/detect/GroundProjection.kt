package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.camera.CameraMap
import kotlin.math.*

/** Raw quadrant intrinsics in pixel centers. Ground pose in metres and radians. */
internal data class GroundEye(
    val x: Double, val y: Double, val height: Double,
    val yaw: Double, val pitch: Double, val roll: Double,
    val fx: Double, val fy: Double, val cx: Double, val cy: Double,
    val maxTheta: Double, val k: List<Double>,
)

internal data class GroundProfile(
    val map: CameraMap, val width: Int, val height: Int,
    val halfWidth: Double, val halfLength: Double,
    val eyes: List<GroundEye>, // CameraMap.angles order, independently verified by caller
)

/** RGBA8, big-endian x and y. 0xffff denotes an unobserved pixel. */
internal class GroundLookup(val width: Int, val height: Int, private val rawWidth: Int) {
    val rgba = ByteArray(width * height * 4) { -1 }

    fun index(x: Int, y: Int): Int {
        val i = (y * width + x) * 4
        fun read(j: Int) = (rgba[j].toInt() and 255) * 256 + (rgba[j+1].toInt() and 255)
        val u = read(i)
        return if (u == 65535) -1 else read(i+2) * rawWidth + u
    }
}

private class Projection(val eye: GroundEye, val quadrant: Int) {
    private val sy = sin(eye.yaw)
    private val cyaw = cos(eye.yaw)
    private val sp = sin(eye.pitch)
    private val cp = cos(eye.pitch)
    private val sr = sin(eye.roll)
    private val cr = cos(eye.roll)
    private val coeff = eye.k.toDoubleArray()

    fun write(x: Double, y: Double, w: Int, h: Int, dest: ByteArray, i: Int) = with(eye) {
        val dx = x - eye.x
        val dy = y - eye.y
        val forward = dx * sy + dy * cyaw
        val right = dx * cyaw - dy * sy
        val down = height * cp - forward * sp
        val depth = forward * cp + height * sp
        if (depth <= 0) return@with
        val radius = hypot(right, down)
        val theta = atan2(radius, depth)
        if (theta > maxTheta) return@with
        val t = theta * theta
        val radial = 1 + t * (coeff[0] + t * (coeff[1] + t * (coeff[2] + t * coeff[3])))
        val scale = if (radius == 0.0) 0.0 else theta * radial / radius
        val u = cx + fx * (right * cr + down * sr) * scale
        val v = cy + fy * (down * cr - right * sr) * scale
        if (u !in 0.0..(w - 1.0) || v !in 0.0..(h - 1.0)) return@with
        val a = u.roundToInt() + quadrant % 2 * w
        val b = v.roundToInt() + quadrant / 2 * h
        dest[i] = (a shr 8).toByte()
        dest[i+1] = a.toByte()
        dest[i+2] = (b shr 8).toByte()
        dest[i+3] = b.toByte()
    }
}

private fun GroundEye.valid(w: Int, h: Int): Boolean {
    if (!listOf(x,y,height,yaw,pitch,roll,fx,fy,cx,cy,maxTheta).all { it.isFinite() } ||
        height <= 0 || fx <= 0 || fy <= 0 || maxTheta <= 0 || maxTheta > PI / 2 ||
        cx !in 0.0..(w-1.0) || cy !in 0.0..(h-1.0) || k.size != 4) return false
    // Conservative lower bound of the radial derivative over the calibrated cone.
    val lower = k.mapIndexed { i, a ->
        min(0.0, a) * (3 + 2*i) * maxTheta.pow(2*i+2)
    }.sum()
    return k.all { it.isFinite() } && lower > -1
}

/** Worker-side preparation only. Nearest source samples, no averaging across depth discontinuities. */
internal fun groundLookup(
    profile: GroundProfile?, map: CameraMap, rawWidth: Int, rawHeight: Int,
    width: Int, height: Int, ppm: Double, allowed: () -> Boolean,
): GroundLookup? {
    if (profile == null || profile.map != map || profile.width != rawWidth || profile.height != rawHeight ||
        rawWidth !in 4..4096 || rawHeight !in 4..4096 || rawWidth % 2 != 0 || rawHeight % 2 != 0 ||
        width !in 1..532 || height !in 1..720 || !ppm.isFinite() || ppm <= 0 ||
        !(profile.halfWidth > 0 && profile.halfWidth * ppm < width / 2.0) ||
        !(profile.halfLength > 0 && profile.halfLength * ppm < height / 2.0) ||
        profile.eyes.size != 4 || !allowed()) return null
    val w = rawWidth / 2
    val h = rawHeight / 2
    val cameras = profile.eyes.mapIndexed { i, eye ->
        if (!eye.valid(w,h)) return null
        Projection(eye, map.quadrantOf(CameraMap.angles[i]))
    }
    val out = GroundLookup(width,height,rawWidth)
    for (row in 0 until height) {
        if (!allowed()) return null
        val y = (height * .5 - row - .5) / ppm
        val dy = abs(y) - profile.halfLength
        for (col in 0 until width) {
            val x = (col + .5 - width * .5) / ppm
            val dx = abs(x) - profile.halfWidth
            if (dx <= 0 && dy <= 0) continue
            val slot = if (dx > dy) (if (x < 0) 2 else 3) else (if (y > 0) 0 else 1)
            cameras[slot].write(x,y,w,h,out.rgba,(row * width + col) * 4)
        }
    }
    return out.takeIf { allowed() }
}

/** Companion to CameraGlShaders headers. Both lookup and raw 2D textures use NEAREST. */
internal val groundFragment = """
    varying highp vec2 vPx;
    uniform highp sampler2D uGround;
    uniform highp vec2 uViewSize;
    uniform highp vec2 uRawSize;
    uniform highp mat3 uRawToTex;
    void main() {
        highp vec4 bytes = floor(texture2D(uGround, vPx / uViewSize) * 255.0 + 0.5);
        highp vec2 raw = bytes.rb * 256.0 + bytes.ga;
        if (any(greaterThanEqual(raw, uRawSize))) {
            gl_FragColor = vec4(0.04, 0.07, 0.11, 1.0);
            return;
        }
        highp vec2 uv = (raw + 0.5) / uRawSize;
        gl_FragColor = sampleCamera((uRawToTex * vec3(uv, 1.0)).xy);
    }
""".trimIndent()
