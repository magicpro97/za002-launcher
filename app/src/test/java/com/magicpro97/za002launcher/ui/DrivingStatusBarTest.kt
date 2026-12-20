package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.USB_CAN_STALE_TIMEOUT_MS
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
        val s = status(nowMs = 1_000L + USB_CAN_STALE_TIMEOUT_MS)
        assertTrue(s.stale)
        assertEquals(STATUS_DASH, s.speedText)
        assertEquals(STATUS_DASH, s.gearText)
        assertEquals("50", s.limitText)
        assertFalse(s.turnLeft)
    }

    @Test
    fun `dropped live flag dashes even before the timeout`() {
        val s = status(usbCanLive = false, nowMs = 1_500L)
        assertTrue(s.stale)
        assertEquals(STATUS_DASH, s.speedText)
        assertEquals(STATUS_DASH, s.gearText)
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
    fun `sampled snapshot keeps overspeed and drops it when stale`() {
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
        assertFalse(stale.overspeed)
    }

    @Test
    fun `non positive limit is treated as unknown`() {
        assertEquals(STATUS_DASH, status(limit = 0).limitText)
    }

    @Test
    fun `launcher keeps one driving strip and no big speed duplicate`() {
        fun source(relative: String): String {
            val candidates = listOf(
                java.io.File("src/main/java/com/magicpro97/za002launcher/$relative"),
                java.io.File("app/src/main/java/com/magicpro97/za002launcher/$relative"),
            )
            return candidates.first { it.isFile }.readText()
        }
        val home = source("ui/HomeScreen.kt")
        val strip = Regex("DrivingStatusBar\\s*\\(")
        assertEquals("Home must host exactly one driving strip", 1, strip.findAll(home).count())
        val grid = home.substringAfter("private fun GridPane(").substringBefore("\n}")
        assertTrue("Driving strip belongs below pager dots", strip.containsMatchIn(grid.substringAfter("PagerDots(", "")))
        val status = home.substringAfter("private fun StatusStrip(").substringBefore("\n}")
        assertFalse("StatusStrip must stay clear of speed", strip.containsMatchIn(status))
        assertFalse("RightPaneHeaderStrip must not repeat the driving strip", "DrivingStatusBar" in source("ui/WidgetColumn.kt"))
        val car = source("ui/CarStatusPane.kt")
        assertFalse("CarStatusPane must not draw the 86 sp speed duplicate", "86.sp" in car)
        assertFalse("CarStatusPane must not repeat the km/h unit", "R.string.unit_kmh" in car)
    }
}
