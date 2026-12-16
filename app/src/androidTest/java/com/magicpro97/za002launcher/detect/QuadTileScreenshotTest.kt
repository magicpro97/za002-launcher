package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Captures the actual Home 4 Cam pane with identical input frames across APKs. */
@RunWith(AndroidJUnit4::class)
class QuadTileScreenshotTest {
    @Test
    fun captureFixedFrames() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureQuadFixture") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            runBlocking {
                prefs.setAdasViewMode(AdasViewMode.AR)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
                prefs.setAdasCameraAngle(CameraViewAngle.ALL_4)
            }
            SystemClock.sleep(1500)
            instrumentation.runOnMainSync { context.stopService(Intent(context, ScreenCaptureService::class.java)) }
            SystemClock.sleep(1500)
            val config = CameraPreviewBridge.quadConfig
            val width = 480
            val height = 320
            CameraPreviewBridge.publishSurroundPreview(
                QuadSurroundPreview(
                    grid(width, height, Color.rgb(50, 85, 145)),
                    grid(width, height, Color.rgb(142, 97, 55)),
                    grid(width, height, Color.rgb(67, 128, 95)),
                    grid(width, height, Color.rgb(126, 69, 114)),
                    1L, config, width * 2, height * 2,
                ),
            )
            DetectionBus.latest = null
            DetectGate.source = AdasSource.CAMERA
            DetectGate.live = true
            SystemClock.sleep(1500)
            val screenshot = instrumentation.uiAutomation.takeScreenshot()
            assertNotNull(screenshot)
            context.openFileOutput("quad-fixed.png", 0).use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            runBlocking {
                prefs.setAdasViewMode(before.adasViewMode)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
                prefs.setAdasCameraAngle(before.adasCameraAngle)
            }
        }
    }

    private fun grid(width: Int, height: Int, color: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
            val canvas = Canvas(this)
            val paint = Paint().apply { this.color = Color.WHITE; strokeWidth = 3f }
            for (x in 17 until width step 36) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), paint)
            for (y in 29 until height step 43) canvas.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), paint)
        }
}
