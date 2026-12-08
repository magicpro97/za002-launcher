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
     * The windows: two equal columns inside the 464 px widget column right of the car pane, 232
     * each, so the launcher, the car pane and the right rail all stay visible beside the apps.
     */
    @Test
    fun windowsSitSideBySideRightOfTheCarPane() {
        assertArrayEquals(intArrayOf(1040, 0, 1272, 720), slotEdges(0, 1f))
        assertArrayEquals(intArrayOf(1272, 0, 1504, 720), slotEdges(1, 1f))
        // Same rects at density 2: they scale with the running display, not with the unit's own dp.
        assertArrayEquals(intArrayOf(2080, 0, 2544, 1440), slotEdges(0, 2f))
        assertArrayEquals(intArrayOf(2544, 0, 3008, 1440), slotEdges(1, 2f))
    }
}
