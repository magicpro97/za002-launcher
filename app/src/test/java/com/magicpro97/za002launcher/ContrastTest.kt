package com.magicpro97.za002launcher

import androidx.compose.ui.graphics.Color
import com.magicpro97.za002launcher.detect.OverlayRenderer
import com.magicpro97.za002launcher.detect.WarnLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

    /** fg/bg as the composables pair them; [Home] and [launcherPalette] are the only palettes. */
    private val pairs = listOf(
        // Everything on the launcher's navy surface (the app card is measured per theme below).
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

    /**
     * The card follows the launcher palette for the active theme, and the label ink follows the
     * card: dark system theme must NOT keep the light card the owner reported as the bug.
     */
    @Test
    fun appCardFollowsTheThemeAndItsTextStaysReadable() {
        val light = launcherPalette(night = false)
        val dark = launcherPalette(night = true)

        // A constant card colour is exactly the regression: both themes must differ.
        assertNotEquals(
            "app card must change with the theme, not be a pinned constant",
            light.appCard, dark.appCard,
        )
        // Dark takes the launcher's own background; light is the app's white surface.
        assertEquals(dark.background, dark.appCard)
        assertEquals(Color.White, light.appCard)

        // Ink is derived from the card, and flips with it.
        assertEquals(Color.Black, inkOn(light.appCard))
        assertEquals(Color.White, inkOn(dark.appCard))

        for ((name, palette) in listOf("light" to light, "dark" to dark)) {
            val card = palette.appCard
            val label = inkOn(card).contrastOn(card)
            assertTrue("$name label on card: ${"%.2f".format(label)}:1 < 4.5:1", label >= text)
            // Page dots: active ink, inactive the same ink at half alpha over the card (graphics).
            val inactive = blended(inkOn(card).copy(alpha = 0.5f), card).contrastOn(card)
            assertTrue("$name active page dot: ${"%.2f".format(label)}:1 < 3:1", label >= large)
            assertTrue("$name inactive page dot: ${"%.2f".format(inactive)}:1 < 3:1", inactive >= large)
        }
    }

    /** The old hardcoded ink: fine on the light card, unreadable once the card goes dark. */
    @Test
    fun aHardcodedLabelColourWouldFailOnTheDarkCard() {
        val oldInk = Color(0xFF4A4A4A)
        assertTrue(oldInk.contrastOn(launcherPalette(night = false).appCard) >= 4.5)
        assertTrue(oldInk.contrastOn(launcherPalette(night = true).appCard) < 4.5)
    }

    /**
     * The light theme the owner asked for: a light surface with dark chrome ink, not navy with one
     * white card on it. Text on the surface and on the card must clear AA; the accent is large text.
     */
    @Test
    fun lightThemeIsLightAndItsChromeClearsAa() {
        val day = launcherPalette(night = false)
        assertTrue(
            "light background must be a light surface, not navy",
            relativeLuminance(day.background.rgb()) > 0.6,
        )
        val checks = listOf(
            Pair("ink on light background", day.ink, day.background, text),
            Pair("dim ink on light background", day.inkDim, day.background, text),
            Pair("ink on a light panel", day.ink, day.panel, text),
            Pair("label on the light card", day.onCard, day.appCard, text),
            Pair("gear / AC green on light background", day.green, day.background, large),
            Pair("accent blue on light background", day.accent, day.background, text),
            Pair("info blue on light background", day.info, day.background, text),
            Pair("amber on light background", day.amber, day.background, large),
            Pair("danger red on light background", day.danger, day.background, text),
            Pair("active rail icon on Home.blue", inkOn(Home.blue), Home.blue, text),
        )
        val failures = checks.mapNotNull { p ->
            val ratio = p.fg.contrastOn(p.bg)
            if (ratio >= p.min) null else "${p.what}: ${"%.2f".format(ratio)}:1 < ${p.min}:1"
        }
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())
    }

    /** The night theme keeps the chrome it had before the palette grew fields. */
    @Test
    fun nightThemeKeepsTheOldChrome() {
        val night = launcherPalette(night = true)
        assertEquals(Home.navy, night.background)
        assertEquals(Home.fg, night.ink)
        assertEquals(Home.dim, night.inkDim)
        assertEquals(Home.green, night.green)
        assertEquals(Home.pill, night.panel)
        assertEquals(Home.snow, night.glyph)
    }

    /**
     * Glyphs (snowflake, battery, chevrons, cloud, sun) are graphics, so AA for graphics is 3:1.
     * The light cloud literal was #D8DCE3 at 1.21:1 — white on white, the owner's bug.
     */
    @Test
    fun chromeGlyphsClearGraphicsAaInBothThemes() {
        val checks = launcherPalette(night = false).let { day ->
            listOf(
                Pair("ink on light panel", day.ink, day.panel, text),
                Pair("dim ink on light panel", day.inkDim, day.panel, text),
                Pair("glyph on light background", day.glyph, day.background, large),
                Pair("glyph on light panel", day.glyph, day.panel, large),
                Pair("sun on light background", day.sun, day.background, large),
            )
        } + launcherPalette(night = true).let { night ->
            listOf(
                Pair("glyph on navy", night.glyph, night.background, large),
                Pair("sun on navy", night.sun, night.background, large),
            )
        }
        val failures = checks.mapNotNull { p ->
            val ratio = p.fg.contrastOn(p.bg)
            if (ratio >= p.min) null else "${p.what}: ${"%.2f".format(ratio)}:1 < ${p.min}:1"
        }
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())

        // A light literal cannot come back as the glyph: the day glyph must be dark, not white-ish.
        assertTrue("light glyph must be dark ink", relativeLuminance(launcherPalette(false).glyph.rgb()) < 0.4)
    }

    /**
     * The lane-state and detector-warning labels ride their own colour as a fill on either theme, so
     * what has to hold is the ink picked for that fill, not the fill's contrast with the surface.
     */
    @Test
    fun colouredChipLabelsClearAaOnTheirOwnFill() {
        val fills = listOf(
            Color(OverlayRenderer.LANE_HOLD),
            Color(OverlayRenderer.LANE_DRIFT),
            Color(OverlayRenderer.LANE_OVER),
            Color(OverlayRenderer.colorFor(WarnLevel.YELLOW)),
            Color(OverlayRenderer.colorFor(WarnLevel.ORANGE)),
            Color(OverlayRenderer.colorFor(WarnLevel.RED)),
        )
        val failures = fills.mapNotNull { fill ->
            val ratio = inkOn(fill).contrastOn(fill)
            if (ratio >= text) null else "${fill.value.toString(16)}: ${"%.2f".format(ratio)}:1 < 4.5:1"
        }
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())
    }

    /** [fg] at its own alpha painted over [bg], i.e. what the screen really shows. */
    private fun blended(fg: Color, bg: Color): Color {
        val a = fg.alpha
        return Color(
            red = fg.red * a + bg.red * (1 - a),
            green = fg.green * a + bg.green * (1 - a),
            blue = fg.blue * a + bg.blue * (1 - a),
        )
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
