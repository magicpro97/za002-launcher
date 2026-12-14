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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StockReverseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun stockOwnsRepeatedReverseWithLegacyPreferenceAndAnotherAppInFront() {
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        try {
            runBlocking {
                prefs.setReplaceStock360Enabled(true) // Old installs explicitly saved this value.
                prefs.setAdasEnabled(true)
            }
            LiveCanBus.gear = "P"
            sendReverse(true) // R already present before launcher Activity starts.
            val activity = instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            instrumentation.waitForIdleSync()
            assertYielded()

            sendReverse(false)
            waitFor("Camera2 starts after initial R exits") { DetectGate.source == AdasSource.CAMERA }
            LiveCanBus.gear = "R" // USB alone must also yield.
            waitFor("USB R releases Camera2") { DetectGate.source == AdasSource.CAMERA_YIELDED }
            assertYielded()

            LiveCanBus.gear = "D"
            waitFor("D resumes Camera2") { DetectGate.source == AdasSource.CAMERA }
            val settings = "com.android.settings"
            shell("am start -W -a android.settings.SETTINGS")
            waitFor("Settings is foreground") { foregroundIs(settings) }
            sendReverse(true) // MCU R must override the still-D USB packet.
            waitFor("MCU R releases Camera2 behind Settings") { DetectGate.source == AdasSource.CAMERA_YIELDED }
            BootHomeGuard.onBootBroadcast(context, "stock-reverse-instrumentation")
            SystemClock.sleep(4_500) // Cross the existing boot fallback deadline while still in R.
            assertTrue("Launcher must not steal foreground during R", foregroundIs(settings))
            assertYielded()
            BootHomeGuard.onUserOpenedApp() // End the synthetic boot window before resuming.

            sendReverse(false)
            waitFor("second R exit resumes Camera2") { DetectGate.source == AdasSource.CAMERA }
            assertTrue("Camera recovery does not take foreground", foregroundIs(settings))
            assertTrue(runBlocking { prefs.preferences.first().replaceStock360Enabled })
            instrumentation.runOnMainSync { activity.finish() }
        } finally {
            BootHomeGuard.onUserOpenedApp()
            LiveCanBus.gear = null
            LiveCanBus.setMcuReverse(false)
            context.stopService(Intent(context, ScreenCaptureService::class.java))
            runBlocking {
                prefs.setAdasEnabled(before.adasEnabled)
                prefs.setReplaceStock360Enabled(before.replaceStock360Enabled)
            }
        }
    }

    private fun assertYielded() {
        assertTrue(LiveCanBus.reversing)
        assertFalse(CameraPreviewBridge.fullScreen360Open)
        assertTrue(CameraPreviewBridge.requestedSideOverlay == SideCamOverlay.NONE)
        assertFalse(DetectGate.launcherHoldingCamera0)
        assertFalse(DetectGate.live && DetectGate.source == AdasSource.CAMERA)
    }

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
