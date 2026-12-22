package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.farCropForBand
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
 * Where the frame budget goes on this device: near tile vs near+far, far-step 1 vs 2, threads 2 vs 4,
 * and the paced loop's real fps - all at the real capture size, and all measured interleaved (A, B,
 * A, B) so the emulator's own drift hits both sides of a comparison equally.
 *
 * Numbers only; the shipped policy (FAR_STEP, detectIntervalMs) is asserted in DetectPacerTest.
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

        // One tile vs two: the headline.
        FrameDetector(target).use { detector ->
            repeat(5) { detector.detect(frame, crop) } // warm the graph
            val one = ArrayList<Long>(21)
            val two = ArrayList<Long>(21)
            repeat(21) {
                one += timed { detector.detect(frame) }
                two += timed { detector.detect(frame, crop) }
            }
            report.append(
                "tiles near=%dms near+far=%dms (median, 2 threads)\n".format(median(one), median(two)),
            )
        }

        // What FAR_STEP=2 actually buys: the far tile every frame vs every 2nd.
        FrameDetector(target).use { detector ->
            val step1 = ArrayList<Long>(21)
            val step2 = ArrayList<Long>(21)
            var i = 0L
            repeat(21) {
                step1 += timed { detector.detect(frame, crop) }
                step2 += timed { detector.detect(frame, crop, includeFar = i++ % 2 == 0L) }
            }
            report.append(
                "far step1=%dms step2=%dms (median of alternating frames)\n"
                    .format(median(step1), median(step2)),
            )
        }

        // Threads 2 vs 4 on the one-tile path (most frames) and on the two-tile path.
        FrameDetector(target, numThreads = 2).use { two ->
            FrameDetector(target, numThreads = 4).use { four ->
                val t2 = ArrayList<Long>(21)
                val t4 = ArrayList<Long>(21)
                repeat(21) {
                    t2 += timed { two.detect(frame) }
                    t4 += timed { four.detect(frame) }
                }
                report.append(
                    "threads near t2=%dms t4=%dms (median)\n".format(median(t2), median(t4)),
                )
                t2.clear()
                t4.clear()
                repeat(11) {
                    t2 += timed { two.detect(frame, crop) }
                    t4 += timed { four.detect(frame, crop) }
                }
                report.append(
                    "threads near+far t2=%dms t4=%dms (median)\n".format(median(t2), median(t4)),
                )
            }
        }

        // The old shape, measured the same way: far tile every frame, a fixed 334 ms gap.
        FrameDetector(target).use { detector ->
            var frames = 0
            var work = 0L
            val started = android.os.SystemClock.elapsedRealtime()
            while (android.os.SystemClock.elapsedRealtime() - started < 8_000) {
                val t = android.os.SystemClock.elapsedRealtime()
                detector.detect(frame, crop)
                work += android.os.SystemClock.elapsedRealtime() - t
                frames++
                Thread.sleep((OLD_INTERVAL_MS - (android.os.SystemClock.elapsedRealtime() - t)).coerceAtLeast(0))
            }
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            report.append(
                "old 334ms/toi-moi-khung frames=%d fps=%.1f work=%dms/frame\n".format(
                    frames, frames * 1000f / elapsed, work / frames,
                ),
            )
        }

        // Real frame rate of the paced pipeline, exactly as the service paces it: gap = last cost
        // + 50 ms clamped, far tile every 2nd frame (step 2) vs every frame (step 1, the old shape).
        for (step in intArrayOf(1, 2)) {
            FrameDetector(target).use { detector ->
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

    private fun timed(block: () -> Unit): Long {
        val started = System.nanoTime()
        block()
        return (System.nanoTime() - started) / 1_000_000
    }

    private fun median(times: ArrayList<Long>): Long {
        Collections.sort(times)
        return times[times.size / 2]
    }

    private companion object {
        const val TAG = "DetectLatency"

        /** The interval the service shipped before this change: 3 fps, fixed. */
        const val OLD_INTERVAL_MS = 334L
    }
}
