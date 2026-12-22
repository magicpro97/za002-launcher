package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/**
 * Evidence harness on the emulator: three real photos -> detections -> the same OverlayRenderer the
 * launcher pane draws with -> PNG + measured milliseconds. Runs nowhere near the car's 360 camera.
 */
@RunWith(AndroidJUnit4::class)
class DetectEvidenceTest {

    private val cases = listOf(
        Triple("pedestrian.jpg", ObjectClass.PEDESTRIAN, "detect-person.png"),
        Triple("motorcycle.jpg", ObjectClass.MOTORCYCLE, "detect-2wheel.png"),
        Triple("car.jpg", ObjectClass.CAR, "detect-4wheel.png"),
    )

    @Test
    fun eachClassIsDetectedLabelledAndDrawn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val testAssets = instrumentation.context.assets
        val outDir = File(target.getExternalFilesDir(null), "detect").apply { mkdirs() }
        val report = StringBuilder("SSD MobileNet V1 300 int8 (300x300) trên ${android.os.Build.MODEL}, " +
            "API ${android.os.Build.VERSION.SDK_INT}, emulator=not ZA002\n")

        FrameDetector(target).use { detector ->
            for ((asset, expected, png) in cases) {
                val bitmap = testAssets.open(asset).use { BitmapFactory.decodeStream(it) }
                // Frame the foreground scooters as near traffic for the current wide-angle FRONT ROI.
                val frame = if (asset == "motorcycle.jpg") {
                    Bitmap.createBitmap(bitmap, 370, 400, 570, 450)
                } else {
                    bitmap
                }
                val warnings = detector.detect(frame)
                val hits = warnings.filter { it.objectClass == expected }
                assertTrue(
                    "$asset: expected $expected, got ${warnings.map { it.objectClass }}",
                    hits.isNotEmpty(),
                )

                val times = ArrayList<Long>()
                repeat(3) { detector.detect(frame) } // warm-up
                repeat(10) {
                    val started = System.nanoTime()
                    detector.detect(frame)
                    times += (System.nanoTime() - started) / 1_000_000
                }
                Collections.sort(times)
                val median = times[times.size / 2]
                report.append(
                    "%s -> %s x%d (%.2f conf), %dx%d, median %d ms, min %d ms, max %d ms\n".format(
                        asset, expected, hits.size, hits.maxOf { it.confidence },
                        frame.width, frame.height, median, times.first(), times.last(),
                    ),
                )
                for (w in warnings) {
                    assertTrue("box outside frame: $w", w.left >= 0f && w.top >= 0f && w.right <= frame.width && w.bottom <= frame.height)
                    report.append(
                        "  %-12s conf=%.2f box=[%.0f,%.0f,%.0f,%.0f] h=%.0fpx %.1fm %s\n".format(
                            w.objectClass, w.confidence, w.left, w.top, w.right, w.bottom,
                            w.bottom - w.top, w.distanceM, w.level,
                        ),
                    )
                }

                val shot = frame.copy(Bitmap.Config.ARGB_8888, true)
                OverlayRenderer.draw(Canvas(shot), warnings, shot.width, shot.height)
                File(outDir, png).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        File(outDir, "detect-ms.txt").writeText(report.toString())
    }
}
