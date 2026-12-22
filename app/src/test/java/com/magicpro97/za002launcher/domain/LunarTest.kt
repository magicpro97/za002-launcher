package com.magicpro97.za002launcher.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Pins the lunar conversion to dates an almanac confirms: Tết, the two Trung thu rằm tháng Tám, the
 * 2025 leap month (tháng 6 nhuận) and the day this build was cut. A wrong meridian or a broken leap
 * rule moves the month boundary and fails here instead of on the unit.
 */
class LunarTest {

    private fun lunar(date: String): LunarDate = LocalDate.parse(date).toLunar()

    @Test
    fun tetIsFirstOfFirstMonth() {
        for (tet in listOf("2024-02-10", "2025-01-29", "2026-02-17")) {
            val got = lunar(tet)
            assertEquals(tet, 1, got.day)
            assertEquals(tet, 1, got.month)
            assertFalse(tet, got.leap)
            assertEquals(tet, LocalDate.parse(tet).year, got.year)
        }
    }

    @Test
    fun trungThuIsFifteenthOfEighthMonth() {
        assertEquals(LunarDate(15, 8, 2025, false), lunar("2025-10-06"))
        assertEquals(LunarDate(15, 8, 2026, false), lunar("2026-09-25"))
    }

    @Test
    fun leapMonthSixOf2025StartsOn25July() {
        assertEquals(LunarDate(1, 6, 2025, true), lunar("2025-07-25"))
    }

    @Test
    fun todayIsTwentyNinthOfTenthMonth() {
        assertEquals(LunarDate(29, 10, 2026, false), lunar("2026-12-07"))
    }

    @Test
    fun labelNamesTheMonthOnlyOnTheFirst() {
        assertEquals("1/1", LocalDate.parse("2026-02-17").lunarLabel())
        assertEquals("2", LocalDate.parse("2026-02-18").lunarLabel())
        assertEquals("1/6n", LocalDate.parse("2025-07-25").lunarLabel())
    }

    @Test
    fun wholeYearKeepsAscendingDays() {
        var previous = LocalDate.of(2026, 1, 1).toLunar().day
        for (day in 1..365) {
            val lunar = LocalDate.of(2026, 1, 1).plusDays(day.toLong()).toLunar()
            assertTrue("day ${lunar.day} on $day", lunar.day in 1..30)
            // The lunar day only ever steps back to 1.
            if (lunar.day != 1) assertEquals(previous + 1, lunar.day)
            previous = lunar.day
        }
    }
}
