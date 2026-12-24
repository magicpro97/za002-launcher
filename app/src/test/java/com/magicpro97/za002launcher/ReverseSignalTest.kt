package com.magicpro97.za002launcher

import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows

/** The signal that opens the reverse camera: every way in, every way out, and who wins. */
class ReverseSignalTest {
    private val lines = mutableListOf<String>()
    private val bus = TestBus { lines += it }
    private val car = CarSignalsHarness().also { bus.gears.listenForReverse(it.context) }
    private val receiver = car.receivers.single()
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    private val seen = mutableListOf<Boolean>()

    @After fun tearDown() {
        scope.cancel()
        car.close()
    }

    private fun activityStarts() { scope.launch { bus.reverseChanges.collect { seen += it } } }

    private fun revstatus(vararg extras: Pair<String, Any?>, action: String = "android.mcu.device.action.REVSTATUS") =
        receiver.onReceive(car.context, Intent(action).withExtras(Bundle().apply { extras.forEach { (k, v) -> put(k, v) } }))

    private fun probes() = lines.filter { it.startsWith("mcu rev") }

    @Test fun everyToggleArrivesInOrderBeforeOnReceiveReturns() {
        activityStarts()
        repeat(500) { i ->
            revstatus("REVSTATUS" to (i % 2 == 0))
            assertEquals(i % 2 == 0, bus.reversing)
        }
        assertEquals(listOf(false) + List(500) { it % 2 == 0 }, seen)
        assertEquals(List(500) { "mcu rev=${it % 2 == 0}" }, probes())
    }

    @Test fun repeatsAreLoggedButChangeNothing() {
        activityStarts()
        repeat(3) { revstatus("REVSTATUS" to true) }
        repeat(2) { revstatus("REVSTATUS" to false) }
        assertEquals(listOf(false, true, false), seen)
        assertEquals(5, probes().size)
    }

    @Test fun aMalformedBroadcastKeepsTheCurrentState() {
        revstatus("REVSTATUS" to true)
        revstatus()
        revstatus("REVSTATUS" to false, action = "android.mcu.device.action.PARKING")
        assertTrue(bus.reversing)
        revstatus("REVSTATUS" to 0)
        assertTrue("an int extra is not read as a boolean", bus.reversing)
        assertEquals(listOf("mcu rev=true", "mcu rev=true"), probes())
        revstatus("REVSTATUS" to false)
        assertFalse(bus.reversing)
    }

    /** MainActivity closes the 360 view from what the ViewModel derived, so that has to be up to date first. */
    @Test fun whoeverHearsAChangeFindsTheDerivedGearAlreadyUpdated() {
        val raw = combine(bus.reverseChanges, MutableStateFlow("D")) { reversing, gear -> if (reversing) "R" else gear }
        val telemetry = combine(raw, MutableStateFlow(0)) { gear, _ -> gear }.stateIn(scope, SharingStarted.Eagerly, "-")
        val read = mutableListOf<String>()
        scope.launch { bus.reverseChanges.collect { read += telemetry.value } }
        repeat(2) {
            revstatus("REVSTATUS" to true)
            revstatus("REVSTATUS" to false)
        }
        assertEquals(listOf("D", "R", "D", "R", "D"), read)
    }

    @Test fun aReverseBeforeAnyActivityIsWaitingForIt() {
        revstatus("REVSTATUS" to true)
        activityStarts()
        assertEquals("the camera opens as soon as someone listens", listOf(true), seen)
        scope.launch { bus.reverseChanges.collect { seen += it } }
        assertEquals("a second Activity sees it too", listOf(true, true), seen)
    }

    @Test fun aRefusedRegistrationStillStopsTheApp() {
        for (failure in listOf(SecurityException("no"), IllegalArgumentException("bad"), IllegalStateException("x"))) {
            CarSignalsHarness().use { other ->
                other.registerResult = { throw failure }
                assertSame(failure, assertThrows(failure.javaClass) { TestBus().gears.listenForReverse(other.context) })
            }
        }
    }

    @Test fun whoWins() {
        val gears = listOf(null, "R", "D", "P", "N")
        for (mcu in listOf(false, true)) for (usb in gears) for (mirror in gears) {
            revstatus("REVSTATUS" to mcu)
            bus.gear = usb
            bus.setMirroredGear(mirror)
            val expected = mcu || usb == "R" || (usb == null && mirror == "R")
            assertEquals("mcu=$mcu usb=$usb settings=$mirror", expected, bus.reversing)
        }
    }

    @Test fun theLogNamesWhoDecidedTheGear() {
        bus.setMirroredGear("D")
        bus.gear = "D"
        bus.gear = "P"
        bus.gear = "R"
        bus.gear = "D"
        revstatus("REVSTATUS" to true)
        revstatus("REVSTATUS" to false)
        assertEquals(
            listOf(
                "src gear none->settings value=D usb=- settings=D mcu=false",
                "src gear settings->usb value=D usb=D settings=D mcu=false",
                "src reverse none->usb value=true usb=R settings=D mcu=false",
                "src reverse usb->none value=false usb=D settings=D mcu=false",
                "src gear usb->mcu value=R usb=D settings=D mcu=true",
                "src reverse none->mcu value=true usb=D settings=D mcu=true",
                "src gear mcu->usb value=D usb=D settings=D mcu=false",
                "src reverse mcu->none value=false usb=D settings=D mcu=false",
            ),
            lines.filter { it.startsWith("src") },
        )
    }

    @Test fun losingTheUsbBusNeverEndsAnMcuReverse() {
        activityStarts()
        bus.gear = "D"
        revstatus("REVSTATUS" to true)
        bus.clear()
        assertTrue(bus.reversing)
        revstatus("REVSTATUS" to false)
        assertFalse(bus.reversing)
        bus.setMirroredGear("R")
        bus.gear = "D"
        bus.clear()
        assertEquals("without USB the mirrored gear speaks again", listOf(false, true, false, true, false, true), seen)
    }
}
