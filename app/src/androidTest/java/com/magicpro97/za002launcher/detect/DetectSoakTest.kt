package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DetectSoakTest {
    @Test
    fun detectAndOverlayForTenMinutes() {
        val argument = InstrumentationRegistry.getArguments().getString("soakMinutes")
        val minutes = if (argument == null) 10 else requireNotNull(argument.toIntOrNull()) {
            "soakMinutes must be an integer (2–10), got $argument"
        }
        require(minutes in 2..10) { "soakMinutes must be between 2 and 10, got $minutes" }
        val warmupMs = if (minutes == 2) 20_000 else 60_000
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outDir = File(context.getExternalFilesDir(null), "detect").apply { mkdirs() }
        val report = File(outDir, "soak.txt")
        report.bufferedWriter().use { output ->
            fun log(line: String) {
                output.appendLine(line)
                output.flush()
                android.util.Log.i("DetectSoakTest", line)
            }
            log("headless detect+overlay soak $minutes min, warmup $warmupMs ms, ${Build.MODEL} API ${Build.VERSION.SDK_INT}")
            val frame = Bitmap.createBitmap(CAPTURE_W, CAPTURE_H, Bitmap.Config.ARGB_8888)
            var pane: Bitmap? = null
            try {
                val overlay = Bitmap.createBitmap(1600, 720, Bitmap.Config.ARGB_8888)
                pane = overlay
                val frameCanvas = Canvas(frame)
                val paneCanvas = Canvas(overlay)
                val block = Paint().apply { color = Color.rgb(210, 210, 215) }
                val checkpoints = mutableListOf<MemoryCheckpoint>()
                FrameDetector(context).use { detector ->
                    MemoryTestProbe(context).use { probe ->
                        val started = SystemClock.elapsedRealtime()
                        val durationMs = minutes * 60_000L
                        var next = warmupMs.toLong()
                        var frameIndex = 0
                        var previousCheckpointFrames = 0
                        fun elapsed() = SystemClock.elapsedRealtime() - started
                        while (true) {
                            if (elapsed() >= next) {
                                check(frameIndex > previousCheckpointFrames) { "No inference since previous checkpoint" }
                                val checkpoint = probe.sample(::elapsed)
                                checkpoints += checkpoint
                                log("t=${checkpoint.elapsedMs}ms frames=$frameIndex ${checkpoint.kib} KiB")
                                previousCheckpointFrames = frameIndex
                                if (next == durationMs) break
                                next = (next + 10_000).coerceAtMost(durationMs)
                            }
                            val x = (frameIndex % 120) * 2f
                            frameCanvas.drawColor(Color.rgb(40, 40, 48))
                            frameCanvas.drawRect(x, 30f, x + 60f, 110f, block)
                            val warnings = detector.detect(frame)
                            OverlayRenderer.draw(paneCanvas, warnings, overlay.width, overlay.height)
                            frameIndex++
                        }
                    }
                }
                verifySoakMemory(checkpoints, checkSlope = minutes == 10, report = ::log)
            } finally {
                pane?.recycle()
                frame.recycle()
            }
        }
    }

    @Test
    fun soakGateRejectsPersistentGrowthAndExcessSlope() {
        fun series(growth: Long, intervals: Int) = (0..intervals).map { i ->
            MemoryCheckpoint(i * 10_000L, MemoryMetric.entries.map { metric ->
                20_000L + if (metric == MemoryMetric.JAVA_HEAP) i * growth else 0
            })
        }
        verifySoakMemory(series(1, 54), checkSlope = true) {}
        assertThrows(AssertionError::class.java) {
            verifySoakMemory(series(342, 3), checkSlope = false) {}
        }
        assertThrows(AssertionError::class.java) {
            verifySoakMemory(series(11, 54), checkSlope = true) {}
        }
    }
}
