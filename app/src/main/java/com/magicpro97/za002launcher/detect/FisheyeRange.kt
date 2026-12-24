package com.magicpro97.za002launcher.detect

import java.io.File
import java.io.IOException
import com.magicpro97.za002launcher.domain.camera.CameraSlot

internal data class FisheyeSample(val y: Float, val legacyM: Float, val reading: FisheyeReading)

/** ponytail: empirical centreline ground-plane LUT; no lens model or extrapolation. */
internal class FisheyeRange private constructor(
    val slot: CameraSlot,
    private val y2: Float,
    private val y5: Float,
    private val y10: Float,
) {
    fun estimate(centreX: Float, groundY: Float): Float? {
        if (centreX !in 0.45f..0.55f || groundY !in y10..y2) return null
        return if (groundY >= y5) 2f + 3f * (y2 - groundY) / (y2 - y5)
        else 5f + 5f * (y5 - groundY) / (y5 - y10)
    }

    companion object {
        const val FILE_NAME = "adas-fisheye-front.csv"

        @Throws(IOException::class)
        fun load(file: File): FisheyeRange? {
            // Read at most 257 bytes even if another process changes the file while it is opened.
            val line = file.inputStream().buffered().use { input ->
                buildString {
                    repeat(257) {
                        val c = input.read()
                        if (c < 0) return@buildString
                        append(c.toChar())
                    }
                }
            }
            if (line.length > 256) return null
            return parse(line)
        }

        private fun parse(text: String): FisheyeRange? {
            val line = text.trim()
            if ('\n' in line || '\r' in line) return null
            val fields = line.split(',')
            if (fields.size != 7 || fields[0] != "v1") return null
            val quadrant = fields[1].toIntOrNull()?.takeIf { it in 0..3 } ?: return null
            val rotation = fields[2].toIntOrNull()?.takeIf { it in 0..270 && it % 90 == 0 } ?: return null
            val flip = fields[3].toIntOrNull()?.takeIf { it in 0..3 } ?: return null
            val y2 = fields[4].toFloatOrNull() ?: return null
            val y5 = fields[5].toFloatOrNull() ?: return null
            val y10 = fields[6].toFloatOrNull() ?: return null
            if (!(0f < y10 && y10 < y5 && y5 < y2 && y2 < 1f)) return null
            return FisheyeRange(CameraSlot(quadrant, rotation, flip and 1 != 0, flip and 2 != 0), y2, y5, y10)
        }
    }
}