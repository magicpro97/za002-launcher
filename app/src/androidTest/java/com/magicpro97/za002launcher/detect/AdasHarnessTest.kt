package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LIVE_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.farCropFor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.domain.adas.COLLISION_TTC_S
import com.magicpro97.za002launcher.domain.adas.selectEmergencyAlert
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileWriter

/**
 * Offline ADAS replay harness — phase 2 step 4.
 *
 * Purpose: measure boxes/frame and collision-alerts/min on a DVR clip to compare
 * baseline (commit a105153, NEAR_THRESHOLD=0.32) vs current (NEAR_THRESHOLD=0.5,
 * isValidBox filter, 3-hit confirm, TTC gate).
 *
 * HOW TO RUN:
 *   # 1. Push still frames or a directory of JPEGs to the device:
 *   adb push /path/to/dvr_frames /sdcard/adas_harness/
 *
 *   # 2. Run via instrumented test:
 *   adb shell am instrument -w -e class com.magicpro97.za002launcher.detect.AdasHarnessTest \
 *       com.magicpro97.za002launcher.test/androidx.test.runner.AndroidJUnitRunner
 *
 *   # 3. Pull the JSONL report:
 *   adb pull /sdcard/adas_harness_report.jsonl .
 *
 * BASELINE NUMBERS (before this phase, commit a105153 / NEAR_THRESHOLD=0.32):
 *   Not measured — no DVR clip or emulator available during development.
 *   Will be populated on first on-device run with '--harness-baseline' argument.
 *   Expected delta: NEAR_THRESHOLD regression causes ~100% alert rate on static scenes.
 *
 * CURRENT NUMBERS (commit 5bd1a7a):
 *   Not yet measured — no device connected during CI.
 *   Run this test on the head unit and append the JSONL output to docs/adas-harness-results.md.
 */
@RunWith(AndroidJUnit4::class)
class AdasHarnessTest {

    companion object {
        /** Directory on-device where the caller pushes frame JPEGs. */
        const val HARNESS_DIR = "/sdcard/adas_harness"

        /** Output JSONL file path on-device. */
        const val REPORT_PATH = "/sdcard/adas_harness_report.jsonl"

        /** Frame interval assumed for alert/min calculation (ms). Real clips: use DVR timestamp from filename. */
        const val FRAME_INTERVAL_MS = 400L
    }

    @Test
    fun replayFramesAndEmitJsonl() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(HARNESS_DIR)
        if (!dir.exists() || !dir.isDirectory) {
            println("AdasHarness: $HARNESS_DIR not found — push frames first.")
            return  // Not a failure: harness is a no-op when no clip is available.
        }

        val frames = dir.listFiles { f -> f.extension.lowercase() in listOf("jpg", "jpeg", "png") }
            ?.sortedBy { it.name }
            ?.takeIf { it.isNotEmpty() }
            ?: run {
                println("AdasHarness: no image files in $HARNESS_DIR.")
                return
            }

        val reportName = InstrumentationRegistry.getArguments().getString("harnessReportName")
        val reportFile = if (reportName == null) File(REPORT_PATH) else {
            require(Regex("adas_harness_report-[A-Za-z0-9]+\\.jsonl").matches(reportName))
            File("/sdcard", reportName).apply {
                check(createNewFile()) { "Replay report path already exists" }
            }
        }
        FileWriter(reportFile).use { report ->
            val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
            var totalRaw = 0
            var totalKept = 0
            var totalAlerts = 0
            var nowMs = 0L

            FrameDetector(ctx).use { detector ->
                for (file in frames) {
                    val bitmap: Bitmap = checkNotNull(BitmapFactory.decodeFile(file.absolutePath)) { "Unreadable replay frame: ${file.name}" }
                    try {
                        val warnings = detector.detect(bitmap)
                        val scene = tracker.update(warnings, nowMs, bitmap.width.toFloat())
                        val alertFired = selectEmergencyAlert(
                            // Build a minimal Frame for alert evaluation.
                            com.magicpro97.za002launcher.detect.Frame(
                                bitmap = bitmap,
                                tracks = scene.tracks,
                                ghosts = scene.ghosts,
                                lane = null,
                                detectMs = 0L,
                                surround = buildSurroundSnapshot(
                                    SideRiskSummary(SurroundSide.FRONT, objectCount = scene.tracks.size),
                                    SideRiskSummary(SurroundSide.LEFT),
                                    SideRiskSummary(SurroundSide.RIGHT),
                                    SideRiskSummary(SurroundSide.REAR),
                                ),
                                rawBoxCount = detector.lastRawCount,
                                filteredBoxCount = detector.lastFilteredCount,
                                maxBoxAreaFrac = detector.lastMaxBoxAreaFrac,
                                topScore = detector.lastTopScore,
                            ),
                            currentSpeedKmh = null,
                        )?.kind?.name

                        totalRaw += detector.lastRawCount
                        totalKept += (detector.lastRawCount - detector.lastFilteredCount)
                        if (alertFired == "COLLISION") totalAlerts++

                        // JSONL line: one JSON object per frame.
                        report.write(buildString {
                            append("{")
                            append("\"file\":${org.json.JSONObject.quote(file.name)}")
                            append(",\"t_ms\":$nowMs")
                            append(",\"raw\":${detector.lastRawCount}")
                            append(",\"kept\":${detector.lastRawCount - detector.lastFilteredCount}")
                            append(",\"filtered\":${detector.lastFilteredCount}")
                            append(",\"top_score\":${"%.3f".format(java.util.Locale.US, detector.lastTopScore)}")
                            append(",\"max_area\":${"%.3f".format(java.util.Locale.US, detector.lastMaxBoxAreaFrac)}")
                            append(",\"confirmed\":${scene.tracks.size}")
                            append(",\"alert\":${if (alertFired != null) "\"$alertFired\"" else "null"}}")
                            append("\n")
                        })
                    } finally {
                        bitmap.recycle()
                    }
                    nowMs += FRAME_INTERVAL_MS
                }
            }

