package com.magicpro97.za002launcher

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import kotlin.math.roundToInt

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
     * The column app: the widget column's own rect, derived from the same constants the Compose
     * column uses - left at rail + grid + car, right one [Home.COL] further, whole panel height - so
     * the window cannot drift away from the cards it replaces.
     */
    @Test
    fun appTakesTheWidgetColumnWhole() {
        val left = Home.RAIL + Home.GRID + Home.CAR
        val right = left + Home.COL
        // The cards' own height, not the panel height: the column stops 2 px above the edge.
        assertArrayEquals(intArrayOf(left, 0, right, Home.COLUMN_H), columnEdges(1f))
        // Density 2 doubles it: same rect on a 320 dpi display, not the unit's own dp.
        assertArrayEquals(intArrayOf(left * 2, 0, right * 2, Home.COLUMN_H * 2), columnEdges(2f))
        // 240 dpi: the same dp rect scaled by 1.5.
        assertArrayEquals(
            intArrayOf(
                (left * 1.5f).roundToInt(), 0,
                (right * 1.5f).roundToInt(), (Home.COLUMN_H * 1.5f).roundToInt(),
            ),
            columnEdges(1.5f),
        )
    }
}
