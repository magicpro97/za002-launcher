package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/**
 * Ten-minute RAM/FPS soak. Runs inside the launcher process (AndroidJUnitRunner instruments the app
 * package itself), so `dumpsys meminfo com.magicpro97.za002launcher` taken while this loops measures
 * the detection path, not a separate test process.
 *
 * Headless by design: the pane's 320x144 mirror is synthesised instead of going through
 * MediaProjection, so no consent dialog blocks the run and no on-screen window means no jank stats.
 */
@RunWith(AndroidJUnit4::class)
class DetectSoakTest {

    @Test
    fun detectAndOverlayForTenMinutes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outDir = File(context.getExternalFilesDir(null), "detect").apply { mkdirs() }
        val report = File(outDir, "soak.txt")
        report.writeText("headless detect+overlay soak, ${android.os.Build.MODEL} API ${android.os.Build.VERSION.SDK_INT}\n")

        val frame = Bitmap.createBitmap(CAPTURE_W, CAPTURE_H, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frame)
        val block = Paint()
        val memory = Debug.MemoryInfo()
        val pane = Bitmap.createBitmap(1600, 720, Bitmap.Config.ARGB_8888)
        val paneCanvas = Canvas(pane)

        FrameDetector(context).use { detector ->
            val minutes = InstrumentationRegistry.getArguments().getString("soakMinutes")?.toIntOrNull() ?: 10
            val deadline = System.nanoTime() + minutes * 60 * 1_000_000_000L
            val times = ArrayList<Long>(600)
            var minuteStart = System.nanoTime()
            var frames = 0
            var minute = 1
            while (System.nanoTime() < deadline) {
                // Moving blocks: a frozen frame would let a lazy implementation cache its way to 0 ms.
                val phase = frames % 120 / 120f
                frameCanvas.drawColor(Color.rgb(40, 40, 48))
                block.color = Color.rgb(210, 210, 215)
                frameCanvas.drawRect(phase * 240f, 30f, phase * 240f + 60f, 110f, block)

                val started = System.nanoTime()
                val warnings = detector.detect(frame)
                OverlayRenderer.draw(paneCanvas, warnings, pane.width, pane.height)
                times += (System.nanoTime() - started) / 1_000_000
                frames++

                if (System.nanoTime() - minuteStart >= 60_000_000_000L) {
                    Debug.getMemoryInfo(memory)
                    Collections.sort(times)
                    report.appendText(
                        (
                            "minute %d: %d frames in 60 s, %.1f fps, median %d ms, p95 %d ms, max %d ms, " +
                                "pss %d KB, java %d KB, native %d KB\n"
                            ).format(
                                minute, frames, frames / 60f,
                                times[times.size / 2], times[(times.size * 95) / 100], times.last(),
                                memory.totalPss, memory.dalvikPss, memory.nativePss,
                            ),
                    )
                    times.clear()
                    frames = 0
                    minute++
                    minuteStart = System.nanoTime()
                }
            }
        }
    }
}
