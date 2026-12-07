package com.magicpro97.za002launcher

/**
 * Heights of the right column's three cards. The clock is always drawn; media and calendar are
 * optional. All three shown keep the measured 179 / 179 / 360 from the owner's screenshot.
 */
internal data class WidgetHeights(val clock: Int, val media: Int, val calendar: Int)

/**
 * The widget column is 720 tall. With every card shown the measured heights are 179 / 179 / 360
 * (the two leftover pixels at the bottom are the reference's own gap). When one optional card is
 * hidden the other fills its space, and when both are hidden the clock takes the whole column, so a
 * hidden card never leaves a hole. The clock can never be hidden.
 */
internal fun widgetHeights(showMedia: Boolean, showCalendar: Boolean): WidgetHeights {
    val clock = if (showMedia || showCalendar) 179 else 720
    val rest = 720 - clock
    return when {
        showMedia && showCalendar -> WidgetHeights(clock, 179, 360)
        showMedia -> WidgetHeights(clock, rest, 0)
        showCalendar -> WidgetHeights(clock, 0, rest)
        else -> WidgetHeights(clock, 0, 0)
    }
}
