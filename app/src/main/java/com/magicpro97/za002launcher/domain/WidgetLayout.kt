package com.magicpro97.za002launcher.domain

import com.magicpro97.za002launcher.ui.Home

/**
 * Heights (dp) of the right column's three widget cards inside the `656 dp` region below
 * `RightPaneHeaderStrip` (`y = 64..720 dp`). Clock is always drawn; media and calendar are optional.
 */
internal data class WidgetHeights(val clock: Int, val media: Int, val calendar: Int)

/**
 * Row geometry (dp) for `CalendarCard` inside [Home.CARD_C] (`354 dp`), ensuring both 5-week and
 * 6-week Vietnamese lunar months fit cleanly with zero bottom or diacritic clipping.
 */
internal data class CalendarGridMetrics(
    val headerHeight: Int,
    val weekdayTop: Int,
    val gridTop: Int,
    val rowPitch: Int,
    val boxSize: Int,
    val lunarOffsetY: Int,
    val lunarHeight: Int,
) {
    /** Bottom edge (dp) of the last row's lunar label for a month with [rows] weeks. */
    fun contentBottom(rows: Int): Int =
        if (rows <= 0) gridTop else gridTop + (rows - 1) * rowPitch + lunarOffsetY + lunarHeight
}

/**
 * The widget column spans [Home.COLUMN_H] (`656 dp`, sitting cleanly below the `64 dp`
 * `RightPaneHeaderStrip` so a floating app in `PaneSlot.RIGHT` never slices `ClockCard`/`MediaCard`).
 * When one optional card is hidden the remaining card expands to fill the space, and when both are
 * hidden the clock takes the full `656 dp`, leaving zero gaps.
 */
internal fun widgetHeights(showMedia: Boolean, showCalendar: Boolean): WidgetHeights {
    val total = Home.COLUMN_H
    val clock = if (showMedia || showCalendar) Home.CARD_A else total
    val rest = total - clock
    return when {
        showMedia && showCalendar -> WidgetHeights(clock, Home.CARD_B, Home.CARD_C)
        showMedia -> WidgetHeights(clock, rest, 0)
        showCalendar -> WidgetHeights(clock, 0, rest)
        else -> WidgetHeights(clock, 0, 0)
    }
}

/** Pure row pitch & cell metrics for 5-row vs 6-row calendar months inside `CalendarCard`. */
internal fun calendarGridMetrics(rows: Int): CalendarGridMetrics =
    if (rows >= 6) {
        CalendarGridMetrics(
            headerHeight = 48,
            weekdayTop = 56,
            gridTop = 82,
            rowPitch = 45,
            boxSize = 42,
            lunarOffsetY = 23,
            lunarHeight = 18,
        )
    } else {
        CalendarGridMetrics(
            headerHeight = 48,
            weekdayTop = 56,
            gridTop = 84,
            rowPitch = 52,
            boxSize = 48,
            lunarOffsetY = 26,
            lunarHeight = 18,
        )
    }
