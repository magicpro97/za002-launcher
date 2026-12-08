package com.magicpro97.za002launcher

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/**
 * Guards the freeform fallback's geometry: the window must land on the Compose pane's own rect
 * (rail 96 + grid 464 wide, full 720 height) and scale with the display's density.
 */
class PaneBoundsTest {

    @Test
    fun paneStartsAtTheRailAndCoversTheGrid() {
        // The unit runs at density 160, so dp == px and the window is the pane's rect exactly:
        // left = rail width 96, right = rail + grid = 560, bottom = panel height 720.
        assertArrayEquals(intArrayOf(96, 0, 560, 720), paneEdges(1f))
    }

    @Test
    fun paneScalesWithDensity() {
        // A 320 dpi display doubles every number; the right edge is still rail+grid.
        assertArrayEquals(intArrayOf(192, 0, 1120, 1440), paneEdges(2f))
        // 240 dpi: 96 * 1.5 = 144, 560 * 1.5 = 840.
        assertArrayEquals(intArrayOf(144, 0, 840, 1080), paneEdges(1.5f))
    }

    /**
     * The column app: the widget column's own rect (rail 96 + grid 464 + car 480 = 1040 on the
     * left, that + 464 = 1504 on the right), whole panel height, so clock, media and calendar give
     * up exactly the space the app takes and the car pane keeps its place.
     */
    @Test
    fun appTakesTheWidgetColumnWhole() {
        assertArrayEquals(intArrayOf(1040, 0, 1504, 720), columnEdges(1f))
        // Density 2 doubles it: same rect on a 320 dpi display, not the unit's own dp.
        assertArrayEquals(intArrayOf(2080, 0, 3008, 1440), columnEdges(2f))
        // 240 dpi: 1040 * 1.5 = 1560, 1504 * 1.5 = 2256.
        assertArrayEquals(intArrayOf(1560, 0, 2256, 1080), columnEdges(1.5f))
    }
}
