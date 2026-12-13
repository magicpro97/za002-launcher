package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The launcher mask is the frame minus the app pane. Pinned here because a wrong mapping either lets
 * the still VF3 drawing reach the model or blacks out the only real pixels on screen.
 */
class LauncherMaskTest {

    private val screenW = 1600
    private val screenH = 720
    private val mirrorW = CAPTURE_W
    private val mirrorH = CAPTURE_H

    /** True when the mirror point [x],[y] falls in any masked band. */
    private fun masked(bands: IntArray, x: Int, y: Int): Boolean {
        var i = 0
        while (i < bands.size) {
            if (x >= bands[i] && x < bands[i + 2] && y >= bands[i + 1] && y < bands[i + 3]) return true
            i += 4
        }
        return false
    }

    @Test
    fun widgetColumnPaneKeepsTheColumnAndBlacksEverythingElse() {
        val bands = launcherMaskBands(intArrayOf(1040, 0, 1504, 718), screenW, screenH, mirrorW, mirrorH)
        // The pane's own mirror rect is 208..300 x 0..143. Its centre is untouched...
        assertFalse(masked(bands, 250, 70))
        // ...and the launcher left of it is gone: the centre VF3 car pane sits at mirror x 112..208.
        assertTrue(masked(bands, 160, 70))
        assertTrue(masked(bands, 10, 70))   // left rail
        assertTrue(masked(bands, 310, 70))  // right rail, right of the pane
        assertTrue(masked(bands, 250, 143)) // the column's 2 px footer
    }

    @Test
    fun gridPaneMasksTheCarPaneAndTheWidgetColumn() {
        val bands = launcherMaskBands(intArrayOf(96, 0, 560, 720), screenW, screenH, mirrorW, mirrorH)
        // Grid pane mirrors to x 20..112, full height: only that band survives.
        assertFalse(masked(bands, 60, 70))
        assertTrue(masked(bands, 160, 70))  // centre car pane
        assertTrue(masked(bands, 260, 70))  // widget column
        assertTrue(masked(bands, 5, 70))    // left rail
        assertTrue(masked(bands, 0, 0))
    }

    @Test
    fun bandsNeverCoverThePaneAndCoverEveryOtherPoint() {
        val pane = intArrayOf(1040, 0, 1504, 718)
        val bands = launcherMaskBands(pane, screenW, screenH, mirrorW, mirrorH)
        // Edges round inwards, so the pane's mirror rect is exactly what is left uncovered.
        val x0 = (pane[0] * mirrorW + screenW - 1) / screenW
        val x1 = pane[2] * mirrorW / screenW
        val y0 = (pane[1] * mirrorH + screenH - 1) / screenH
        val y1 = pane[3] * mirrorH / screenH
        for (y in 0 until mirrorH) {
            for (x in 0 until mirrorW) {
                val inPane = x in x0 until x1 && y in y0 until y1
                assertEquals("$x,$y", !inPane, masked(bands, x, y))
            }
        }
    }

    @Test
    fun aFullScreenPaneNeedsNoMask() {
        val bands = launcherMaskBands(intArrayOf(0, 0, screenW, screenH), screenW, screenH, mirrorW, mirrorH)
        assertEquals(0, bands.size)
    }

    @Test
    fun paneCropBoundsMapsGridAndWidgetPanesToMirrorRect() {
        // Grid pane 96..560 x 0..720 on 1600x720 -> mirror x0=20, x1=112 -> width 92, height 144.
        val gridCrop = paneCropBounds(intArrayOf(96, 0, 560, 720), screenW, screenH, mirrorW, mirrorH)
        assertArrayEquals(intArrayOf(20, 0, 92, 144), gridCrop)

        // Widget column pane 1040..1504 x 0..718 -> mirror x0=208, x1=300 (w=92), y0=0, y1=143 (h=143).
        val widgetCrop = paneCropBounds(intArrayOf(1040, 0, 1504, 718), screenW, screenH, mirrorW, mirrorH)
        assertArrayEquals(intArrayOf(208, 0, 92, 143), widgetCrop)
    }

    @Test
    fun paneCropBoundsRejectsTinyOrInvalidPanes() {
        assertNull(paneCropBounds(intArrayOf(100, 100, 180, 180), screenW, screenH, mirrorW, mirrorH))
        assertNull(paneCropBounds(intArrayOf(0, 0, 0, 0), screenW, screenH, mirrorW, mirrorH))
        assertNull(paneCropBounds(intArrayOf(0, 0, 1600, 720), 0, screenH, mirrorW, mirrorH))
    }
}
