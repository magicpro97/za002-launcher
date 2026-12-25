package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.magicpro97.za002launcher.CarSignals
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.Vf3UsbCan
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.ui.HomeViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real USB frames through the reader's own decoder, up to the side camera the driver sees. */
@RunWith(AndroidJUnit4::class)
class TurnSignalCameraTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var usb: Any
    private val emit = Vf3UsbCan::class.java
        .getDeclaredMethod("emitDecoded", ByteArray::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }

    @Before fun open() {
        instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        SystemClock.sleep(3_000)
        instrumentation.runOnMainSync {
            // As the default Home the launcher replaces an activity that was not started as HOME.
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().single()
            val car = HomeViewModel::class.java.getDeclaredField("carSignals").apply { isAccessible = true }
                .get(ViewModelProvider(activity)[HomeViewModel::class.java])
            usb = CarSignals::class.java.getDeclaredField("usbCan").apply { isAccessible = true }.get(car)!!
        }
        send(OFF); send(OFF)
        SystemClock.sleep(300)
    }

    @After fun close() = instrumentation.runOnMainSync { activity.finish() }

    /** On and off are both delivered while the main thread is busy, so nobody can look in between. */
    @Test fun aBlinkTooShortForTheMainThreadStillOpensTheSideCamera() {
        for ((signal, side) in listOf(LEFT to SideCamOverlay.LEFT, RIGHT to SideCamOverlay.RIGHT)) {
            instrumentation.runOnMainSync { Thread { send(signal); send(OFF) }.run { start(); join() } }
            SystemClock.sleep(400)
            assertEquals("short blink", side, side())
            SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS)
            assertEquals("closes after the hold", SideCamOverlay.NONE, side())
        }
    }

    @Test fun aNormalTurnStaysOpenThroughTheRelayBlinkAndSwitchesSideAtOnce() {
        for ((signal, side) in listOf(LEFT to SideCamOverlay.LEFT, RIGHT to SideCamOverlay.RIGHT)) {
            repeat(3) {
                for (bits in listOf(signal, OFF)) repeat(8) {
                    send(bits)
                    SystemClock.sleep(50)
                    if (it > 1) assertEquals(side, side())
                }
            }
        }
        SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS)
        assertEquals(SideCamOverlay.NONE, side())
    }

    @Test fun hazardClosesTheSideCameraAndOpensTheFullView() {
        send(LEFT)
        SystemClock.sleep(300)
        assertEquals(SideCamOverlay.LEFT, side())
        send(HAZARD)
        SystemClock.sleep(300)
        assertEquals(SideCamOverlay.NONE, side())
        assertEquals(true, activity.cameras.fullScreen360Open)
        send(OFF)
        SystemClock.sleep(TURN_SIGNAL_CAMERA_HOLD_MS + 300)
        assertEquals(false, activity.cameras.fullScreen360Open)
        assertEquals(SideCamOverlay.NONE, side())
    }

    private fun side(): SideCamOverlay {
        var side = SideCamOverlay.NONE
        instrumentation.runOnMainSync { side = activity.cameras.currentSideOverlay }
        return side
    }

    private fun send(signals: Int) {
        val frame = ByteArray(20)
        byteArrayOf(0x2e, 3, 0x10).copyInto(frame)
        frame[3] = (3 shl 4).toByte() // D
        frame[4] = signals.toByte()
        frame[9] = 0x80.toByte() // parking brake released
        frame[19] = (0xec - (3..18).sumOf { frame[it].toInt() and 0xff }).toByte()
        emit.invoke(usb, frame, frame.size)
    }

    private companion object {
        const val OFF = 0
        const val LEFT = 1
        const val RIGHT = 2
        const val HAZARD = 7
    }
}
