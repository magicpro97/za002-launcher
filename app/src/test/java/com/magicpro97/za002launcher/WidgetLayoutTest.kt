package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the widget column layout: every visible card has a positive height, a hidden card is never
 * given space, and nothing leaves a hole in the 720 tall column.
 */
class WidgetLayoutTest {

    @Test
    fun allShownKeepsMeasuredHeights() {
        val h = widgetHeights(showMedia = true, showCalendar = true)
        assertEquals(179, h.clock)
        assertEquals(179, h.media)
        assertEquals(360, h.calendar)
    }

    @Test
    fun hiddenCardLeavesNoHole() {
        val noCalendar = widgetHeights(showMedia = true, showCalendar = false)
        assertEquals(0, noCalendar.calendar)
        assertEquals(720, noCalendar.clock + noCalendar.media + noCalendar.calendar)

        val noMedia = widgetHeights(showMedia = false, showCalendar = true)
        assertEquals(0, noMedia.media)
        assertEquals(720, noMedia.clock + noMedia.media + noMedia.calendar)
    }

    @Test
    fun clockIsNeverHidden() {
        for (media in booleanArrayOf(true, false)) {
            for (calendar in booleanArrayOf(true, false)) {
                val h = widgetHeights(media, calendar)
                assertTrue("clock must have height", h.clock > 0)
                assertTrue("media height never negative", h.media >= 0)
                assertTrue("calendar height never negative", h.calendar >= 0)
            }
        }
        assertEquals(720, widgetHeights(showMedia = false, showCalendar = false).clock)
    }
}
