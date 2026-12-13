package com.magicpro97.za002launcher

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Home geometry, read pixel by pixel off docs/reference/target-home-1600x720.png - the owner's
 * screenshot of the real unit. The panel runs at density 160, so 1 px in that PNG is 1 dp here.
 *
 * Five panes, left to right: 96 rail, 464 app grid, 480 car status, 464 widgets, 96 rail, with a
 * 1 px seam between them; the widget column splits 179 / 179 / 360 the same way.
 */
internal object Home {
    const val RAIL = 96
    const val GRID = 464
    const val CAR = 480
    const val COL = 464

    /** The full panel height; the pane runs edge to edge, y = 0..[H]. */
    const val H = 720

    /** Panel width. Right of the car pane sits the widget column, which one app can take whole. */
    const val W = 1600

    /** Status strip above the light app card, inside the grid pane. */
    const val STATUS = 60
    const val CARD_INSET = 4
    const val CARD_W = 456

    const val ICON = 65
    const val CELL_W = 109
    const val CELL_H = 156

    /** The app list is pages of 4 x 4 cells. */
    const val COLS = 4
    const val PAGE_TOP = 34

    /** Widget cards down the right column: time+weather, media, calendar. */
    const val CARD_A = 179
    const val CARD_B = 179
    const val CARD_C = 360

    /** The drawn card column: the three cards stacked, which is 2 px short of [H] by design. */
    const val COLUMN_H = CARD_A + CARD_B + CARD_C

    /** Rail icon centres, measured from the screenshot. */
    val LEFT_RAIL_Y = intArrayOf(76, 182, 297, 411, 526, 641)
    val RIGHT_RAIL_Y = intArrayOf(126, 285)

    val navy = Color(0xFF19233A)
    val seam = Color(0xFF101D2F)

    val fg = Color(0xFFE6E8EC)
    val dim = Color(0xFF9AA1AF)
    val green = Color(0xFF23B351)

    /** Telltales and the thermometer on [navy]: 3.9:1, AA for graphics (0xC0282F was 2.7:1). */
    val red = Color(0xFFE04A4F)
    val blue = Color(0xFF2A6D9C)
    val pill = Color(0xFF3E4759)

    /** Glyph-only tints, on [navy]: snowflake, calendar chevron, humidity drop, battery outline. */
    val snow = Color(0xFFD6D8DC)
    val chevron = Color(0xFF8D929D)
    val humidity = Color(0xFF3C81B0)
    val battery = Color(0xFFB9BEC6)

    /** The plate under the car, 22sp bold on [navy]. */
    val plateText = Color(0xFFEDEFF2)

    val VI_WEEKDAY = listOf("Thứ 2", "Thứ 3", "Thứ 4", "Thứ 5", "Thứ 6", "Thứ 7", "Chủ nhật")
    val CAL_HEADER = listOf("CN", "T2", "T3", "T4", "T5", "T6", "T7")
}

/**
 * The launcher's palette for the active theme: the pane surface and the app-list card that sits on
 * it, from one source so the list cannot drift from the rest of the launcher.
 */
@Immutable
internal class LauncherPalette(
    val background: Color,
    val appCard: Color,
    val ink: Color,
    val inkDim: Color,
    val green: Color,
    val panel: Color,
    val glyph: Color,
    val sun: Color,
) {
    /** Ink for the app card, picked by its luminance instead of guessed per theme. */
    val onCard: Color = inkOn(appCard)

    /** Ink for a fixed accent fill (the blue climate pill), which both themes keep. */
    val onAccent: Color = Color.White
}

internal fun launcherPalette(night: Boolean): LauncherPalette = if (night) NIGHT else DAY

private val DAY = LauncherPalette(
    background = Color(0xFFEDF1F7),
    appCard = Color.White,
    ink = inkOn(Color(0xFFEDF1F7)),
    inkDim = Color(0xFF4A5568),
    green = Color(0xFF11702F),
    panel = Color(0xFFD9E1EC),
    glyph = Color(0xFF4A5568),
    sun = Color(0xFFB45309),
)

private val NIGHT = LauncherPalette(
    background = Home.navy,
    appCard = Home.navy,
    ink = Home.fg,
    inkDim = Home.dim,
    green = Home.green,
    panel = Home.pill,
    glyph = Home.snow,
    sun = Color(0xFFF2C94C),
)

/** CompositionLocal exposing the active [LauncherPalette] to all composables (Compose theming guide). */
internal val LocalLauncherPalette = staticCompositionLocalOf { NIGHT }

/**
 * App-wide theme wrapper combining Material 3 [MaterialTheme] (so dialogs, text fields and buttons
 * match light/dark surfaces automatically) with [LocalLauncherPalette].
 */
@Composable
internal fun Za002Theme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    val palette = launcherPalette(darkTheme)
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.green,
            onPrimary = Color.White,
            background = palette.background,
            onBackground = palette.ink,
            surface = Color(0xFF1F2B45),
            onSurface = palette.ink,
            surfaceVariant = palette.panel,
            onSurfaceVariant = palette.inkDim,
        )
    } else {
        lightColorScheme(
            primary = palette.green,
            onPrimary = Color.White,
            background = palette.background,
            onBackground = palette.ink,
            surface = Color.White,
            onSurface = palette.ink,
            surfaceVariant = palette.panel,
            onSurfaceVariant = palette.inkDim,
        )
    }
    CompositionLocalProvider(LocalLauncherPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}
