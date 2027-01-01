package com.magicpro97.za002launcher.detect.gl

import com.magicpro97.za002launcher.detect.GroundProfile
import com.magicpro97.za002launcher.detect.groundLookup
import com.magicpro97.za002launcher.domain.camera.CameraMap
import java.nio.ByteBuffer

/** Opaque verified installation and raw stream identities. Never derive from tile settings. */
internal class GroundSession(val key: GroundKey, val verifiedAllLayouts: Boolean = false)
internal data class GroundKey(
    val vehicle: String, val camera: String, val crop: String, val map: CameraMap,
    val width: Int, val height: Int,
)

internal class GroundBinding private constructor(
    private val session: GroundSession,
    private val current: () -> Boolean,
    private val pixels: ByteArray,
) {
    val map get() = session.key.map
    fun uploadBuffer(): ByteBuffer = ByteBuffer.wrap(pixels)

    fun matches(active: GroundSession?, width: Int, height: Int) =
        session === active && session.key.width == width && session.key.height == height &&
            try { current() } catch (_: RuntimeException) { false }

    companion object {
        /** Off GL/main only. Both identities must come from independent trusted evidence.
         * current is a nonblocking snapshot check, including freshness, reverse and pressure.
         */
        fun prepare(
            session: GroundSession, calibrated: GroundKey, profile: GroundProfile,
            pixelsPerMetre: Double, current: () -> Boolean,
        ): GroundBinding? {
            if (session.key != calibrated || calibrated.vehicle.isBlank() ||
                calibrated.camera.isBlank() || calibrated.crop.isBlank()) return null
            val lookup = groundLookup(profile, calibrated.map, calibrated.width, calibrated.height,
                266, 360, pixelsPerMetre) {
                try { current() } catch (_: RuntimeException) { false }
            } ?: return null
            // Reject dead views or a body mask covering the four cardinal reference rays.
            for ((slot, point) in listOf(133 to 18, 133 to 341, 13 to 180, 252 to 180).withIndex()) {
                val raw = lookup.index(point.first, point.second)
                if (raw < 0) return null
                val quadrant = raw % calibrated.width / (calibrated.width / 2) +
                    2 * (raw / calibrated.width / (calibrated.height / 2))
                if (quadrant != calibrated.map.quadrantOf(CameraMap.angles[slot])) return null
            }
            return GroundBinding(session, current, lookup.rgba)
        }
    }
}

/** computeRawToOesMatrix substitutes identity for singular inputs. Don't accept those. */
internal fun fullGroundFrame(st: FloatArray): Boolean {
    if (st.size != 16 || !st.all { it.isFinite() }) return false
    val aligned = kotlin.math.abs(st[0]) == 1f && kotlin.math.abs(st[5]) == 1f &&
        st[1] == 0f && st[4] == 0f
    val rotated = kotlin.math.abs(st[1]) == 1f && kotlin.math.abs(st[4]) == 1f &&
        st[0] == 0f && st[5] == 0f
    return (aligned || rotated) && st[3] == 0f && st[7] == 0f && st[15] == 1f &&
        st[12] == (if (st[0]+st[4] < 0f) 1f else 0f) &&
        st[13] == (if (st[1]+st[5] < 0f) 1f else 0f)
}
