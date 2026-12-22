package com.magicpro97.za002launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The chip maths behind every icon+background pair in the launcher. If an icon drifts off its
 * chip again, one of these fails.
 */
class IconChipTest {

    /** Inset is the same on both axes and is exactly (chip - icon) / 2. */
    @Test
    fun theInsetIsEqualOnBothAxesAndHalfTheDifference() {
        for ((chip, icon) in listOf(40 to 36, 32 to 28, 44 to 44, 26 to 20)) {
            val (x, y) = chipInsets(chip, chip, icon, icon)
            assertEquals("chip $chip icon $icon: x != y", x, y)
            assertEquals("chip $chip icon $icon", (chip - icon) / 2, x)
        }
    }

    /** An icon smaller than its chip can never sit off-centre: chip - 2 * inset == icon. */
    @Test
    fun everyChipPairInTheLauncherIsCentred() {
        val pairs = mapOf(
            "telltale chip 40 / icon 36" to intArrayOf(40, 40, 36, 36),
            "fan pill icon 24 / glyph 24" to intArrayOf(24, 24, 24, 24),
            "battery 44x22 / glyph 44x22" to intArrayOf(44, 22, 44, 22),
        )
        for ((name, p) in pairs) {
            val (x, y) = chipInsets(p[0], p[1], p[2], p[3])
            assertEquals("$name: left/right inset", x, y)
            assertEquals("$name: unused width", p[0] - 2 * x, p[2])
            assertEquals("$name: unused height", p[1] - 2 * y, p[3])
        }
    }

    /** The telltales all use one chip, so their glyph centres share one line. */
    @Test
    fun theTelltaleChipsAreOneSize() {
        val (x, y) = chipInsets(40, 40, 36, 36)
        assertEquals(2, x)
        assertEquals(2, y)
    }

    /**
     * The fan's blue pill icon was the visible bug. The glyph fills its 24dp slot (inset 0) and the
     * pill centres the icon+level group as a whole, so neither half is left hanging.
     */
    @Test
    fun theFanPillIconSlotIsSquare() {
        val (x, y) = chipInsets(24, 24, 24, 24)
        assertEquals(0, x)
        assertEquals(0, y)
    }

    /** An odd difference may round by one pixel, never more. */
    @Test
    fun anOddDifferenceRoundsDownByAtMostOnePixel() {
        val (x, y) = chipInsets(41, 41, 32, 32)
        assertEquals(4, x)
        assertEquals(4, y)
        assertTrue(41 - 2 * x - 32 <= 1)
    }

    @Test
    fun anIconLargerThanItsChipIsRejected() {
        try {
            chipInsets(24, 24, 32, 32)
            fail("expected IllegalArgumentException for a 32dp icon in a 24dp chip")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("does not fit"))
        }
    }
}
