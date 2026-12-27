package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.AlertSoundPolicy
import com.magicpro97.za002launcher.domain.adas.BoxReject
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.LIVE_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot
import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SpeedBand
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.farCropForBand
import com.magicpro97.za002launcher.domain.adas.selectEmergencyAlert
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraMapping
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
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
    private val config = QuadCameraConfig(cameraMap = map)
    private val front = SurroundSide.FRONT

    @Test fun replay() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("vf3") == "1")
        FrameDetector(context).use { detector ->
            val clips = InstrumentationRegistry.getArguments().getString("clips") ?: "13,18"
            val runs = InstrumentationRegistry.getArguments().getString("runs") ?: "all,paced,idle,left,right"
            for (clip in clips.split(',')) {
                for (run in runs.split(',')) replay(detector, clip, run)
            }
        }
    }

    // DVR quadrants are upright. Rotate their 2x2 I420 blocks into synthetic
    // portrait sensor quadrants, preserving the sampler's top-left pixel phase.
    private fun sensorFrame(bytes: ByteArray, side: SurroundSide, config: QuadCameraConfig): Bitmap {
        val left = side == SurroundSide.LEFT
        val raw = ByteArray(bytes.size)
        fun rotatePlane(offset: Int, stride: Int, block: Int) {
            val rawStride = 720 * block / 2
            for (y in 0 until 180) for (x in 0 until 320) {
                val rx = if (left) 179 - y else 180 + y
                val ry = 320 + if (left) x else 319 - x
                val src = offset + ((180 + y) * stride + (if (left) x else 320 + x)) * block
                val dst = offset + (ry * rawStride + rx) * block
                for (j in 0 until block) for (i in 0 until block) {
                    raw[dst + j * rawStride + i] = bytes[src + j * stride + i]
                }
            }
        }
        rotatePlane(0, 1280, 2)
        rotatePlane(921600, 640, 1)
        rotatePlane(1152000, 640, 1)
        fun plane(offset: Int) = ByteBuffer.wrap(raw, offset, raw.size - offset).slice()
        val rgb = IntArray(320 * 180)
        yuv420ToRgbAndLuma(plane(0), plane(921600), plane(1152000), 720, 1, 360, 1,
            720, 1280, 320, 180, rgb, null, config.mappingFor(side))
        return Bitmap.createBitmap(rgb, 320, 180, Bitmap.Config.ARGB_8888)
    }

    private val sensorConfig = QuadCameraConfig(cameraMap =
        CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 0, 270, 90)))

    private fun replay(detector: FrameDetector, clip: String, run: String) {
        val lens = Vf3Fisheye()
        val frontSlot = map.slot(CameraViewAngle.FRONT)
        val paced = run != "all"
        // Clips named near-* are a car coming up to 1 m, standing there, and leaving.
        val near = clip.startsWith("near-")
        val speed = if (run == "idle") 0f else 30f
        val leftSignal = run == "left"
        val rightSignal = run == "right"
        val sounds = AlertSoundPolicy()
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
        val hold = FrontNearHold()
        var shownFront = emptyList<Track>()
        var next = 0L
        var fronts = 0L
        // As if the driver stood in D for the whole clip, one front look every 600 ms.
        val leadLines = mutableListOf<String>()
        var leadNow = 0L
        val lead = LeadDeparture { leadLines += "$leadNow $it" }
        val dir = File(root, "result").apply { mkdirs() }
        File(dir, "$clip-$run.tsv").printWriter().use { out ->
            out.println("frame\tside\tfar\tstats\tobjs\tlevel\tboxes\tranges\tshown\talert\tsound")
            DataInputStream(input.inputStream().buffered()).use { stream ->
                repeat((input.length() / bytes.size).toInt()) { i ->
                    stream.readFully(bytes)
                    val now = 10000L + i * 40
                    if (now < next) return@repeat
                    val sides = if (paced) listOf(scheduler.nextSide(true, mode,
                        risks[front]?.level ?: WarnLevel.NONE, leftSignal, rightSignal, speed, now)) else SurroundSide.entries
                    for (side in sides) {
                        val m = config.analysisMapping(side)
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
                            frontLens = if (side == front) lens else null,
                            useDefaultFisheyePose = supportsFrontRange(frontSlot),
                            cameraSlot = map.slot(side.toCameraViewAngle()))
                        if (!paced && (side == SurroundSide.LEFT || side == SurroundSide.RIGHT) &&
                            m.rotation == 0) {
                            val sensor = sensorFrame(bytes, side, sensorConfig)
                            check(frame.sameAs(sensor)) { "Pixel mismatch $clip $i $side" }
                            val actual = detector.detect(sensor, crop, false, side,
                                cameraSlot = sensorConfig.cameraMap.slot(side.toCameraViewAngle()))
                            check(detector.lastTiles == 2 && !detector.lastIncludedFar)
                            check(hits == actual) { "Box mismatch $clip $i $side: $hits vs $actual" }
                            sensor.recycle()
                        }
                        if (side == front) fronts++
                        if (side == front && !paced && i % 15 == 0) {
                            leadNow = i * 40L
                            lead.refresh(now, LaneDrivingSnapshot("D", 0, false, false, false, now), false)
                            if (lead.look(now, hits, 320f)) leadLines += "$leadNow REMINDER"
                        }
                        val tracks = trackers.getValue(side).update(hits, now, 320f).tracks
                        if (side == front) {
                            val own = if (near) (if (i in 100..225) 0f else 10f) else speed
                            shownFront = hold.update(tracks, now, 320f, own).map { it.first }
                        }
                        risks[side] = evaluateSideRisk(side, if (side == front) shownFront else tracks, now,
                            signalActive = side == SurroundSide.LEFT && leftSignal || side == SurroundSide.RIGHT && rightSignal,
                            wasNear = (risks[side]?.level ?: WarnLevel.NONE) >= WarnLevel.ORANGE)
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
                        val ranges = hits.joinToString("|") { b ->
                            listOf(b.objectClass, b.rawDistanceM, b.distanceM,
                                b.fisheyeEstimate?.source ?: "BOX").joinToString(",")
                        }
                        val none = { s: SurroundSide -> risks[s] ?: SideRiskSummary(s) }
                        val alert = selectEmergencyAlert(Frame(
                            bitmap = null, tracks = shownFront, ghosts = emptyList(), lane = null, detectMs = 0L,
                            surround = buildSurroundSnapshot(none(front), none(SurroundSide.LEFT), none(SurroundSide.RIGHT),
                                none(SurroundSide.REAR), leftSignal, rightSignal),
                        ))
                        val sound = alert?.let { sounds.decide(it, now, soundOn = true, standing = speed == 0f) }
                        val shown = risks.getValue(side).topTracks.joinToString("|") {
                            "${it.warning.objectClass},${it.warning.level},${it.warning.distanceM},${it.warning.rawDistanceM},${it.consecutiveMisses}"
                        }
                        out.println(listOf(i, side, far, stats.drain(tracks), tracks.size, risks.getValue(side).level, details, ranges,
                            shown, alert?.let { "${it.kind}/${it.side}/${it.distanceM}" } ?: "-", sound ?: "-").joinToString("\t"))
                        if (InstrumentationRegistry.getArguments().getString("pics") == "1" && !paced) {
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
                        // Measured on the car: 195 ms a tile (heartbeats of 2026-12-27).
                        pacer.onFrame(195L * detector.lastTiles)
                        next = now + if (speed == 0f) maxOf(195L * detector.lastTiles + 40, 1200L) else 195L * detector.lastTiles + 40
                    }
                }
            }
        }
        if (!paced) File(dir, "$clip-lead.tsv").writeText("watching=${lead.watching}\n" + leadLines.joinToString("\n"))
    }
}
