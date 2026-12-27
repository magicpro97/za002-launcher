package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.camera.CameraCoordinator
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The way from an alert to the driver, on Home and with another app over it. The alerts themselves are made up. */
@RunWith(AndroidJUnit4::class)
class AlertWindowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.appEntryPoints()
    private lateinit var activity: MainActivity
    private var adasWasOn = false

    @Before fun open() {
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        shell("pm grant ${context.packageName} android.permission.CAMERA")
        runBlocking {
            DefaultCarPrefsRepository(context).run {
                adasWasOn = isAdasEnabled()
                setAdasEnabled(true)
                setAdasAudioAlert(true)
                setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
            }
        }
        instrumentation.runOnMainSync { app.gearSource().gear = "D" }
        instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        SystemClock.sleep(4_000)
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().first { !it.isFinishing }
        }
    }

    @After fun close() {
        instrumentation.runOnMainSync {
            app.gearSource().gear = null
            activity.finish()
        }
        runBlocking { DefaultCarPrefsRepository(context).setAdasEnabled(adasWasOn) }
    }

    @Test fun drivingWithAnotherAppInFrontKeepsAnalysingAndTheAlertsReachTheDriver() {
        shell("am start -a android.settings.SETTINGS")
        waitFor("another app is in front") { !app.launcherWindow().visible }
        SystemClock.sleep(1_500)
        assertEquals(CameraDemand.FullAdas, app.cameraPreviewBridge().cameraDemand)
        val since = SystemClock.elapsedRealtime()
        waitFor("the detector runs behind the app") { (app.detectionBus().latest?.capturedAtMs ?: 0L) > since }

        beside(SurroundSide.LEFT, "ĐIỂM MÙ TRÁI · 3m", "side-over-app")
        app.detectionBus().latest = null
        waitFor("it goes when the danger has gone") { banner() == null }
        lead("lead-over-app")

        // Parked, the camera is given back to whatever is in front.
        instrumentation.runOnMainSync { app.gearSource().gear = "P" }
        waitFor("released in P") { app.cameraPreviewBridge().cameraDemand == CameraDemand.Idle }
    }

    @Test fun onHomeTheSideAlertIsHomesOwnBannerAndTheLeadReminderIsAWindow() {
        // The real detector keeps publishing what the emulator's camera shows; stay ahead of it.
        val push = kotlin.concurrent.fixedRateTimer(period = 60) { app.detectionBus().latest = sideFrame(SurroundSide.LEFT) }
        SystemClock.sleep(3_000)
        shell("screencap -p /sdcard/Download/side-on-home.png")
        push.cancel()
        assertEquals("Home draws it itself", null, banner())
        app.detectionBus().latest = null
        lead("lead-on-home")
    }

    @Test fun theSettingsHaveTheSwitchAndASoundTest() {
        val usb = app.usbFrameRouter().Session()
        val parked = standing.copy(gear = "P", parkingBrake = true)
        val feed = kotlin.concurrent.fixedRateTimer(period = 100) {
            instrumentation.runOnMainSync { usb.accept(parked, 0, 0, SystemClock.elapsedRealtime()) {} }
        }
        try {
            SystemClock.sleep(1_500)
            shell("input tap 48 82")
            SystemClock.sleep(2_500)
            var node = find("Nhắc khi xe trước đã đi")
            repeat(8) {
                if (node != null) return@repeat
                shell("input swipe 1100 600 1100 450 400")
                SystemClock.sleep(900)
                node = find("Nhắc khi xe trước đã đi")
            }
            shell("screencap -p /sdcard/Download/settings.png")
            assertTrue("the switch", node != null)
            val tally = app.alertSounds()
            val test = android.graphics.Rect().also { checkNotNull(find("Thử tiếng")).getBoundsInScreen(it) }
            shell("input tap ${test.centerX()} ${test.centerY()}")
            waitFor("a tone sounds") {
                AlertSounds::class.java.getDeclaredField("tone").apply { isAccessible = true }.get(tally) != null
            }
            waitFor("and is released") {
                AlertSounds::class.java.getDeclaredField("tone").apply { isAccessible = true }.get(tally) == null
            }
        } finally {
            feed.cancel()
            instrumentation.runOnMainSync { usb.clear() }
        }
    }

    private fun find(text: String): android.view.accessibility.AccessibilityNodeInfo? =
        instrumentation.uiAutomation.rootInActiveWindow?.let { find(it, text) }

    private fun find(node: android.view.accessibility.AccessibilityNodeInfo, text: String): android.view.accessibility.AccessibilityNodeInfo? {
        if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString()?.contains(text) == true)) return node
        return (0 until node.childCount).firstNotNullOfOrNull { i -> node.getChild(i)?.let { find(it, text) } }
    }

    private fun lead(picture: String) {
        val stop = SystemClock.elapsedRealtime() + 2_000
        var seen = false
        app.detectionBus().leadLeftAtMs.value = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() < stop && !seen) {
            if (app.detectionBus().leadLeftAtMs.value == 0L) app.detectionBus().leadLeftAtMs.value = SystemClock.elapsedRealtime()
            app.adasInputs().updateLaneDriving(standing, SystemClock.elapsedRealtime())
            seen = banner() == "Xe trước đã đi"
            SystemClock.sleep(50)
        }
        assertTrue("reminder shown", seen)
        app.adasInputs().updateLaneDriving(standing, SystemClock.elapsedRealtime())
        shell("screencap -p /sdcard/Download/$picture.png")
        app.adasInputs().updateLaneDriving(standing.copy(speedKmh = 6), SystemClock.elapsedRealtime())
        waitFor("rolling off takes it away") { banner() == null }
    }

    private fun beside(side: SurroundSide, text: String, picture: String) {
        val stop = SystemClock.elapsedRealtime() + 4_000
        var seen = false
        while (SystemClock.elapsedRealtime() < stop && !seen) {
            app.detectionBus().latest = sideFrame(side)
            SystemClock.sleep(60)
            seen = banner() == text
        }
        assertTrue("side alert shown: ${banner()}", seen)
        shell("screencap -p /sdcard/Download/$picture.png")
    }

    private fun sideFrame(side: SurroundSide): Frame {
        val now = SystemClock.elapsedRealtime()
        val car = Warning(ObjectClass.CAR, .7f, 100f, 10f, 190f, 60f, 3f, WarnLevel.ORANGE)
        val risk = evaluateSideRisk(side, listOf(Track(1, car, 0f, 0f, listOf(car))), now)
        val none = SurroundSnapshot()
        return Frame(null, emptyList(), emptyList(), null, 0L, capturedAtMs = now,
            surround = buildSurroundSnapshot(none.front, risk, none.right, none.rear))
    }

    private val standing = com.magicpro97.za002launcher.domain.Vf3CanFrame(
        speedKmh = 0, gear = "D", parkingBrake = false, doorMask = 0, trunkOpen = false, seatbeltWarn = false,
        climateFlow = null, fanLevel = null, acOn = false, ready = true, eco = false, batteryPercent = null, rangeKm = null,
        powerPercent = null, turnLeft = false, turnRight = false, hazard = false, highBeam = false, lowBeam = false, fogLight = false,
    )

    private fun banner(): String? {
        var text: String? = null
        instrumentation.runOnMainSync {
            val host = CameraCoordinator::class.java.getDeclaredField("alerts").apply { isAccessible = true }.get(activity.cameras)
            text = (AdasAlertHost::class.java.getDeclaredField("banner").apply { isAccessible = true }.get(host) as TextView?)
                ?.takeIf { it.isAttachedToWindow }?.text?.toString()
        }
        return text
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 12_000
        while (!condition()) {
            assertTrue(what, SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(50)
        }
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        }
}
