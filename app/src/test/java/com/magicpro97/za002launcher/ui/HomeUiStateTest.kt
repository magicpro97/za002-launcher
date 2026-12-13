package com.magicpro97.za002launcher.ui

import org.junit.Assert.assertEquals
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
}
