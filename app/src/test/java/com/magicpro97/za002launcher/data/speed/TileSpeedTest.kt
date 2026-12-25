package com.magicpro97.za002launcher.data.speed

import com.magicpro97.za002launcher.data.SourceLog
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TileSpeedTest {
    private val can = MutableStateFlow(Reading<Int>(null, null))
    private val fine = MutableStateFlow(false)
    private val gps = MutableStateFlow(0)
    private var usbHeardAt = 0L
    private var subscriptions = 0
    private var releases = 0
    private val lines = mutableListOf<String>()

    private fun TestScope.tile() = TileSpeed(
        backgroundScope,
        { flow { subscriptions++; try { gps.collect { emit(it) } } finally { releases++ } } },
        SourceLog { lines += it },
        { usbHeardAt },
        { currentTime },
    ).also { it.start(can, fine); runCurrent() }

    @Test fun canThenGpsThenTheHeldNumberThenADash() = runTest {
        val tile = tile()
        assertNull(tile.display.value)
        can.value = Reading(42, Source.USB); runCurrent()
        assertEquals(42, tile.display.value)
        gps.value = 40; fine.value = true; runCurrent()
        assertEquals("CAN wins while both speak", 42, tile.display.value)
        can.value = Reading(null, Source.SETTINGS); runCurrent()
        assertEquals(40, tile.display.value)
        can.value = Reading(39, Source.SETTINGS); runCurrent()
        assertEquals(39, tile.display.value)
        assertEquals("GPS is never restarted by a CAN gap", 1, subscriptions)
        can.value = Reading(null, null); runCurrent()
        fine.value = false; runCurrent()
        assertEquals("the last number is held", 40, tile.display.value)
        assertEquals(1, releases)
        advanceTimeBy(10_050); runCurrent()
        assertNull("never a frozen or invented speed", tile.display.value)
        assertEquals(
            listOf(
                "src speed none->usb value=42", "src speed usb->gps value=40", "src speed gps->settings value=39",
                "src speed settings->gps value=40", "src speed gps->held value=40", "src speed held->none value=-",
            ),
            lines.filter { it.startsWith("src speed") },
        )
    }

    @Test fun aSpeedThatComesBackCancelsTheDash() = runTest {
        val tile = tile()
        can.value = Reading(10, Source.USB); runCurrent()
        can.value = Reading(null, null); runCurrent()
        advanceTimeBy(9_000)
        can.value = Reading(11, Source.USB); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals("a steady speed never expires", 11, tile.display.value)
    }

    /** The reader gives the bus up 5 s after its last frame; those seconds are part of the ten. */
    @Test fun aSteadyUsbSpeedIsHeldTenSecondsFromItsLastFrame() = runTest {
        val tile = tile()
        can.value = Reading(60, Source.USB); runCurrent()
        advanceTimeBy(30_000)
        usbHeardAt = currentTime
        advanceTimeBy(5_000)
        can.value = Reading(null, Source.SETTINGS); runCurrent()
        assertEquals("the number had not changed for 35 s, but it was heard 5 s ago", 60, tile.display.value)
        advanceTimeBy(4_900); runCurrent()
        assertEquals(60, tile.display.value)
        advanceTimeBy(200); runCurrent()
        assertNull("a lost signal never leaves a frozen speed", tile.display.value)
    }

    @Test fun aSteadyMirroredSpeedIsHeldTenSecondsFromItsLastReading() = runTest {
        val tile = tile()
        can.value = Reading(60, Source.SETTINGS); runCurrent()
        advanceTimeBy(30_000)
        can.value = Reading(null, Source.SETTINGS); runCurrent()
        advanceTimeBy(9_900); runCurrent()
        assertEquals(60, tile.display.value)
        advanceTimeBy(200); runCurrent()
        assertNull(tile.display.value)
    }

    /** The mirror and USB agree on the number, so only the source tells which clock counts. */
    @Test fun usbTakingOverTheSameNumberIsAgedFromItsOwnFrames() = runTest {
        val tile = tile()
        can.value = Reading(60, Source.SETTINGS); runCurrent()
        can.value = Reading(60, Source.USB); runCurrent()
        advanceTimeBy(30_000)
        usbHeardAt = currentTime
        advanceTimeBy(5_000)
        can.value = Reading(null, null); runCurrent()
        assertEquals(60, tile.display.value)
        advanceTimeBy(5_100); runCurrent()
        assertNull(tile.display.value)
    }

    private val fixes = MutableSharedFlow<Int>()

    /** Unlike [gps], one emission per fix, so an unchanged speed is still a sign of life. */
    private fun TestScope.gpsTile() = TileSpeed(backgroundScope, { fixes }, SourceLog { lines += it }, { usbHeardAt }, { currentTime })
        .also { fine.value = true; it.start(can, fine); runCurrent() }

    private suspend fun TestScope.drive(speed: Int, seconds: Int) = repeat(seconds) {
        fixes.emit(speed); runCurrent()
        advanceTimeBy(1_000)
    }

    @Test fun aLostGpsSignalTakesItsLastNumberAwayAfterTenSecondsAndGivesItBack() = runTest {
        val tile = gpsTile()
        drive(50, seconds = 30)
        advanceTimeBy(8_900); runCurrent()
        assertEquals("9.9 s after the last fix", 50, tile.display.value)
        advanceTimeBy(200); runCurrent()
        assertNull("10.1 s after the last fix", tile.display.value)
        fixes.emit(50); runCurrent()
        assertEquals("the same number comes back with the signal", 50, tile.display.value)
    }

    @Test fun aSteadyOrStandingCarKeepsItsNumberWhileFixesArrive() = runTest {
        val tile = gpsTile()
        for (speed in listOf(50, 0)) repeat(60) {
            drive(speed, seconds = 1); runCurrent()
            assertEquals(speed, tile.display.value)
        }
    }

    @Test fun losingGpsChangesNothingWhileCanSpeaks() = runTest {
        val tile = gpsTile()
        drive(48, seconds = 2)
        can.value = Reading(50, Source.USB); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(50, tile.display.value)
        usbHeardAt = currentTime - 5_000
        can.value = Reading(null, null); runCurrent()
        assertEquals("the CAN number is held, not a GPS number from a minute ago", 50, tile.display.value)
        advanceTimeBy(5_100); runCurrent()
        assertNull(tile.display.value)
    }

    /** CAN drops while GPS is already silent but not yet given up: its number is as old as its last fix. */
    @Test fun aGpsNumberTakingOverIsAgedFromItsOwnLastFix() = runTest {
        val tile = gpsTile()
        can.value = Reading(50, Source.SETTINGS); runCurrent()
        fixes.emit(48); runCurrent()
        advanceTimeBy(8_000)
        can.value = Reading(null, null); runCurrent()
        assertEquals(48, tile.display.value)
        advanceTimeBy(2_100); runCurrent()
        assertNull(tile.display.value)
    }
}
