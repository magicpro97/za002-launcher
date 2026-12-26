package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.camera.AFTER_REVERSE_MS
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.DRIVER_IDLE_MS
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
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
