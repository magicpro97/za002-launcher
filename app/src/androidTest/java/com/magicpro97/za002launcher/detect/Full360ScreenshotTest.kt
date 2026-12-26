package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.SteeringPacket
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import com.magicpro97.za002launcher.data.NightMode
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.warnLevel
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Pictures of the camera screens to lay next to the approved drawings. Pass `-e mosaic <file>` with a real
 * 1280x720 four-camera frame, readable by the launcher, and `-e out <folder>`.
 */
@RunWith(AndroidJUnit4::class)
class Full360ScreenshotTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val bridge by lazy { context.appEntryPoints().cameraPreviewBridge() }
    private val gear by lazy { context.appEntryPoints().gearSource() }
    private val gate by lazy { context.appEntryPoints().detectGate() }
    private val bus by lazy { context.appEntryPoints().detectionBus() }
    private val engine by lazy { context.appEntryPoints().cameraGlEngine() }
    private lateinit var out: String
    private lateinit var activity: MainActivity

    @Test
    fun captureTheApprovedScreens() {
        val mosaic = InstrumentationRegistry.getArguments().getString("mosaic")
        assumeTrue(mosaic != null)
        out = checkNotNull(InstrumentationRegistry.getArguments().getString("out"))
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val frame = checkNotNull(BitmapFactory.decodeFile(File(mosaic!!).path))
        val map = CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 0, 270, 90)) // As saved on the car.
        shell("mkdir -p $out")
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        for (p in listOf("CAMERA", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION")) {
            shell("pm grant ${context.packageName} android.permission.$p")
        }
        try {
            runBlocking {
                prefs.setAdasEnabled(false)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
                prefs.setTurnSignalCamEnabled(true)
                prefs.setAutoOpen360OnReverse(true)
                prefs.resetQuadTileCalibrations()
                for (angle in CameraMap.angles) prefs.setCameraSlot(angle, map.slot(angle).quadrant, map.slot(angle).rotationDeg)
            }
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            SystemClock.sleep(3_000)
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().first { !it.isFinishing }
            }
            runBlocking { withTimeout(5_000) { bridge.quadConfigFlow.first { it.cameraMap == map } } }
            instrumentation.runOnMainSync { context.stopService(Intent(context, ScreenCaptureService::class.java)) }
            SystemClock.sleep(1_000)
            // The still frame is the only input: keep Camera2 away from the shared engine.
            instrumentation.runOnMainSync { bridge.reconcileCamera = {} }
            for (mode in listOf(NightMode.DAY, NightMode.NIGHT)) {
                runBlocking { prefs.setNightMode(mode) }
                shell("cmd uimode night ${if (mode == NightMode.NIGHT) "yes" else "no"}")
                SystemClock.sleep(1_500)
                captureAll(if (mode == NightMode.NIGHT) "toi" else "sang") {
                    engine.setCameraYielded(false)
                    engine.setScreenOff(false)
                    engine.setCameraStreaming(false)
                    gate.source = AdasSource.CAMERA
                    assertTrue(engine.uploadFallbackMosaic(frame))
                }
            }
        } finally {
            reverse(false)
            shell("cmd uimode night no")
            bus.latest = null
            instrumentation.runOnMainSync {
                gear.gear = null
                activity.finish()
                bridge.reconcileCamera = null
            }
            runBlocking {
                prefs.setAdasEnabled(before.adasEnabled)
                prefs.setNightMode(before.nightMode)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
                prefs.setTurnSignalCamEnabled(before.turnSignalCamEnabled)
                prefs.setAutoOpen360OnReverse(before.autoOpen360OnReverse)
                prefs.resetCameraMap(sidesOnly = false)
            }
            frame.recycle()
        }
    }

    private fun captureAll(theme: String, feed: () -> Unit) {
        fun shot(name: String) {
            repeat(2) { // A picture that has just been opened waits for its second frame.
                feed()
                SystemClock.sleep(500)
            }
            shell("screencap -p $out/$name-$theme.png")
        }
        instrumentation.runOnMainSync { activity.cameras.open360Entry() }
        shot("360")
        tap(1500, 680)
        shot("360-them")
        tap(500 + 400, 680)
        shot("360-banh-xe")
        tap(1300, 680)
        shot("360-hai-ben")
        tap(1100, 680)
        shot("360-1-camera")
        tap(1100, 680)
        tap(300, 680)
        shot("360-sau")
        instrumentation.runOnMainSync { activity.cameras.closeFullScreen360() }

        reverse(true)
        instrumentation.runOnMainSync {
            val packet = checkNotNull(SteeringPacket.parse("""{"angle":-140,"speed":0}"""))
            bridge.verifiedReverseSteering.accept(packet, SystemClock.elapsedRealtime())
        }
        val now = SystemClock.elapsedRealtime()
        val box = Warning(ObjectClass.CAR, 0.95f, 136f, 22f, 195f, 63f, 2f, warnLevel(2f))
        bus.latest = Frame(
            null, emptyList(), emptyList(), null, 0L, capturedAtMs = now,
            surround = SurroundSnapshot(
                rear = evaluateSideRisk(SurroundSide.REAR, listOf(Track(1, box, 0f, 0f, emptyList())), now),
            ),
        )
        shot("R")
        bus.latest = null
        reverse(false)
        shot("roi-R")
        SystemClock.sleep(6_000)
        for ((left, name) in listOf(true to "xi-nhan-trai", false to "xi-nhan-phai")) {
            signal(left, !left)
            shot(name)
        }
        signal(left = true, right = false)
        val near = Warning(ObjectClass.CAR, 0.95f, 20f, 60f, 140f, 120f, 2f, warnLevel(2f))
        bus.latest = Frame(
            null, emptyList(), emptyList(), null, 0L,
            surround = SurroundSnapshot(
                left = evaluateSideRisk(SurroundSide.LEFT, listOf(Track(1, near, 0f, 0f, emptyList())), SystemClock.elapsedRealtime()),
            ),
        )
        shot("xi-nhan-trai-diem-mu")
        bus.latest = null
        signal(left = false, right = false)
        SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS + 300)
    }

    private fun reverse(on: Boolean) = instrumentation.runOnMainSync {
        gear.gear = if (on) "R" else "D"
        gear.setMcuReverse(on)
    }

    private fun signal(left: Boolean, right: Boolean) = instrumentation.runOnMainSync {
        activity.cameras.lastTelemetryTurnLeft = left
        activity.cameras.lastTelemetryTurnRight = right
        activity.cameras.evaluateTurnSignalOverlay(left, right, false)
    }

    private fun tap(x: Int, y: Int) {
        shell("input tap $x $y")
        SystemClock.sleep(500) // Longer than a double tap.
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        }
}