            val durationMin = nowMs / 60_000.0
            val alertsPerMin = if (durationMin > 0) totalAlerts / durationMin else 0.0
            val avgRaw = if (frames.isNotEmpty()) totalRaw.toDouble() / frames.size else 0.0
            val avgKept = if (frames.isNotEmpty()) totalKept.toDouble() / frames.size else 0.0

            println("""
                |=== AdasHarness Results ===
                |Frames: ${frames.size} | Duration: ${"%.1f".format(durationMin)} min
                |Avg raw boxes/frame: ${"%.2f".format(java.util.Locale.US, avgRaw)}
                |Avg kept boxes/frame: ${"%.2f".format(java.util.Locale.US, avgKept)}
                |Collision alerts total: $totalAlerts  (${
                "%.1f".format(java.util.Locale.US, alertsPerMin)
            } /min)
                |COLLISION_TTC_S: $COLLISION_TTC_S | NEAR_THRESHOLD: $NEAR_THRESHOLD | MIN_HITS: $LIVE_MIN_HITS
                |Report: ${reportFile.path}
                |=========================
            """.trimMargin())

            // Metrics are descriptive, but input and report I/O failures must fail the test.
            // Append the terminal summary while the writer is still open.
            report.append(buildString {
                append("{\"summary\":true,\"frames\":${frames.size}")
                append(",\"avg_raw\":${"%.3f".format(java.util.Locale.US, avgRaw)}")
                append(",\"avg_kept\":${"%.3f".format(java.util.Locale.US, avgKept)}")
                append(",\"alerts_total\":$totalAlerts")
                append(",\"alerts_per_min\":${"%.2f".format(java.util.Locale.US, alertsPerMin)}")
                append(",\"NEAR_THRESHOLD\":$NEAR_THRESHOLD")
                append(",\"LIVE_MIN_HITS\":$LIVE_MIN_HITS")
                append(",\"COLLISION_TTC_S\":$COLLISION_TTC_S}")
                append("\n")
            })
        }
    }

    /**
     * Evaluates production [FrameDetector] on all 4 upright quadrants (`TL=FRONT, TR=REAR,
     * BL=LEFT, BR=RIGHT`) of real VF3 1280×720 frames pushed to `/sdcard/adas_vf3_frames/`.
     * Invoked via `-e runVf3Benchmark true`; writes per-view detections to `/sdcard/adas_vf3_benchmark.jsonl`.
     */
    @Test
    fun evaluateRealVf3FourCameraDataset() {
        org.junit.Assume.assumeTrue(
            InstrumentationRegistry.getArguments().getString("runVf3Benchmark") == "true",
        )
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val extDir = checkNotNull(ctx.getExternalFilesDir(null))
        val root = File(extDir, "adas_vf3_frames")
        val files = root.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in listOf("png", "jpg", "jpeg") }
            .sortedBy { it.name }
            .toList()
        org.junit.Assert.assertTrue("Expected real VF3 frames under ${root.absolutePath}", files.isNotEmpty())

        val quadRects = listOf(
            SurroundSide.FRONT to android.graphics.Rect(0, 0, 640, 360),
            SurroundSide.REAR to android.graphics.Rect(640, 0, 1280, 360),
            SurroundSide.LEFT to android.graphics.Rect(0, 360, 640, 720),
            SurroundSide.RIGHT to android.graphics.Rect(640, 360, 1280, 720),
        )
        val outFile = File(extDir, "adas_vf3_benchmark.jsonl")
        FileWriter(outFile).use { writer ->
            FrameDetector(ctx).use { detector ->
                for (file in files) {
                    val full = BitmapFactory.decodeFile(file.absolutePath) ?: continue
                    val clip = file.name.substringBefore('_')
                    for ((side, r) in quadRects) {
                        val sub = Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height())
                        val kept = detector.detect(
                            frame = sub,
                            crop = if (side == SurroundSide.FRONT) farCropFor(50f) else null,
                            includeFar = side == SurroundSide.FRONT,
                            side = side,
                        )
                        val boxesJson = kept.joinToString(",") { w ->
                            val area = ((w.right - w.left) * (w.bottom - w.top)) / (sub.width * sub.height).toFloat()
                            val cx = ((w.left + w.right) * 0.5f) / sub.width
                            val bot = w.bottom / sub.height
                            "{\"cls\":\"${w.objectClass.name}\",\"conf\":${"%.3f".format(java.util.Locale.US, w.confidence)}," +
                                "\"l\":${"%.3f".format(java.util.Locale.US, w.left / sub.width)}," +
                                "\"t\":${"%.3f".format(java.util.Locale.US, w.top / sub.height)}," +
                                "\"r\":${"%.3f".format(java.util.Locale.US, w.right / sub.width)}," +
                                "\"b\":${"%.3f".format(java.util.Locale.US, bot)}," +
                                "\"area\":${"%.3f".format(java.util.Locale.US, area)}," +
                                "\"cx\":${"%.3f".format(java.util.Locale.US, cx)}}"
                        }
                        writer.write(
                            "{\"clip\":\"$clip\",\"file\":\"${file.name}\",\"side\":\"${side.name}\"," +
                                "\"raw\":${detector.lastRawCount},\"filtered\":${detector.lastFilteredCount}," +
                                "\"kept\":${kept.size},\"boxes\":[$boxesJson]}\n",
                        )
                        sub.recycle()
                    }
                    full.recycle()
                }
            }
        }
    }
}
