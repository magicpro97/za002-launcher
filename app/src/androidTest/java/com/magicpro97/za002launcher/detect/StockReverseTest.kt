package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.ACTION_MCU_REVSTATUS
import com.magicpro97.za002launcher.BootHomeGuard
import com.magicpro97.za002launcher.LiveCanBus
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StockReverseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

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
            }
            LiveCanBus.gear = "P"
            sendReverse(true) // R already present before launcher Activity starts.
            activity = instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ) as MainActivity
            assertRear360()

            sendReverse(false)
            waitFor("Initial R exit closes 360 and starts Camera2") {
                !CameraPreviewBridge.fullScreen360Open && cameraLive()
            }
            val heldCamera0 = DetectGate.launcherHoldingCamera0
            LiveCanBus.gear = "R" // USB alone must also open the launcher REAR view.
            assertRear360()
            assertTrue("USB R keeps the running Camera2 pipeline", cameraLive())
            assertEquals("USB R preserves Camera0 ownership", heldCamera0, DetectGate.launcherHoldingCamera0)

            LiveCanBus.gear = "D"
            waitFor("D closes auto-opened 360 and keeps Camera2 live") {
                !CameraPreviewBridge.fullScreen360Open && cameraLive()
            }
            val settings = "com.android.settings"
            shell("am start -W -a android.settings.SETTINGS")
            waitFor("Settings is foreground") { foregroundIs(settings) }
            sendReverse(true) // MCU R must override the still-D USB packet.
            assertRear360()
            BootHomeGuard.onBootBroadcast(context, "stock-reverse-instrumentation")
            SystemClock.sleep(4_500) // Cross the existing boot fallback deadline while still in R.
            assertTrue("Boot fallback leaves Settings in front during R", foregroundIs(settings))
            assertRear360()
            BootHomeGuard.onUserOpenedApp() // End the synthetic boot window before resuming.

            sendReverse(false)
            waitFor("MCU R exit closes 360 and leaves Camera2 live") {
                !CameraPreviewBridge.fullScreen360Open && cameraLive()
            }
            assertTrue("Camera recovery does not take foreground", foregroundIs(settings))
            assertTrue(runBlocking { prefs.preferences.first().replaceStock360Enabled })
        } finally {
            instrumentation.runOnMainSync { activity?.finish() }
            BootHomeGuard.onUserOpenedApp()
            LiveCanBus.gear = null
            LiveCanBus.setMcuReverse(false)
            context.stopService(Intent(context, ScreenCaptureService::class.java))
            runBlocking {
                prefs.setAdasEnabled(before.adasEnabled)
                prefs.setReplaceStock360Enabled(before.replaceStock360Enabled)
                prefs.setAutoOpen360OnReverse(before.autoOpen360OnReverse)
                prefs.setAutoOpen360OnHazard(before.autoOpen360OnHazard)
            }
        }
    }

    private fun assertRear360() {
        waitFor("Launcher opens fullscreen REAR 360") {
            CameraPreviewBridge.fullScreen360Open && CameraPreviewBridge.fullScreen360Angle == CameraViewAngle.REAR
        }
        assertTrue(LiveCanBus.reversing)
        assertEquals(SideCamOverlay.NONE, CameraPreviewBridge.requestedSideOverlay)
    }

    private fun cameraLive(): Boolean = DetectGate.live && DetectGate.source == AdasSource.CAMERA

    private fun sendReverse(active: Boolean) {
        context.sendBroadcast(Intent(ACTION_MCU_REVSTATUS).setPackage(context.packageName).putExtra("REVSTATUS", active))
        waitFor("MCU reverse=$active") { LiveCanBus.mcuReversing == active }
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        }

    private fun foregroundIs(pkg: String): Boolean = shell("dumpsys activity activities")
        .lineSequence().any { "topResumedActivity=" in it && "$pkg/" in it }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        do {
            if (condition()) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Timed out: $label; source=${DetectGate.source}")
    }
}
