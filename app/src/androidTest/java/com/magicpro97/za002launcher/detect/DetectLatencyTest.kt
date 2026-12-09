package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/**
 * Where the frame budget goes on this device, measured on the real capture size (CAPTURE_W x
 * CAPTURE_H): near tile only, far-step 1/2/3, at 2/3/4 threads, then the paced loop's real fps.
 * Numbers only; the shipped policy (FAR_STEP/detectIntervalMs) is asserted in DetectPacerTest.
 */
@RunWith(AndroidJUnit4::class)
class DetectLatencyTest {

    @Test
    fun measureTileCosts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val asset = instrumentation.context.assets.open("car.jpg").use { BitmapFactory.decodeStream(it) }
        // Cost is set by the frame size, not the picture: the service mirrors at CAPTURE_W x CAPTURE_H.
        val frame = Bitmap.createScaledBitmap(asset, CAPTURE_W, CAPTURE_H, true)
        val crop = farCropForBand(55f)
        val report = StringBuilder(
            "detect cost on ${android.os.Build.MODEL}, API ${android.os.Build.VERSION.SDK_INT}, " +
                "cores=${Runtime.getRuntime().availableProcessors()}, frame=${frame.width}x${frame.height}\n",
        )
        for (threads in intArrayOf(2, 3, 4)) {
            FrameDetector(target, numThreads = threads).use { detector ->
                val near = sample { detector.detect(frame) } // crop null -> near tile only
                val step1 = sample { detector.detect(frame, crop) } // near + far every frame
                var i = 0
                val step2 = sample { detector.detect(frame, crop, includeFar = i++ % 2 == 0) }
                i = 0
                val step3 = sample { detector.detect(frame, crop, includeFar = i++ % 3 == 0) }
                report.append(
                    ("threads=%d near %d/%dms step1 %d/%dms step2 %d/%dms step3 %d/%dms (median/p95)\n")
                        .format(
                            threads, near.first, near.second, step1.first, step1.second,
                            step2.first, step2.second, step3.first, step3.second,
                        ),
                )
                Log.i(TAG, "threads=$threads near=${near.first} step1=${step1.first} step2=${step2.first} step3=${step3.first}")
            }
        }
        // Real frame rate of the paced pipeline, exactly as the service paces it: interval from the
        // last frame's cost (detectIntervalMs), step 1 (old: two inferences every frame) vs step 2.
        for (step in intArrayOf(1, 2)) {
            FrameDetector(target).use { detector -> // shipped default threads
                var i = 0L
                var frames = 0
                var work = 0L
                val started = android.os.SystemClock.elapsedRealtime()
                while (android.os.SystemClock.elapsedRealtime() - started < 8_000) {
                    val t = android.os.SystemClock.elapsedRealtime()
                    detector.detect(frame, crop, includeFar = step == 1 || i++ % 2 == 0L)
                    val cost = android.os.SystemClock.elapsedRealtime() - t
                    work += cost
                    frames++
                    // Same gap the service leaves: until intervalMs (cost + 50, clamped) since this start.
                    Thread.sleep((detectIntervalMs(cost) - cost).coerceAtLeast(0))
                }
                val elapsed = android.os.SystemClock.elapsedRealtime() - started
                report.append(
                    "paced step=%d frames=%d fps=%.1f work=%dms/frame\n".format(
                        step, frames, frames * 1000f / elapsed, work / frames,
                    ),
                )
            }
        }
        val out = File(target.getExternalFilesDir(null), "detect-latency.txt")
        out.writeText(report.toString())
        Log.i(TAG, report.toString())
    }

    /** Warm up, then median and p95 of [reps] runs. */
    private fun sample(reps: Int = 21, block: () -> Unit): Pair<Long, Long> {
        repeat(5) { block() }
        val times = ArrayList<Long>(reps)
        repeat(reps) {
            val started = System.nanoTime()
            block()
            times += (System.nanoTime() - started) / 1_000_000
        }
        Collections.sort(times)
        return times[times.size / 2] to times[(times.size * 95) / 100 - 1]
    }

    private companion object {
        const val TAG = "DetectLatency"
    }
}
