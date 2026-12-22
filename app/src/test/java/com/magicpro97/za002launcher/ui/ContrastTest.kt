package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.Home
import androidx.compose.ui.graphics.Color
import com.magicpro97.za002launcher.detect.OverlayRenderer
import com.magicpro97.za002launcher.domain.adas.WarnLevel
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

    private val labelPairs = listOf(
        LauncherPalette::onCard to LauncherPalette::appCard,
        LauncherPalette::onAccent to LauncherPalette::actionFill,
        LauncherPalette::onDanger to LauncherPalette::danger,
    )

    @Test
    fun everyOnColourHasAContrastPair() {
        val tokens = LauncherPalette::class.java.declaredFields.map { it.name }
            .filter { it.matches(Regex("on[A-Z].*")) }.toSet()
        assertEquals(tokens, labelPairs.map { it.first.name }.toSet())
    }

    private val text = 4.5
    private val large = 3.0

    @Test
    fun launcherContrastTable() {
        println("| Mode | Pair | Foreground | Background | WCAG | Minimum |")
        println("| --- | --- | --- | --- | ---: | ---: |")
        for (night in listOf(false, true)) {
            val p = launcherChromePalette(night)
            val mode = if (night) "NIGHT" else "DAY"
            val pairs = listOf(
                Pair("Primary / home", p.ink, p.background, 7.0),
                Pair("Primary / panel", p.ink, p.panel, 7.0),
                Pair("Secondary / home", p.inkDim, p.background, text),
                Pair("Secondary / panel", p.inkDim, p.panel, text),
                Pair("Warning border / home", p.amber, p.background, large),
                Pair("Warning border / banner", p.amber, p.panel, large),
                Pair("Danger border / home", p.danger, p.background, large),
                Pair("Danger border / banner", p.danger, p.panel, large),
            ) + labelPairs.map { (ink, fill) ->
                Pair("${ink.name} / ${fill.name}", ink.get(p), fill.get(p),
                    if (ink == LauncherPalette::onCard) 7.0 else text)
            }
            for (pair in pairs) {
                val ratio = pair.fg.contrastOn(pair.bg)
                println(String.format(
                    java.util.Locale.ROOT, "| %s | %s | #%06X | #%06X | %.2f:1 | %.1f:1 |",
                    mode, pair.what, pair.fg.rgb(), pair.bg.rgb(), ratio, pair.min,
                ))
                assertTrue("$mode ${pair.what}: $ratio < ${pair.min}", ratio >= pair.min)
                if (night) assertTrue("$mode ${pair.what}: glare ratio $ratio > 15", ratio <= 15.0)
            }
        }
    }

    /**
     * The card follows the launcher palette for the active theme, and the label ink follows the
     * card: night mode must NOT keep the light card the owner reported as the bug.
     */
    @Test
    fun appCardFollowsTheThemeAndItsTextStaysReadable() {
        val light = launcherChromePalette(night = false)
        val dark = launcherChromePalette(night = true)

        // A constant card colour is exactly the regression: both themes must differ.
        assertNotEquals(
            "app card must change with the theme, not be a pinned constant",
            light.appCard, dark.appCard,
        )
        // Dark takes the launcher's own background; light is the app's white surface.
        assertEquals(dark.background, dark.appCard)
        assertEquals(Color.White, light.appCard)

        for ((name, palette) in listOf("light" to light, "dark" to dark)) {
            val card = palette.appCard
            val label = palette.onCard.contrastOn(card)
            assertTrue("$name label on card: ${"%.2f".format(label)}:1 < 4.5:1", label >= text)
            // Page dots: active ink, inactive the same ink at half alpha over the card (graphics).
            val inactive = blended(palette.onCard.copy(alpha = 0.5f), card).contrastOn(card)
            assertTrue("$name active page dot: ${"%.2f".format(label)}:1 < 3:1", label >= large)
            assertTrue("$name inactive page dot: ${"%.2f".format(inactive)}:1 < 3:1", inactive >= large)
        }
    }

    /** The old hardcoded ink: fine on the light card, unreadable once the card goes dark. */
    @Test
    fun aHardcodedLabelColourWouldFailOnTheDarkCard() {
        val oldInk = Color(0xFF4A4A4A)
        assertTrue(oldInk.contrastOn(launcherChromePalette(night = false).appCard) >= 4.5)
        assertTrue(oldInk.contrastOn(launcherChromePalette(night = true).appCard) < 4.5)
    }

    /**
     * The light theme the owner asked for: a light surface with dark chrome ink, not navy with one
     * white card on it. Text on the surface and on the card must clear AA; the accent is large text.
     */
    @Test
    fun lightThemeIsLightAndItsChromeClearsAa() {
        val day = launcherChromePalette(night = false)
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

    /**
     * Glyphs (snowflake, battery, chevrons, cloud, sun) are graphics, so AA for graphics is 3:1.
     * The light cloud literal was #D8DCE3 at 1.21:1 — white on white, the owner's bug.
     */
    @Test
    fun chromeGlyphsClearGraphicsAaInBothThemes() {
        val checks = launcherChromePalette(night = false).let { day ->
            listOf(
                Pair("ink on light panel", day.ink, day.panel, text),
                Pair("dim ink on light panel", day.inkDim, day.panel, text),
                Pair("glyph on light background", day.glyph, day.background, large),
                Pair("glyph on light panel", day.glyph, day.panel, large),
                Pair("sun on light background", day.sun, day.background, large),
            )
        } + launcherChromePalette(night = true).let { night ->
            listOf(
                Pair("glyph on night background", night.glyph, night.background, large),
                Pair("sun on night background", night.sun, night.background, large),
            )
        }
        val failures = checks.mapNotNull { p ->
            val ratio = p.fg.contrastOn(p.bg)
            if (ratio >= p.min) null else "${p.what}: ${"%.2f".format(ratio)}:1 < ${p.min}:1"
        }
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())

        // A light literal cannot come back as the glyph: the day glyph must be dark, not white-ish.
        assertTrue("light glyph must be dark ink", relativeLuminance(launcherChromePalette(false).glyph.rgb()) < 0.4)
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