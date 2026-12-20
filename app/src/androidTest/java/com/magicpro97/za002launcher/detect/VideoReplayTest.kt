package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in. Push FFmpeg raw yuv420p 1280x720 25fps streams to the app's external files directory. */
class VideoReplayTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = checkNotNull(context.getExternalFilesDir(null))
    private val map = CameraMap.from(listOf(0, 1, 2, 3), if (InstrumentationRegistry.getArguments().getString("upright") == "1")
        listOf(0, 0, 0, 0) else listOf(0, 0, 270, 90))
    private val mode = CameraFeedMode.QUAD_2X2
    private val front = SurroundSide.FRONT

    @Test fun replay() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("vf3") == "1")
        FrameDetector(context).use { detector ->
            for (clip in listOf("13", "18")) {
                for (run in listOf("all", "paced", "idle")) replay(detector, clip, run)
            }
        }
    }

    private fun replay(detector: FrameDetector, clip: String, run: String) {
        val paced = run != "all"
        val speed = if (run == "idle") 0f else 30f
        val input = File(root, "$clip.yuv")
        val bytes = ByteArray(1280 * 720 * 3 / 2)
        require(input.length() > 0 && input.length() % bytes.size == 0L)
        fun plane(offset: Int) = ByteBuffer.wrap(bytes, offset, bytes.size - offset).slice()
        val y = plane(0)
        val u = plane(921600)
        val v = plane(1152000)
        val gray = IntArray(320 * 180)
        fun sample(mapping: CameraMapping, w: Int, h: Int): Bitmap {
            val rgb = IntArray(w * h)
            yuv420ToRgbAndLuma(y, u, v, 1280, 1, 640, 1, 1280, 720, w, h,
                rgb, if (w == 320) gray else null, mapping)
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setPixels(rgb, 0, w, 0, 0, w, h)
            }
        }
        val scheduler = SurroundAdasScheduler()
        val pacer = DetectPacer()
        val band = SpeedBand()
        val trackers = SurroundSide.entries.associateWith {
            if (it == front) Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
            else Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)
        }
        val risks = mutableMapOf<SurroundSide, SideRiskSummary>()
        var next = 0L
        var fronts = 0L
        val dir = File(root, "result").apply { mkdirs() }
        File(dir, "$clip-$run.tsv").printWriter().use { out ->
            out.println("frame\tside\tfar\tstats\tobjs\tlevel\tboxes")
            DataInputStream(input.inputStream().buffered()).use { stream ->
                repeat((input.length() / bytes.size).toInt()) { i ->
                    stream.readFully(bytes)
                    val now = 10000L + i * 40
                    if (now < next) return@repeat
                    val sides = if (paced) listOf(scheduler.nextSide(true, mode,
                        risks[front]?.level ?: WarnLevel.NONE, false, false, speed)) else SurroundSide.entries
                    for (side in sides) {
                        val m = map.mappingFor(mode, side.toCameraViewAngle())
                        val frame = sample(m, 320, 180)
                        val crop = farCropForBand(band.update(speed, now))
                        val far = shouldIncludeFarTile(side, fronts, pacer)
                        val r = cameraFarRoi(320, 180, crop.widthPx, map.slot(CameraViewAngle.FRONT))
                        val tile = if (!far) null else {
                            val norm = NormalizedRoi(r.x / 320f, r.y / 180f, (r.x + r.w) / 320f, (r.y + r.h) / 180f)
                            sample(m.copy(roi = subRoiInSource(m.roi, norm, m.rotation, m.flipX, m.flipY)), 300, 300)
                        }
                        val boxes = mutableListOf<Pair<Warning, BoxReject?>>()
                        val stats = DetectionStats { box, reason -> boxes.add(box to reason) }
                        val hits = detector.detect(frame, crop, far, side, tile, r,
                            side == SurroundSide.REAR && isDimRearFrame(gray, 320, 180), stats = stats,
                            cameraSlot = map.slot(side.toCameraViewAngle()))
                        if (side == front) fronts++
                        val tracks = trackers.getValue(side).update(hits, now, 320f).tracks
                        risks[side] = evaluateSideRisk(side, tracks, now)
                        for ((s, risk) in risks.toMap()) {
                            if (s != front && now - risk.updatedAtMs > 2 * SURROUND_HOLD_MS) {
                                trackers.getValue(s).reset()
                                risks.remove(s)
                            }
                        }
                        val details = boxes.joinToString("|") { (b, reason) ->
                            listOf(b.objectClass, b.confidence, b.left, b.top, b.right, b.bottom,
                                b.modelScale, reason ?: "KEEP").joinToString(",")
                        }
                        out.println(listOf(i, side, far, stats.drain(tracks), tracks.size,
                            risks.getValue(side).level, details).joinToString("\t"))
                        if (!paced) {
                            val canvas = Canvas(frame)
                            val paint = Paint().apply { style = Paint.Style.STROKE }
                            for ((b, reason) in boxes) {
                                paint.color = if (reason == null) Color.GREEN else Color.MAGENTA
                                canvas.drawRect(b.left, b.top, b.right, b.bottom, paint)
                            }
                            File(dir, "$clip-$i-$side.jpg").outputStream().use {
                                frame.compress(Bitmap.CompressFormat.JPEG, 95, it)
                            }
                        }
                    }
                    if (paced) {
                        pacer.onFrame(240)
                        next = now + if (speed == 0f) maxOf(pacer.intervalMs, 1200L) else pacer.intervalMs
                    }
                }
            }
        }
    }
}
