package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Tracker
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in: `-e rear 1`. Replays every `rear-*.yuv` in the app's external files directory (raw yuv420p
 * 1280x720 DVR mosaics, one frame per 400 ms) through the reverse branch of ScreenCaptureService:
 * YUV sampler, detector, tracker, near hold and report. Writes `rear-*.tsv` next to them.
 */
class RearReplayTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = checkNotNull(context.getExternalFilesDir(null))
    private val side = SurroundSide.REAR

    @Test fun replay() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("rear") == "1")
        FrameDetector(context).use { detector ->
            for (clip in root.listFiles { f -> f.name.matches(Regex("rear-.*\\.yuv")) }.orEmpty().sorted()) replay(detector, clip)
        }
    }

    private fun replay(detector: FrameDetector, clip: File) {
        // The slot the car log reports for REAR: quadrant 1, no rotation, no flips.
        val slot = CameraSlot(1, 0)
        val mapping = CameraMap.DEFAULT.withSlot(CameraViewAngle.REAR, 1, 0, false, false)
            .mappingFor(CameraFeedMode.QUAD_2X2, CameraViewAngle.REAR)
        val bytes = ByteArray(1280 * 720 * 3 / 2)
        fun plane(offset: Int) = ByteBuffer.wrap(bytes, offset, bytes.size - offset).slice()
        val rgb = IntArray(320 * 180)
        val gray = IntArray(320 * 180)
        val tracker = Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)
        val hold = RearNearHold()
        File(root, clip.nameWithoutExtension + ".tsv").printWriter().use { out ->
            out.println("ms\thits\tlevelBefore\tlevelNow\tholding\tstats")
            DataInputStream(clip.inputStream().buffered()).use { stream ->
                for (i in 0 until (clip.length() / bytes.size).toInt()) {
                    stream.readFully(bytes)
                    val now = 10_000L + i * REVERSE_INTERVAL_MS
                    yuv420ToRgbAndLuma(plane(0), plane(921600), plane(1152000), 1280, 1, 640, 1, 1280, 720,
                        320, 180, rgb, gray, mapping)
                    val frame = Bitmap.createBitmap(rgb, 320, 180, Bitmap.Config.ARGB_8888)
                    val stats = DetectionStats()
                    val hits = detector.detect(frame, includeFar = false, side = side, stats = stats,
                        rearLowLight = isDimRearFrame(gray, 320, 180), cameraSlot = slot)
                    val tracks = tracker.update(hits, now, 320f, detector.lastNearEvidence).tracks
                    val before = evaluateSideRisk(side, tracks.rearReports(true), now)
                    val after = evaluateSideRisk(side, hold.update(tracks, now, 320f).rearReports(true), now)
                    out.println(listOf(i * REVERSE_INTERVAL_MS, hits.size, before.level, after.level, hold.holding, stats.drain(tracks))
                        .joinToString("\t"))
                    frame.recycle()
                }
            }
        }
    }
}
