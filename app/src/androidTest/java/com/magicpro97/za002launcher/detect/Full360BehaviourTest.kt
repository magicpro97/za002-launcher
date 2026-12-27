package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.warnLevel
import com.magicpro97.za002launcher.domain.camera.AFTER_REVERSE_MS
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.DRIVER_IDLE_MS
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real touches and gear changes on the 1600x720 camera screens. */
@RunWith(AndroidJUnit4::class)
class Full360BehaviourTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val gear by lazy { context.appEntryPoints().gearSource() }
    private lateinit var activity: MainActivity

    @Before fun open() {
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        for (p in listOf("CAMERA", "ACCESS_FINE_LOCATION")) shell("pm grant ${context.packageName} android.permission.$p")
        instrumentation.runOnMainSync { gear.gear = "D" }
        instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        SystemClock.sleep(3_000)
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().first { !it.isFinishing }
        }
    }

    @After fun close() = instrumentation.runOnMainSync {
        gear.gear = null
        gear.setMcuReverse(false)
        activity.finish()
    }

    @Test fun inReverseOnlyTheCloseButtonWorksAndItLastsUntilTheNextR() {
        reverse(true)
        assertEquals(CameraViewAngle.REAR, shown())
        for ((x, y) in listOf(266 to 60, 60 to 360, 266 to 700, 1000 to 400, 100 to 680, 900 to 680, 1500 to 680)) {
            tap(x, y)
            assertEquals("tap at $x,$y", CameraViewAngle.REAR, shown())
        }
        shell("input tap 1550 46")
        SystemClock.sleep(1_000)
        assertEquals("closed and not opened again by the same R", null, shown())
        reverse(false)
        assertEquals("no front camera after a closed reverse", null, shown())
        reverse(true)
        assertEquals(CameraViewAngle.REAR, shown())
    }

    /** The real camera and detector run; only the close car on the beep's input is made up. */
    @Test fun aClosedReverseKeepsDetectingAndBeepingAndEveryWayIntoThe360BringsItBack() {
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val bus = context.appEntryPoints().detectionBus()
        val host = MainActivity::class.java.getDeclaredField("cameraOverlayHost").apply { isAccessible = true }.get(activity)
        val beepAt = CameraOverlayHost::class.java.getDeclaredField("rearBeepAtMs").apply { isAccessible = true }
        fun freshRear(label: String) {
            val since = SystemClock.elapsedRealtime()
            val end = since + 10_000
            while ((bus.latest?.surround?.rear?.updatedAtMs ?: 0L) <= since) {
                assertTrue(label, SystemClock.elapsedRealtime() < end)
                SystemClock.sleep(50)
            }
        }
        try {
            runBlocking {
                prefs.setAdasAudioAlert(true)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
            }
            reverse(true)
            freshRear("the detector runs with the view open")
            shell("input tap 1550 46")
            SystemClock.sleep(1_500)
            assertEquals(null, shown())
            repeat(3) { freshRear("the detector runs with the view closed") }
            assertEquals("nothing to beep about yet", 0L, beepAt.get(host))
            val now = SystemClock.elapsedRealtime()
            val car = Warning(ObjectClass.CAR, 0.95f, 60f, 30f, 260f, 170f, 2f, warnLevel(2f))
            val rear = evaluateSideRisk(SurroundSide.REAR, listOf(Track(1, car, 0f, 0f, emptyList())), now)
            assertTrue(rear.rearBeep())
            bus.latest = Frame(null, emptyList(), emptyList(), null, 0L, capturedAtMs = now, surround = SurroundSnapshot(rear = rear))
            SystemClock.sleep(300)
            assertTrue("it beeped", beepAt.get(host) as Long >= now)

            for ((name, enter) in listOf<Pair<String, () -> Unit>>(
                "the 360 button of Home" to { shell("input tap 801 639") },
                "the 360 bubble" to { activity.cameras.open360Entry() },
                "a camera on Home" to { activity.cameras.openFullScreen360(CameraViewAngle.LEFT) },
                "the stock app" to { activity.launchStock360AppFullScreen(null) },
            )) {
                if (name.startsWith("the 360 button")) enter() else instrumentation.runOnMainSync(enter)
                SystemClock.sleep(700)
                assertEquals(name, CameraViewAngle.REAR, shown())
                assertEquals(name, Full360Ui(CameraViewAngle.REAR, dock = false), ui())
                freshRear(name)
                shell("input tap 1550 46")
                SystemClock.sleep(700)
                assertEquals("closed again", null, shown())
            }
            reverse(false)
            assertEquals(null, shown())
            assertEquals(false, context.appEntryPoints().cameraPreviewBridge().rearWatch)
        } finally {
            bus.latest = null
            runBlocking {
                prefs.setAdasAudioAlert(before.adasAudioAlert)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
            }
        }
    }

    private fun coverHome() {
        shell("am start -a android.settings.SETTINGS")
        val window = context.appEntryPoints().launcherWindow()
        val end = SystemClock.elapsedRealtime() + 10_000
        while (window.visible) {
            assertTrue("another app is in front", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(100)
        }
        SystemClock.sleep(1_500)
    }

    /** Car, 2026-12-27 01:24:32: R began with another app over Home, the view was closed, and no button was left. */
    @Test fun aClosedReverseOverAnotherAppLeavesAButtonThatBringsItBackAndGoesWithR() {
        val host = MainActivity::class.java.getDeclaredField("cameraOverlayHost").apply { isAccessible = true }.get(activity)
        val field = CameraOverlayHost::class.java.getDeclaredField("reopenButton").apply { isAccessible = true }
        fun button() = field.get(host) as android.view.View?
        coverHome()
        for (round in 1..3) {
            reverse(true)
            SystemClock.sleep(500)
            assertEquals(CameraViewAngle.REAR, shown())
            assertEquals("not over the open view", null, button())
            shell("input tap 1550 46")
            SystemClock.sleep(700)
            assertEquals(null, shown())
            val at = IntArray(2)
            val view = checkNotNull(button()) { "round $round" }
            instrumentation.runOnMainSync { view.getLocationOnScreen(at) }
            if (round == 1) shell("screencap -p /sdcard/Download/reopen-reverse.png")
            shell("input tap ${at[0] + view.width / 2} ${at[1] + view.height / 2}")
            SystemClock.sleep(700)
            assertEquals("the button brings it back", CameraViewAngle.REAR, shown())
            assertEquals(null, button())
            shell("input tap 1550 46")
            SystemClock.sleep(500)
            assertTrue(button() != null)
            reverse(false)
            assertEquals("gone with R", null, button())
            assertEquals(null, shown())
        }
    }

    @Test fun aTurnSignalTakesOverTheFrontCameraAfterReverse() {
        // On since R, caught while the lamp is lit and while it is dark.
        for (lit in listOf(true, false)) {
            reverse(true)
            signal(left = true)
            assertEquals("reverse wins", CameraViewAngle.REAR, shown())
            if (!lit) signal()
            instrumentation.runOnMainSync {
                gear.gear = "D"
                gear.setMcuReverse(false)
            }
            assertEquals("lit=$lit", null, shown())
            assertEquals(SideCamOverlay.LEFT, activity.cameras.currentSideOverlay)
            reverse(true)
            assertEquals("R again", CameraViewAngle.REAR, shown())
            signal()
            SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS)
            reverse(false)
            assertEquals("no signal", CameraViewAngle.FRONT, shown())
            signal(right = true)
            assertEquals("a signal within the five seconds", null, shown())
            assertEquals(SideCamOverlay.RIGHT, activity.cameras.currentSideOverlay)
            signal()
            SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS + 200)
        }
        // Touched, it is the driver's.
        reverse(true)
        reverse(false)
        tap(1000, 300)
        signal(left = true)
        assertEquals(CameraViewAngle.FRONT, shown())
        assertEquals(SideCamOverlay.NONE, activity.cameras.currentSideOverlay)
    }

    @Test fun leavingReverseShowsTheFrontAndReverseAgainTheRear() {
        reverse(true)
        reverse(false)
        assertEquals(CameraViewAngle.FRONT, shown())
        reverse(true)
        assertEquals(CameraViewAngle.REAR, shown())
        SystemClock.sleep(AFTER_REVERSE_MS + 300)
        assertEquals("the old five seconds do not close reverse", CameraViewAngle.REAR, shown())
        reverse(false)
        SystemClock.sleep(AFTER_REVERSE_MS - 1_000)
        assertEquals(CameraViewAngle.FRONT, shown())
        SystemClock.sleep(1_200)
        assertEquals(null, shown())
        reverse(true)
        reverse(false)
        shell("input tap 1550 46")
        SystemClock.sleep(300)
        assertEquals("the close button", null, shown())
    }

    @Test fun theDriversScreenFollowsTapsAndClosesAfterFifteenSeconds() {
        instrumentation.runOnMainSync { activity.cameras.open360Entry() }
        SystemClock.sleep(500)
        assertEquals(CameraViewAngle.FRONT, shown())
        for ((point, angle) in listOf(
            (266 to 440) to CameraViewAngle.REAR, (235 to 360) to CameraViewAngle.LEFT,
            (297 to 360) to CameraViewAngle.RIGHT, (266 to 275) to CameraViewAngle.FRONT,
        )) {
            tap(point.first, point.second)
            assertEquals(angle, shown())
        }
        tap(300, 680)
        assertEquals("the bar", CameraViewAngle.REAR, shown())
        val touched = SystemClock.elapsedRealtime()
        SystemClock.sleep(DRIVER_IDLE_MS - 2_000)
        assertEquals(CameraViewAngle.REAR, shown())
        SystemClock.sleep(3_000)
        assertEquals("idle for ${SystemClock.elapsedRealtime() - touched} ms", null, shown())
    }

    @Test fun twoTapsOpenOneCameraAndTheButtonsComeBackAfterTheyHide() {
        instrumentation.runOnMainSync { activity.cameras.open360Entry() }
        SystemClock.sleep(500)
        doubleTap(1000f, 300f)
        assertEquals(Full360Ui(CameraViewAngle.FRONT, Full360View.SINGLE), ui())
        doubleTap(1000f, 300f)
        assertEquals(Full360Ui(CameraViewAngle.FRONT), ui())
        doubleTap(60f, 400f)
        assertEquals(Full360Ui(CameraViewAngle.LEFT, Full360View.SINGLE), ui())
        SystemClock.sleep(DOCK_IDLE_MS + 300)
        assertEquals(false, ui().dock)
        tap(1000, 680)
        assertEquals("a tap only brings the buttons back", Full360Ui(CameraViewAngle.LEFT, Full360View.SINGLE), ui())
        reverse(true)
        assertEquals(Full360Ui(CameraViewAngle.REAR, dock = false), ui())
    }

    @Test fun theTurnSignalScreenClosesForTheWholeTurnAndSwitchesSideAtOnce() {
        signal(left = true)
        assertEquals(SideCamOverlay.LEFT, activity.cameras.currentSideOverlay)
        signal(right = true)
        assertEquals(SideCamOverlay.RIGHT, activity.cameras.currentSideOverlay)
        shell("input tap 990 46")
        SystemClock.sleep(300)
        repeat(4) {
            signal(right = it % 2 == 0)
            assertEquals("closed for this turn", SideCamOverlay.NONE, activity.cameras.currentSideOverlay)
            SystemClock.sleep(400)
        }
        signal(left = true)
        assertEquals("the other side is another turn", SideCamOverlay.LEFT, activity.cameras.currentSideOverlay)
        reverse(true)
        assertEquals("reverse wins", CameraViewAngle.REAR, shown())
        assertEquals(SideCamOverlay.NONE, activity.cameras.currentSideOverlay)
    }

    /** Drawing Home under a camera window took pictures away from the camera. Nobody sees it, and it must come back. */
    @Test fun homeStandsStillUnderACameraWindowAndComesBackAtOnce() {
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val engine = context.appEntryPoints().cameraGlEngine()
        val covered = context.appEntryPoints().cameraPreviewBridge().homeCovered
        fun pictures(): Long {
            val before = engine.presentedFrames(GlTargetId.HOME_AR)
            SystemClock.sleep(1_000)
            return engine.presentedFrames(GlTargetId.HOME_AR) - before
        }
        try {
            runBlocking {
                prefs.setAdasEnabled(true)
                prefs.setAdasViewMode(AdasViewMode.AR)
            }
            SystemClock.sleep(2_500)
            assertTrue("Home shows its camera", pictures() > 0)
            for (round in 1..3) {
                signal(left = true)
                SystemClock.sleep(700)
                assertTrue(covered.value)
                assertEquals("round $round", 0L, pictures())
                signal()
                SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS + 200)
                assertEquals(SideCamOverlay.NONE, activity.cameras.currentSideOverlay)
                assertEquals(false, covered.value)
                assertTrue("round $round", pictures() > 0)
            }
            reverse(true)
            SystemClock.sleep(500)
            assertTrue(covered.value)
            shell("input tap 1550 46")
            SystemClock.sleep(500)
            assertEquals("closed in R", false, covered.value)
        } finally {
            runBlocking {
                prefs.setAdasEnabled(before.adasEnabled)
                prefs.setAdasViewMode(before.adasViewMode)
            }
        }
    }

    /** Behind another app only a camera screen wants the camera, so a hidden one between two of them closed it. */
    @Test fun goingFromOneCameraScreenToTheNextKeepsTheCamera() {
        val bridge = context.appEntryPoints().cameraPreviewBridge()
        val window = context.appEntryPoints().launcherWindow()
        shell("am start -a android.settings.SETTINGS")
        val end = SystemClock.elapsedRealtime() + 10_000
        while (window.visible) {
            assertTrue("another app is in front", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(100)
        }
        signal(left = true)
        SystemClock.sleep(1_500)
        val real = checkNotNull(bridge.reconcileCamera)
        val asked = mutableListOf<CameraDemand>()
        instrumentation.runOnMainSync { bridge.reconcileCamera = { asked += it; real(it) } }
        try {
            reverse(true)
            assertEquals("signal to R", CameraViewAngle.REAR, shown())
            signal()
            SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS + 200)
            reverse(false)
            assertEquals("R to front", CameraViewAngle.FRONT, shown())
            signal(right = true)
            assertEquals("front to signal", SideCamOverlay.RIGHT, activity.cameras.currentSideOverlay)
            instrumentation.runOnMainSync { activity.cameras.openFullScreen360(CameraViewAngle.ALL_4) }
            instrumentation.runOnMainSync { activity.cameras.closeFullScreen360() }
            assertEquals("360 to signal", SideCamOverlay.RIGHT, activity.cameras.currentSideOverlay)
            assertEquals("the camera was wanted all along", emptyList<CameraDemand>(), asked.filter { it == CameraDemand.Idle })
            assertTrue(asked.isNotEmpty())
            signal()
            SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS + 200)
            assertEquals(SideCamOverlay.NONE, activity.cameras.currentSideOverlay)
            assertEquals("nothing to show any more", CameraDemand.Idle, asked.last())
        } finally {
            instrumentation.runOnMainSync { bridge.reconcileCamera = real }
        }
    }

    /** The view keeps its state private; the test reads what it is about to draw. */
    private fun ui(): Full360Ui {
        var ui: Full360Ui? = null
        instrumentation.runOnMainSync {
            val host = MainActivity::class.java.getDeclaredField("cameraOverlayHost").apply { isAccessible = true }.get(activity)
            val view = CameraOverlayHost::class.java.getDeclaredField("full360View").apply { isAccessible = true }.get(host)
            ui = FullScreen360OverlayView::class.java.getDeclaredField("ui").apply { isAccessible = true }.get(view) as Full360Ui
        }
        return checkNotNull(ui)
    }

    private fun shown(): CameraViewAngle? {
        var angle: CameraViewAngle? = null
        instrumentation.runOnMainSync { angle = activity.cameras.fullScreen360Angle.takeIf { activity.cameras.fullScreen360Open } }
        return angle
    }

    private fun reverse(on: Boolean) {
        instrumentation.runOnMainSync {
            gear.gear = if (on) "R" else "D"
            gear.setMcuReverse(on)
        }
        SystemClock.sleep(200)
    }

    private fun signal(left: Boolean = false, right: Boolean = false) = instrumentation.runOnMainSync {
        activity.cameras.lastTelemetryTurnLeft = left
        activity.cameras.lastTelemetryTurnRight = right
        activity.cameras.evaluateTurnSignalOverlay(left, right, false)
    }

    private fun tap(x: Int, y: Int) {
        shell("input tap $x $y")
        SystemClock.sleep(DOUBLE_TAP_MS + 100)
    }

    /** `input tap` twice is slower than a double tap on a loaded emulator, so the events are sent directly. */
    private fun doubleTap(x: Float, y: Float) {
        repeat(2) {
            val down = SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                assertTrue(instrumentation.uiAutomation.injectInputEvent(event, false))
                event.recycle()
            }
            SystemClock.sleep(80)
        }
        SystemClock.sleep(DOUBLE_TAP_MS + 100)
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        }
}
