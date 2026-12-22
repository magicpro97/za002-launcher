package com.magicpro97.za002launcher.domain

import com.magicpro97.za002launcher.ui.Home
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Column-3 widget layout inside the `656 dp` region below `RightPaneHeaderStrip`
 * (`y = 64..720 dp`): every visible card has positive height, hidden cards leave zero gaps, and
 * both 5-week and 6-week Vietnamese lunar months fit cleanly inside `CalendarCard`.
 */
class WidgetLayoutTest {

    @Test
    fun headerPlusWidgetColumnEqualsPanelHeight() {
        assertEquals(64, Home.STATUS)
        assertEquals(656, Home.COLUMN_H)
        assertEquals(Home.H, Home.STATUS + Home.COLUMN_H)
    }

    @Test
    fun allShownFits656DpBelowHeaderStrip() {
        val h = widgetHeights(showMedia = true, showCalendar = true)
        assertEquals(148, h.clock)
        assertEquals(154, h.media)
        assertEquals(354, h.calendar)
        assertEquals(656, h.clock + h.media + h.calendar)
    }

    @Test
    fun hiddenCardLeavesNoHole() {
        val noCalendar = widgetHeights(showMedia = true, showCalendar = false)
        assertEquals(0, noCalendar.calendar)
        assertEquals(656, noCalendar.clock + noCalendar.media + noCalendar.calendar)

        val noMedia = widgetHeights(showMedia = false, showCalendar = true)
        assertEquals(0, noMedia.media)
        assertEquals(656, noMedia.clock + noMedia.media + noMedia.calendar)
    }

    @Test
    fun clockIsNeverHidden() {
        for (media in booleanArrayOf(true, false)) {
            for (calendar in booleanArrayOf(true, false)) {
                val h = widgetHeights(media, calendar)
                assertTrue("clock must have height", h.clock > 0)
                assertTrue("media height never negative", h.media >= 0)
                assertTrue("calendar height never negative", h.calendar >= 0)
                assertEquals(656, h.clock + h.media + h.calendar)
            }
        }
        assertEquals(656, widgetHeights(showMedia = false, showCalendar = false).clock)
    }

    @Test
    fun sixWeekAndFiveWeekLunarCalendarFitCleanlyInsideCalendarCard() {
        val cardH = widgetHeights(showMedia = true, showCalendar = true).calendar
        for (rows in listOf(5, 6)) {
            val m = calendarGridMetrics(rows)
            assertTrue("month title/chevron target must be >= 48 dp", m.headerHeight >= 48)
            val lastRowBottom = m.contentBottom(rows)
            assertTrue(
                "$rows-week lunar calendar bottom ($lastRowBottom dp) must fit inside $cardH dp with clearance",
                lastRowBottom <= cardH - 4,
            )
            val lastBoxBottom = m.gridTop + (rows - 1) * m.rowPitch + m.boxSize
            assertTrue(
                "$rows-week today box bottom ($lastBoxBottom dp) must fit inside $cardH dp",
                lastBoxBottom <= cardH - 4,
            )
        }
    }
}
