package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.di.appEntryPoints
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        val detectionBus = context.appEntryPoints().detectionBus()
        val cameraPreviewBridge = context.appEntryPoints().cameraPreviewBridge()
        val detectGate = context.appEntryPoints().detectGate()
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val full360 = InstrumentationRegistry.getArguments().getString("captureFull360") == "true"
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            runBlocking {
                prefs.setAdasViewMode(AdasViewMode.AR)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
                prefs.setAdasCameraAngle(CameraViewAngle.ALL_4)
                if (full360) prefs.updateQuadTileCalibration(CameraViewAngle.FRONT) { QuadTileCalibration.IDENTITY }
            }
            SystemClock.sleep(1500)
            instrumentation.runOnMainSync { context.stopService(Intent(context, ScreenCaptureService::class.java)) }
            SystemClock.sleep(1500)
            val config = cameraPreviewBridge.quadConfig
            val width = 480
            val height = 320
            cameraPreviewBridge.publishSurroundPreview(
                QuadSurroundPreview(
                    grid(width, height, Color.rgb(50, 85, 145)),
                    grid(width, height, Color.rgb(142, 97, 55)),
                    grid(width, height, Color.rgb(67, 128, 95)),
                    grid(width, height, Color.rgb(126, 69, 114)),
                    1L, config, width * 2, height * 2,
                ),
            )
            detectionBus.latest = null
            detectGate.source = AdasSource.CAMERA
            detectGate.live = true
            SystemClock.sleep(1500)
            val screenshot = instrumentation.uiAutomation.takeScreenshot()
            assertNotNull(screenshot)
            context.openFileOutput("quad-fixed.png", 0).use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (full360) {
                assertEquals(1600, screenshot.width)
                assertEquals(720, screenshot.height)
                val ui = instrumentation.uiAutomation
                fun capture(name: String) {
                    instrumentation.waitForIdleSync()
                    SystemClock.sleep(500)
                    val image = ui.takeScreenshot()
                    assertNotNull(image)
                    context.openFileOutput(name, 0).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                ui.tap(800f, 396f) // center car → actual fullscreen overlay at 1600 × 720, 160 dpi
                capture("full360-quad.png")
                ui.tap(1500f, 680f) // Thêm
                ui.tap(1500f, 480f) // Căn chỉnh
                val down = SystemClock.uptimeMillis()
                ui.touch(down, MotionEvent.ACTION_DOWN, 430f to 140f)
                ui.touch(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    430f to 140f, 560f to 140f)
                ui.touch(down, MotionEvent.ACTION_MOVE, 530f to 206f, 729f to 262f)
                assertEquals(QuadTileCalibration.IDENTITY, runBlocking { prefs.preferences.first() }.quadTileCalibrations[CameraViewAngle.FRONT])
                ui.touch(down, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    530f to 206f, 729f to 262f)
                ui.touch(down, MotionEvent.ACTION_UP, 530f to 206f)
                val tuned = runBlocking {
                    withTimeout(5000L) { prefs.preferences.first { it.quadTileCalibrations[CameraViewAngle.FRONT] != QuadTileCalibration.IDENTITY } }
                }.quadTileCalibrations.getValue(CameraViewAngle.FRONT)
                assertTrue(tuned.scale > 1.5f && tuned.rotDeg > 15f && tuned.dx > 0.08f && tuned.dy == 0.25f)
                capture("full360-quad-tuned.png")
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            runBlocking {
                prefs.setAdasViewMode(before.adasViewMode)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
                prefs.setAdasCameraAngle(before.adasCameraAngle)
                if (full360) prefs.updateQuadTileCalibration(CameraViewAngle.FRONT) { before.quadTileCalibrations.getValue(CameraViewAngle.FRONT) }
            }
        }
    }

    private fun UiAutomation.tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x to y)
        touch(down, MotionEvent.ACTION_UP, x to y)
    }

    private fun UiAutomation.touch(down: Long, action: Int, vararg positions: Pair<Float, Float>) {
        val properties = Array(positions.size) { i -> MotionEvent.PointerProperties().apply {
            id = i
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val coords = Array(positions.size) { i -> MotionEvent.PointerCoords().apply {
            x = positions[i].first
            y = positions[i].second
            pressure = 1f
            size = 1f
        } }
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, positions.size, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            assertTrue(injectInputEvent(event, true))
        } finally {
            event.recycle()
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
