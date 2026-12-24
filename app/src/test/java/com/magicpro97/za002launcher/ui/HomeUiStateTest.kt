package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.climate.ClimateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class HomeUiStateTest {

    @Test
    fun currentClockFormats24HourTimeAndVietnameseWeekdayConsistently() {
        val sample = LocalDateTime.of(2026, 12, 13, 19, 5, 59)
        val clock = currentClock(sample)
        assertEquals("19:05", clock.time)
        assertEquals("Chủ nhật, 13/12", clock.status)
        assertEquals(LocalDate.of(2026, 12, 13), clock.month.today)
        assertEquals("Tháng 12, 2026", clock.month.title)
    }

    @Test
    fun clockEqualityConflatesSecondsWithinTheSameMinute() {
        val a = currentClock(LocalDateTime.of(2026, 12, 13, 19, 5, 0))
        val b = currentClock(LocalDateTime.of(2026, 12, 13, 19, 5, 59))
        // StateFlow conflation relies on structural equality so UI does not recompose every second.
        assertEquals(a, b)
    }

    @Test
    fun monthCardSupportsOffsetMonthWhilePreservingTodayHighlight() {
        val today = LocalDate.of(2026, 12, 13)
        val nextMonth = monthCard(today.plusMonths(1), today)
        assertEquals("Tháng 1, 2027", nextMonth.title)
        assertEquals(today, nextMonth.today)
        assertTrue(today !in nextMonth.cells)
        // Jan 1, 2027 is Friday -> 5 leading nulls (CN, T2, T3, T4, T5).
        assertEquals(5 + 31, nextMonth.cells.size)
        assertNull(nextMonth.cells[0])
        assertEquals(LocalDate.of(2027, 1, 1), nextMonth.cells[5])
    }

    @Test
    fun currentClockReusesMonthCardWithinSameDayAndRefreshesAtMidnight() {
        val first = currentClock(LocalDateTime.of(2026, 12, 13, 8, 0))
        val laterSameDay = currentClock(LocalDateTime.of(2026, 12, 13, 21, 45), cachedMonth = first.month)
        assertTrue("same-day minute tick must reuse MonthCard instance", first.month === laterSameDay.month)

        val nextDay = currentClock(LocalDateTime.of(2026, 12, 14, 0, 0), cachedMonth = first.month)
        assertEquals(LocalDate.of(2026, 12, 14), nextDay.month.today)
        assertTrue("new day must build fresh MonthCard", first.month !== nextDay.month)
    }

    @Test
    fun mergeVehicleWithUsbUpdatesTelemetryAndRevertsCleanlyToFallbackOnNull() {
        val fallback = VehicleFallback(
            climate = Reading(ClimateState(acOn = false, leftTemp = "23.0", fanLevel = 2), Source.AIDL),
            battery = Reading(80, Source.SETTINGS),
            canSpeed = null,
            gear = "P",
            parking = Reading(true, Source.BROADCAST),
        )
        val liveUsb = Vf3CanFrame(
            speedKmh = 49,
            gear = "D",
            parkingBrake = false,
            doorMask = 0,
            trunkOpen = false,
            seatbeltWarn = false,
            climateFlow = 3,
            fanLevel = null,
            acOn = false,
            ready = true,
            eco = false,
            batteryPercent = 79,
            rangeKm = 156,
            powerPercent = 55,
            turnLeft = false,
            turnRight = false,
            hazard = false,
            highBeam = false,
            lowBeam = false,
            fogLight = false,
        )

        val merged = mergeVehicleWithUsb(fallback, liveUsb)
        assertTrue(merged.usbCanLive)
        assertEquals(49, merged.canSpeed)
        assertEquals("D", merged.gear)
        assertEquals(false, merged.parkingOn)
        assertEquals(79, merged.battery)
        assertEquals(156, merged.rangeKm)
        assertNull("blower OFF on USB CAN must not resurrect stale fallback fanLevel", merged.climate.fanLevel)
        assertEquals("23.0", merged.climate.leftTemp)

        // When USB detaches or goes stale (usb == null), cleanly returns fallback so GPS/Settings take over.
        val reverted = mergeVehicleWithUsb(fallback, null)
        assertFalse(reverted.usbCanLive)
        assertNull(reverted.canSpeed)
        assertEquals("P", reverted.gear)
        assertEquals(80, reverted.battery)
    }
}
