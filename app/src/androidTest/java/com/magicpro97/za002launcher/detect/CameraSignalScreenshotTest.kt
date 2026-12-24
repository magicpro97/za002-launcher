package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.di.appEntryPoints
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
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Captures the three vehicle-signal camera states for review: hazard → full-screen 4 Cam,
 * reverse → full-screen REAR, and camera-in-use → the explicit message (never a black screen).
 * Signal inputs are injected in-process: GearSource for gear/reverse, and the activity's own
 * `evaluateTurnSignalOverlay` for the blinker pair (it is private; called by reflection so no
 * production entry point exists only for tests).
 */
@RunWith(AndroidJUnit4::class)
class CameraSignalScreenshotTest {
    @Test
    fun captureSignalStates() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureSignals") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val detectionBus = context.appEntryPoints().detectionBus()
        val cameraPreviewBridge = context.appEntryPoints().cameraPreviewBridge()
        val detectGate = context.appEntryPoints().detectGate()
        val gearSource = context.appEntryPoints().gearSource()
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        // The real TYPE_APPLICATION_OVERLAY path (not the in-activity fallback) needs the appop.
        instrumentation.uiAutomation
            .executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            .close()
        SystemClock.sleep(500)
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            runBlocking {
                prefs.setAdasViewMode(AdasViewMode.AR)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
                prefs.setAdasCameraAngle(CameraViewAngle.ALL_4)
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
            SystemClock.sleep(1000)

            // 1. Hazard (both blinkers) → full-screen 4 Cam.
            signal(activity, left = true, right = true, hazard = true)
            // Second evaluation: the 1800 ms hold only arms after the first ON edge.
            SystemClock.sleep(400)
            signal(activity, left = true, right = true, hazard = true)
            capture(instrumentation, context, "signal-hazard-4cam.png")

            // 2. Reverse → full-screen REAR (our view, not the vendor app).
            signal(activity, left = false, right = false, hazard = false)
            SystemClock.sleep(2000)
            instrumentation.runOnMainSync {
                gearSource.gear = "R"
                gearSource.setMcuReverse(true)
            }
            SystemClock.sleep(2500)
            capture(instrumentation, context, "signal-reverse-rear.png")

            // 3. Camera held by another app → explicit message, never black.
            detectGate.source = AdasSource.CAMERA_YIELDED
            SystemClock.sleep(1500)
            capture(instrumentation, context, "signal-camera-busy.png")
        } finally {
            instrumentation.runOnMainSync {
                gearSource.setMcuReverse(false)
                gearSource.gear = "P"
            }
            SystemClock.sleep(500)
            instrumentation.runOnMainSync { activity.finish() }
            runBlocking {
                prefs.setAdasViewMode(before.adasViewMode)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
                prefs.setAdasCameraAngle(before.adasCameraAngle)
            }
        }
    }

    /** Calls the activity's private signal handler so the real state machine and UI run. */
    private fun signal(activity: MainActivity, left: Boolean, right: Boolean, hazard: Boolean) {
        val method = MainActivity::class.java.getDeclaredMethod(
            "evaluateTurnSignalOverlay",
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        method.isAccessible = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            method.invoke(activity, left, right, hazard)
        }
    }

    private fun capture(
        instrumentation: android.app.Instrumentation,
        context: android.content.Context,
        name: String,
    ) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(600)
        // screencap as the shell uid: it composites every window, including the
        // TYPE_APPLICATION_OVERLAY full-screen 360 that UiAutomation.takeScreenshot misses.
        instrumentation.uiAutomation.executeShellCommand("mkdir -p /sdcard/Pictures/za002-shots").close()
        instrumentation.uiAutomation
            .executeShellCommand("screencap -p /sdcard/Pictures/za002-shots/$name")
            .close()
        SystemClock.sleep(400)
    }

    private fun grid(width: Int, height: Int, color: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
            val canvas = Canvas(this)
            val paint = Paint().apply {
                this.color = Color.WHITE
                strokeWidth = 3f
            }
            for (x in 17 until width step 36) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), paint)
            for (y in 11 until height step 24) canvas.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), paint)
        }
}
