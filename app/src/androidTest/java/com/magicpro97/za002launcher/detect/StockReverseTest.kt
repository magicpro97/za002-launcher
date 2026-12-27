package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.magicpro97.za002launcher.data.gear.ACTION_MCU_REVSTATUS
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class StockReverseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val guard by lazy { context.appEntryPoints().bootHomeGuard() }
    private val cameraPreviewBridge by lazy { context.appEntryPoints().cameraPreviewBridge() }
    private val detectGate by lazy { context.appEntryPoints().detectGate() }
    private val gearSource by lazy { context.appEntryPoints().gearSource() }

    @Test
    fun launcherOpensRear360OnRepeatedReverseWithLegacyPreferenceAndAnotherAppInFront() {
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        var activity: MainActivity? = null
        try {
            runBlocking {
                prefs.setReplaceStock360Enabled(true) // Old installs explicitly saved this value.
                prefs.setAutoOpen360OnReverse(true)
                prefs.setAutoOpen360OnHazard(false)
                prefs.setAdasEnabled(true)
                prefs.setTurnSignalCamEnabled(true)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
            }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            shell("pm grant ${context.packageName} android.permission.CAMERA")
            shell("pm grant ${context.packageName} android.permission.ACCESS_FINE_LOCATION")
            shell("pm grant ${context.packageName} android.permission.ACCESS_COARSE_LOCATION")
            gearSource.gear = "P"
            sendReverse(true) // R already present before launcher Activity starts.
            activity = openLauncher()
            assertRear360()

            sendReverse(false)
            waitFor("Initial R exit closes 360 and starts Camera2") {
                !cameraPreviewBridge.fullScreen360Open && cameraLive()
            }
            assertCameraCadenceDuringDetectorStall()
            val heldCamera0 = detectGate.launcherHoldingCamera0
            gearSource.gear = "R" // USB alone must also open the launcher REAR view.
            assertRear360()
            assertTrue("USB R keeps the running Camera2 pipeline", detectGate.source == AdasSource.CAMERA)
            assertEquals("USB R preserves Camera0 ownership", heldCamera0, detectGate.launcherHoldingCamera0)

            gearSource.gear = "D"
            waitFor("D closes auto-opened 360 and keeps Camera2 live") {
                !cameraPreviewBridge.fullScreen360Open && cameraLive()
            }
            val clock = "com.google.android.deskclock"
            shell("am start -W -a android.intent.action.SHOW_ALARMS")
            waitFor("Clock is foreground") { foregroundIs(clock) }
            SystemClock.sleep(1_500)
            assertTrue("In D the analysis goes on behind another app", cameraLive())
            gearSource.gear = "P"
            waitFor("In P another app over Home gets the camera") { context.appEntryPoints().stock360Handover().cameraIdle() }
            val gl = context.appEntryPoints().cameraGlEngine()
            val beforeTurn = gl.presentedFrames(GlTargetId.SIDE_CAM)
            val beforeOverlay = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                setLeftSignal(activity, true)
                waitFor("Clock stays foreground with live turn signal preview") {
                    foregroundIs(clock) && cameraPreviewBridge.requestedSideOverlay == SideCamOverlay.LEFT &&
                        gl.presentedFrames(GlTargetId.SIDE_CAM) > beforeTurn && !detectGate.live
                }
                val screenshot = "/sdcard/Pictures/za002-sync/external-clock-left.png"
                shell("mkdir -p /sdcard/Pictures/za002-sync")
                waitFor("The external app screenshot contains the new overlay") {
                    checkNotNull(instrumentation.uiAutomation.takeScreenshot()).let { overlay ->
                        try {
                            (80..500 step 20).sumOf { x ->
                                (120..600 step 20).count { y -> overlay.getPixel(x, y) != beforeOverlay.getPixel(x, y) }
                            } >= 100
                        } finally {
                            overlay.recycle()
                        }
                    }
                }
                shell("screencap -p $screenshot")
                assertTrue("External overlay screenshot was saved",
                    (shell("stat -c %s $screenshot").trim().toLongOrNull() ?: 0L) > 0L)
            } finally {
                beforeOverlay.recycle()
                setLeftSignal(activity, false)
            }

            val settings = "com.android.settings"
            shell("am start -W -a android.settings.SETTINGS")
            waitFor("Settings is foreground") { foregroundIs(settings) }
            sendReverse(true) // MCU R must override the still-D USB packet.
            assertRear360()
            guard.onBootBroadcast(context, "stock-reverse-instrumentation")
            SystemClock.sleep(4_500) // Cross the existing boot fallback deadline while still in R.
            assertTrue("Boot fallback leaves Settings in front during R", foregroundIs(settings))
            assertRear360()
            guard.onUserOpenedApp() // End the synthetic boot window before resuming.

            sendReverse(false)
            waitFor("MCU R exit closes 360 and releases Camera2") {
                !cameraPreviewBridge.fullScreen360Open && context.appEntryPoints().stock360Handover().cameraIdle() &&
                    detectGate.source == AdasSource.CAMERA_YIELDED
            }
            assertTrue("Camera recovery does not take foreground", foregroundIs(settings))
            shell("am start -W -n ${context.packageName}/.MainActivity")
            waitFor("Home restores full ADAS") { foregroundIs(context.packageName) && cameraLive() }
            assertTrue(runBlocking { prefs.preferences.first().replaceStock360Enabled })
        } finally {
            instrumentation.runOnMainSync { activity?.finish() }
            guard.onUserOpenedApp()
            gearSource.gear = null
            gearSource.setMcuReverse(false)
            context.stopService(Intent(context, ScreenCaptureService::class.java))
            runBlocking {
                prefs.setAdasEnabled(before.adasEnabled)
                prefs.setTurnSignalCamEnabled(before.turnSignalCamEnabled)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
                prefs.setReplaceStock360Enabled(before.replaceStock360Enabled)
                prefs.setAutoOpen360OnReverse(before.autoOpen360OnReverse)
                prefs.setAutoOpen360OnHazard(before.autoOpen360OnHazard)
            }
        }
    }

    /** The car on 26 Dec: another app held camera 0 after ACC on, and R showed a dark screen over it. */
    @Test
    fun reverseShowsTheAppHoldingTheCameraUntilItLetsGo() = withCameraHolder { holder ->
        shell("am start -W -n $holder --ez release true")
    }

    /** In D the launcher holds the camera behind other apps. One that is in front and wants it must still get it. */
    @Test
    fun anAppInFrontTakesTheCameraFromTheAnalysisBehindIt() {
        val prefs = DefaultCarPrefsRepository(context)
        val adasWasOn = runBlocking { prefs.preferences.first().adasEnabled }
        val testPackage = instrumentation.context.packageName
        val holder = "$testPackage/com.magicpro97.za002launcher.CameraHolderActivity"
        var activity: MainActivity? = null
        try {
            runBlocking { prefs.setAdasEnabled(true) }
            for (p in listOf(context.packageName, testPackage)) shell("pm grant $p android.permission.CAMERA")
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            shell("pm grant ${context.packageName} android.permission.ACCESS_FINE_LOCATION")
            instrumentation.runOnMainSync { gearSource.gear = "D" }
            activity = openLauncher()
            waitFor("ADAS runs on Home") { cameraLive() }
            shell("am start -W -a android.settings.SETTINGS")
            SystemClock.sleep(3_000)
            assertTrue("and behind another app", cameraLive())
            shell("am start -W -n $holder")
            waitFor("The app in front has the camera") {
                "Client Package Name: $testPackage" in shell("dumpsys media.camera") && detectGate.source == AdasSource.CAMERA_YIELDED
            }
            SystemClock.sleep(8_000)
            assertTrue("and keeps it", "Client Package Name: $testPackage" in shell("dumpsys media.camera"))
            shell("am start -W -n $holder --ez release true --ez finish true")
            waitFor("ADAS comes back by itself") { cameraLive() }
        } finally {
            shell("am start -W -n $holder --ez release true --ez finish true")
            instrumentation.runOnMainSync {
                gearSource.gear = null
                activity?.finish()
            }
            context.stopService(Intent(context, ScreenCaptureService::class.java))
            runBlocking { prefs.setAdasEnabled(adasWasOn) }
        }
    }

    /** The holder never lets go; Android hands the camera over once the launcher outranks it. */
    @Test
    fun reverseTakesTheCameraFromAHolderThatWentToTheBackground() = withCameraHolder {
        shell("am start -W -a android.settings.SETTINGS")
    }

    private fun withCameraHolder(free: (String) -> Unit) {
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val testPackage = instrumentation.context.packageName
        val holder = "$testPackage/com.magicpro97.za002launcher.CameraHolderActivity"
        var activity: MainActivity? = null
        try {
            runBlocking {
                prefs.setAutoOpen360OnReverse(true)
                prefs.setAdasEnabled(false)
            }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            shell("pm grant ${context.packageName} android.permission.ACCESS_FINE_LOCATION")
            shell("pm grant ${context.packageName} android.permission.CAMERA")
            shell("pm grant $testPackage android.permission.CAMERA")
            activity = openLauncher()
            shell("am start -W -n $holder")
            waitFor("The other app holds the camera") {
                "Client Package Name: $testPackage" in shell("dumpsys media.camera")
            }

            // A covered activity counts as the top app for about half a second, long enough to win the camera.
            waitFor("The launcher is no longer the top app") {
                shell("dumpsys activity lru").lineSequence().none { " TOP " in it && ":${context.packageName}/" in it }
            }
            sendReverse(true)
            waitFor("R finds the camera taken") { detectGate.source == AdasSource.CAMERA_YIELDED }
            SystemClock.sleep(8_000) // Long enough for the old retry to have backed off to 12 s.
            assertEquals("The full screen view does not cover the holder", 0, visibleFullOverlays())

            free(holder)
            val freed = SystemClock.elapsedRealtime()
            assertRear360()
            val took = SystemClock.elapsedRealtime() - freed
            assertTrue("Rear picture came back in ${took}ms", took < 2_500)
            assertEquals("The view is back once the camera is ours", 1, visibleFullOverlays())
        } finally {
            shell("am start -W -n $holder --ez release true --ez finish true") // Leave nothing for the next test.
            gearSource.setMcuReverse(false)
            instrumentation.runOnMainSync { activity?.finish() }
            context.stopService(Intent(context, ScreenCaptureService::class.java))
            runBlocking {
                prefs.setAutoOpen360OnReverse(before.autoOpen360OnReverse)
                prefs.setAdasEnabled(before.adasEnabled)
            }
        }
    }

    /** As the default Home the launcher replaces an activity that was not started as HOME. */
    private fun openLauncher(): MainActivity {
        instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        var onScreen: MainActivity? = null
        waitFor("The launcher is on screen") {
            instrumentation.runOnMainSync {
                onScreen = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull { !it.isFinishing }
            }
            onScreen != null
        }
        return checkNotNull(onScreen)
    }

    /** Overlay windows of ours that are on screen and fill the display. */
    private fun visibleFullOverlays(): Int = shell("dumpsys window windows").split("Window #").count {
        "ty=APPLICATION_OVERLAY" in it && "package=${context.packageName} " in it.replace("\n", " \n") &&
            "(fillxfill)" in it && "isVisible=true" in it
    }

    private fun setLeftSignal(activity: MainActivity, on: Boolean) {
        val method = MainActivity::class.java.getDeclaredMethod(
            "evaluateTurnSignalOverlay", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        instrumentation.runOnMainSync {
            activity.cameras.lastTelemetryTurnLeft = on
            method.invoke(activity, on, false, false)
        }
    }

    private fun assertCameraCadenceDuringDetectorStall() {
        val done = CountDownLatch(1)
        val gl = context.appEntryPoints().cameraGlEngine()
        ScreenCaptureService.beforeCameraInferenceForTest = {
            ScreenCaptureService.beforeCameraInferenceForTest = null
            val start = SystemClock.elapsedRealtimeNanos()
            val capture = ScreenCaptureService.cameraCapturesForTest
            val drain = ScreenCaptureService.cameraDrainsForTest
            val latch = gl.latchedFrames
            val present = gl.presentedFrames
            SystemClock.sleep(540)
            val captureDelta = ScreenCaptureService.cameraCapturesForTest - capture
            val drainDelta = ScreenCaptureService.cameraDrainsForTest - drain
            val latchDelta = gl.latchedFrames - latch
            val presentDelta = gl.presentedFrames - present
            android.util.Log.i("CameraCadenceTest", "stallNs=${SystemClock.elapsedRealtimeNanos() - start} " +
                "capture=$captureDelta drain=$drainDelta latch=$latchDelta present=$presentDelta")
            cadenceDeltas = listOf(captureDelta, drainDelta, latchDelta, presentDelta)
            done.countDown()
        }
        try {
            assertTrue("Detector reached the 540 ms stall hook", done.await(12, TimeUnit.SECONDS))
            assertTrue("Producer, drain, latch and present continue during the stall: $cadenceDeltas",
                cadenceDeltas.all { it >= 8L })
        } finally {
            ScreenCaptureService.beforeCameraInferenceForTest = null
        }
    }

    private var cadenceDeltas = emptyList<Long>()

    private fun assertRear360() {
        waitFor("Launcher opens fullscreen REAR 360") {
            cameraPreviewBridge.fullScreen360Open && cameraPreviewBridge.fullScreen360Angle == CameraViewAngle.REAR
        }
        val gl = context.appEntryPoints().cameraGlEngine()
        val before = gl.presentedFrames(GlTargetId.FULL360)
        waitFor("Rear preview presents a fresh frame") { gl.presentedFrames(GlTargetId.FULL360) > before }
        assertTrue(gearSource.reversing)
        assertEquals(SideCamOverlay.NONE, cameraPreviewBridge.requestedSideOverlay)
    }

    private fun cameraLive(): Boolean = detectGate.live && detectGate.source == AdasSource.CAMERA

    private fun sendReverse(active: Boolean) {
        context.sendBroadcast(Intent(ACTION_MCU_REVSTATUS).setPackage(context.packageName).putExtra("REVSTATUS", active))
        waitFor("MCU reverse=$active") { gearSource.mcuReversing == active }
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        }

    /** The car's API 29 prints "ResumedActivity:" where newer releases print "topResumedActivity=". */
    private fun foregroundIs(pkg: String): Boolean = shell("dumpsys activity activities")
        .lineSequence().any { "ResumedActivity" in it && "$pkg/" in it }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        do {
            if (condition()) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Timed out: $label; source=${detectGate.source}")
    }
}
