package com.magicpro97.za002launcher.ui

import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * WCAG 2.1 colour maths, kept pure so the palette can be measured by a JVM unit test instead of by
 * an eye on the car. See https://www.w3.org/TR/WCAG21/#dfn-relative-luminance and
 * https://www.w3.org/TR/WCAG21/#dfn-contrast-ratio.
 */

/** An sRGB colour's 8-bit channels (alpha dropped). `roundToInt` because 0x70/255f*255f is 111.99. */
internal fun Color.rgb(): Int =
    ((red * 255).roundToInt() shl 16) or ((green * 255).roundToInt() shl 8) or (blue * 255).roundToInt()

private fun channel(c: Int): Double {
    val s = c / 255.0
    return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
}

/** Relative luminance, 0.0 (black) to 1.0 (white). */
internal fun relativeLuminance(rgb: Int): Double =
    0.2126 * channel(rgb shr 16 and 0xFF) +
        0.7152 * channel(rgb shr 8 and 0xFF) +
        0.0722 * channel(rgb and 0xFF)

/** Contrast ratio of two opaque colours, 1.0 .. 21.0. Order does not matter. */
internal fun contrastRatio(a: Int, b: Int): Double {
    val la = relativeLuminance(a)
    val lb = relativeLuminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

/** Contrast of this colour drawn on [background]. */
internal fun Color.contrastOn(background: Color): Double = contrastRatio(rgb(), background.rgb())

/**
 * Ink for text drawn on [card], chosen by the card's luminance so a palette change moves the text
 * with it: black or white, whichever [contrastOn] scores higher. The max of those two extremes is
 * >= 4.58:1 on any background, so a small label always clears AA no matter what the card becomes.
 */
internal fun inkOn(card: Color): Color =
    if (Color.Black.contrastOn(card) >= Color.White.contrastOn(card)) Color.Black else Color.White
