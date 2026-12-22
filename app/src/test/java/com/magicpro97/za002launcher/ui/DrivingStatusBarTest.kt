package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import com.magicpro97.za002launcher.UsbCanStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingStatusBarTest {

    private fun status(
        speed: Int? = 88,
        gear: String? = "D",
        limit: Int? = 50,
        turnLeft: Boolean = false,
        turnRight: Boolean = false,
        hazard: Boolean = false,
        lastFrameAtMs: Long = 1_000L,
        usbCanLive: Boolean = true,
        nowMs: Long = 1_000L + USB_CAN_STALE_TIMEOUT_MS - 1L,
    ) = drivingStatus(
        displaySpeed = speed,
        gear = gear,
        speedLimit = limit,
        turnLeft = turnLeft,
        turnRight = turnRight,
        hazard = hazard,
        lastFrameAtMs = lastFrameAtMs,
        usbCanLive = usbCanLive,
        nowMs = nowMs,
    )

    @Test
    fun `live source shows speed limit gear and turns`() {
        val s = status(turnLeft = true)
        assertEquals("88", s.speedText)
        assertEquals("50", s.limitText)
        assertEquals("D", s.gearText)
        assertTrue(s.turnLeft)
        assertFalse(s.turnRight)
        assertFalse(s.stale)
    }

    @Test
    fun `hazard lights both arrows`() {
        val s = status(hazard = true)
        assertTrue(s.turnLeft)
        assertTrue(s.turnRight)
    }

    @Test
    fun `stale usb frames dash the can slots`() {
        val s = status(speed = null, turnLeft = true, nowMs = 1_000L + USB_CAN_STALE_TIMEOUT_MS)
        assertTrue(s.stale)
        assertEquals(STATUS_DASH, s.speedText)
        assertEquals(STATUS_DASH, s.gearText)
        assertEquals("50", s.limitText)
        assertFalse(s.turnLeft)
    }

    @Test
    fun `dropped live flag dashes even before the timeout`() {
        val s = status(speed = null, usbCanLive = false, nowMs = 1_500L)
        assertTrue(s.stale)
        assertEquals(STATUS_DASH, s.speedText)
        assertEquals(STATUS_DASH, s.gearText)
    }

    @Test
    fun `stale CAN keeps GPS speed and blanks gear and turn signals`() {
        val s = status(speed = 42, turnLeft = true, nowMs = 1_000L + USB_CAN_STALE_TIMEOUT_MS)
        assertTrue(s.stale)
        assertEquals("42", s.speedText)
        assertEquals(STATUS_DASH, s.gearText)
        assertFalse(s.turnLeft)
    }

    @Test
    fun `gps only source without usb frames keeps showing values`() {
        val s = status(lastFrameAtMs = 0L, usbCanLive = false, nowMs = 100_000L)
        assertFalse(s.stale)
        assertEquals("88", s.speedText)
    }

    @Test
    fun `unknown speed and limit render dashes`() {
        val s = status(speed = null, gear = null, limit = null)
        assertEquals(STATUS_DASH, s.speedText)
        assertEquals(STATUS_DASH, s.limitText)
        assertEquals(STATUS_DASH, s.gearText)
    }

    @Test
    fun `sampled snapshot keeps overspeed and drops it when speed expires`() {
        val t = TelemetryState(
            displaySpeed = 88,
            gear = "D",
            usbCanLive = true,
            usbCanStatus = UsbCanStatus(lastFrameAtMs = 1_000L),
        )
        val live = drivingStatusSnapshot(t, 50, 1_500L)
        assertTrue(live.overspeed)
        assertEquals("88", live.status.speedText)
        val stale = drivingStatusSnapshot(t, 50, 1_000L + USB_CAN_STALE_TIMEOUT_MS)
        assertTrue(stale.status.stale)
        assertTrue(stale.overspeed)
        assertFalse(drivingStatusSnapshot(t.copy(displaySpeed = null), 50, 100_000L).overspeed)
    }

    @Test
    fun `non positive limit is treated as unknown`() {
        assertEquals(STATUS_DASH, status(limit = 0).limitText)
    }

    @Test
    fun `launcher shows speed only in the center cluster`() {
        fun source(relative: String): String {
            val candidates = listOf(
                java.io.File("src/main/java/com/magicpro97/za002launcher/$relative"),
                java.io.File("app/src/main/java/com/magicpro97/za002launcher/$relative"),
            )
            return candidates.first { it.isFile }.readText()
        }
        val home = source("ui/HomeScreen.kt")
        val strip = Regex("DrivingStatusBar\\s*\\(")
        assertFalse(strip.containsMatchIn(home))
        assertFalse(strip.containsMatchIn(source("ui/WidgetColumn.kt")))
        val car = source("ui/CarStatusPane.kt")
        val header = car.substringAfter("private fun ClusterTelemetryHeader(").substringBefore("\n}")
        assertEquals(1, "86.sp".toRegex(RegexOption.LITERAL).findAll(header).count())
        assertTrue("R.string.unit_kmh" in header)
    }

    @Test
    fun `location tap is available only without fine permission and CAN speed`() {
        assertTrue(needsSpeedLocation(false, null))
        assertFalse(needsSpeedLocation(false, 0))
        assertFalse(needsSpeedLocation(true, null))
        assertFalse(needsSpeedLocation(true, 88))
    }
}
