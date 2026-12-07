package com.magicpro97.za002launcher

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Walks the colour pairs the home actually draws and asserts WCAG 2.1 AA: 4.5:1 for normal text,
 * 3:1 for large text (>=18sp, or >=14sp bold) and for glyphs. A palette edit that kills contrast
 * fails here instead of on the car screen.
 */
class ContrastTest {

    private class Pair(val what: String, val fg: Color, val bg: Color, val min: Double)

    private val text = 4.5
    private val large = 3.0

    /** fg/bg as the composables pair them; [Home] is the only palette. */
    private val pairs = listOf(
        // App grid: 14sp labels on the light card.
        Pair("app label on paper card", Home.ink, Home.paper, text),
        // Page indicator dots on that card (graphics).
        Pair("active page dot on paper", Home.navy, Home.paper, large),
        Pair("inactive page dot on paper", Home.pill, Home.paper, large),
        // Everything on the launcher's navy surface.
        Pair("clock and titles (fg) on navy", Home.fg, Home.navy, text),
        Pair("dim labels on navy", Home.dim, Home.navy, text),
        Pair("white on navy", Color.White, Home.navy, text),
        Pair("plate on navy", Home.plateText, Home.navy, text),
        Pair("gear / AC green on navy", Home.green, Home.navy, large),
        Pair("AC fan number on blue", Color.White, Home.blue, text),
        Pair("chip label on pill", Color.White, Home.pill, text),
        // Glyphs and telltales.
        Pair("telltale red on navy", Home.red, Home.navy, large),
        Pair("snowflake on navy", Home.snow, Home.navy, large),
        Pair("calendar chevron on navy", Home.chevron, Home.navy, large),
        Pair("humidity drop on navy", Home.humidity, Home.navy, large),
        Pair("battery outline on navy", Home.battery, Home.navy, large),
    )

    @Test
    fun everyPairMeetsAa() {
        val failures = pairs.mapNotNull { p ->
            val ratio = p.fg.contrastOn(p.bg)
            if (ratio >= p.min) null else "${p.what}: ${"%.2f".format(ratio)}:1 < ${p.min}:1"
        }
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())
    }

    @Test
    fun knownRatios() {
        assertEquals(21.0, contrastRatio(0x000000, 0xFFFFFF), 0.01)
        assertEquals(1.0, contrastRatio(0x123456, 0x123456), 0.0001)
        // White on the WCAG blue #767676 works out to 4.54:1, the AA boundary for text.
        assertEquals(4.54, contrastRatio(0xFFFFFF, 0x767676), 0.01)
    }

    @Test
    fun ratioIsSymmetric() {
        assertEquals(contrastRatio(0x19233A, 0xE5E4E0), contrastRatio(0xE5E4E0, 0x19233A), 1e-9)
    }

    @Test
    fun rgbKeepsTheExactChannelValue() {
        // 0x70/255f is 111.99999 in float; truncation would silently brighten every token.
        assertEquals(0x70, Color(0xFF707070).rgb() and 0xFF)
        assertEquals(0x19233A, Home.navy.rgb())
    }
}
