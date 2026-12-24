package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.Home
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * Guards the freeform pane geometry: symmetric `LEFT` and `RIGHT` slots (`464 × 656` below the
 * `64 dp` status/header strip on `1600 × 720`) and scaling invariants across display densities and
 * physical screen sizes.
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
     * The column app: the widget column's own rect below `RightPaneHeaderStrip` (`y = 64..720`),
     * derived from the same constants the Compose column uses so the window cannot drift away from
     * the cards it replaces.
     */
    @Test
    fun appTakesTheWidgetColumnWholeBelowRightHeader() {
        val left = Home.RAIL + Home.GRID + Home.CAR
        val right = left + Home.COL
        val top = Home.STATUS
        val bottom = Home.STATUS + Home.COLUMN_H
        assertEquals(720, bottom)
        assertArrayEquals(intArrayOf(left, top, right, bottom), columnEdges(1f))
        assertArrayEquals(intArrayOf(left * 2, top * 2, right * 2, bottom * 2), columnEdges(2f))
        assertArrayEquals(
            intArrayOf(
                (left * 1.5f).roundToInt(),
                (top * 1.5f).roundToInt(),
                (left * 1.5f).roundToInt() + (Home.COL * 1.5f).roundToInt(),
                (bottom * 1.5f).roundToInt(),
            ),
            columnEdges(1.5f),
        )
    }

    @Test
    fun flushSlotBoundsAreExactAndSymmetricOnZa002Panel() {
        // Left slot sits below the 64 dp StatusStrip: (96, 64, 560, 720) -> 464 × 656.
        val left = paneSlotEdges(PaneSlot.LEFT, density = 1f, screenWidthPx = 1600, screenHeightPx = 720)
        assertArrayEquals(intArrayOf(96, 64, 560, 720), left)

        // Right slot sits below the 64 dp RightPaneHeaderStrip: (1040, 64, 1504, 720) -> 464 × 656.
        val right = paneSlotEdges(PaneSlot.RIGHT, density = 1f, screenWidthPx = 1600, screenHeightPx = 720)
        assertArrayEquals(intArrayOf(1040, 64, 1504, 720), right)

        // Zero Δtop / Δbottom / Δwidth / Δheight when swapping LEFT ↔ RIGHT.
        assertEquals(left[1], right[1])
        assertEquals(left[3], right[3])
        assertEquals(left[2] - left[0], right[2] - right[0])
        assertEquals(left[3] - left[1], right[3] - right[1])
        assertEquals(464, left[2] - left[0])
        assertEquals(656, left[3] - left[1])
    }

    @Test
    fun symmetricInvariantsHoldAcrossDisplayScalesAndScreenSizes() {
        val configs = listOf(
            Triple(0.8f, 1280, 720),
            Triple(1.0f, 1600, 720),
            Triple(1.0f, 1920, 1080),
            Triple(1.25f, 2000, 900),
            Triple(4f / 3f, 2133, 960),
            Triple(1.5f, 2400, 1080),
            Triple(2.0f, 3200, 1440),
            Triple(2.625f, 4200, 1890),
        )
        for ((density, screenW, screenH) in configs) {
            val left = paneSlotEdges(PaneSlot.LEFT, density, screenW, screenH)
            val right = paneSlotEdges(PaneSlot.RIGHT, density, screenW, screenH)
            val tag = "density=$density screen=${screenW}x$screenH"

            val leftW = left[2] - left[0]
            val rightW = right[2] - right[0]
            val leftH = left[3] - left[1]
            val rightH = right[3] - right[1]

            assertEquals("$tag: left.top == right.top", left[1], right[1])
            assertEquals("$tag: left.bottom == right.bottom", left[3], right[3])
            assertEquals("$tag: left.width == right.width", leftW, rightW)
            assertEquals("$tag: left.height == right.height", leftH, rightH)
            assertTrue("$tag: left.top (${left[1]}) >= 64", left[1] >= 64)
            assertTrue("$tag: right.bottom (${right[3]}) <= $screenH", right[3] <= screenH)
            assertTrue("$tag: right.right (${right[2]}) <= $screenW", right[2] <= screenW)
            assertTrue("$tag: left.left >= 0", left[0] >= 0)
            assertTrue("$tag: positive width/height", leftW > 0 && leftH > 0)
        }
    }
}
