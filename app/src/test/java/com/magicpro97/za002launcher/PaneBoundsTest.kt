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
     * The long-press windows: two equal columns in the 1040 px right of the grid (1600 - 96 - 464),
     * 520 each, so the launcher keeps its full grid and both apps still fit side by side.
     */
    @Test
    fun windowsSitSideBySideRightOfTheGrid() {
        assertArrayEquals(intArrayOf(560, 0, 1080, 720), slotEdges(0, 1f))
        assertArrayEquals(intArrayOf(1080, 0, 1600, 720), slotEdges(1, 1f))
        // Last edge is the panel width and no slot overlaps the grid pane.
        assertArrayEquals(intArrayOf(1120, 0, 2160, 1440), slotEdges(0, 2f))
        assertArrayEquals(intArrayOf(2160, 0, 3200, 1440), slotEdges(1, 2f))
    }
}
