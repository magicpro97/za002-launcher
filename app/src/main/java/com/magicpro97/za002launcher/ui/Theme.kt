package com.magicpro97.za002launcher.ui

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

    /** Status strip above the light app card (left) and RightPaneHeaderStrip (right). */
    const val STATUS = 64
    const val PANE_H = H - STATUS
    const val CARD_INSET = 4
    const val CARD_W = 456

    const val ICON = 65
    const val CELL_W = 109
    const val CELL_H = 156

    /** The app list is pages of 4 x 4 cells. */
    const val COLS = 4
    const val PAGE_TOP = 34

    /** Widget cards down the right column below the 64 dp header strip: time+weather, media, calendar. */
    const val CARD_A = 148
    const val CARD_B = 154
    const val CARD_C = 354

    /** The drawn widget column below the 64 dp RightPaneHeaderStrip: 148 + 154 + 354 = 656 dp. */
    const val COLUMN_H = CARD_A + CARD_B + CARD_C

    /** Rail icon centres, evenly distributed across the 720 dp height (>=48 dp automotive hit targets). */
    val LEFT_RAIL_Y = intArrayOf(76, 182, 297, 411, 526, 641)

    /** Right-rail button height (dp): 64 dp (>=64 dp touch target) across 5 actions + 200 dp volume rocker. */
    const val RIGHT_RAIL_BTN_H = 64

    /** Right-rail 5 button centres: GRID, SWAP_PANE, EXPAND_PANE, CLOSE_PANE, RADIO (y = 20..384 dp). */
    val RIGHT_RAIL_Y = intArrayOf(50, 126, 202, 278, 354)

    /** Right-rail dual volume rocker top Y and height (y = 414..614 dp; 36 dp clear above default 360 bubble). */
    const val RIGHT_RAIL_VOL_TOP = 414
    const val RIGHT_RAIL_VOL_H = 200

    // Fixed artwork/overlay colors for the camera paths, independent of launcher chrome.
    val navy = Color(0xFF19233A)
    val green = Color(0xFF23B351)
    val red = Color(0xFFE04A4F)
    val blue = Color(0xFF2A6D9C)

    val VI_WEEKDAY = listOf("Thứ 2", "Thứ 3", "Thứ 4", "Thứ 5", "Thứ 6", "Thứ 7", "Chủ nhật")
    val CAL_HEADER = listOf("CN", "T2", "T3", "T4", "T5", "T6", "T7")
}

/** Launcher chrome tokens; camera imagery and OEM/road-sign graphics keep their own colors. */
@Immutable
internal class LauncherPalette(
    val isNight: Boolean,
    val background: Color,
    val appCard: Color,
    val ink: Color,
    val inkDim: Color,
    val green: Color,
    val panel: Color,
    val glyph: Color,
    val seam: Color,
    val accent: Color,
    val info: Color,
    val amber: Color,
    val danger: Color,
    val actionFill: Color,
    val onAccent: Color,
    val track: Color,
    val calendarHighlight: Color,
    val thumbnailBackdrop: Color,
) {
    val onCard = ink
    val cutout = background
    val sun = amber
    val onDanger = if (isNight) background else onAccent
}

internal fun launcherChromePalette(night: Boolean): LauncherPalette = if (night) NIGHT else DAY

// Keep the OEM camera overlays on their existing system-theme colors without routing launcher
// preferences through their rendering or handoff paths.
internal data class CameraOverlayColors(val amber: Color, val danger: Color, val green: Color)

private val CAMERA_OVERLAY_NIGHT = CameraOverlayColors(Color(0xFFF59E0B), Home.red, Home.green)

internal fun launcherPalette(night: Boolean): CameraOverlayColors =
    if (night) CAMERA_OVERLAY_NIGHT else CAMERA_OVERLAY_DAY

private val DAY = LauncherPalette(
    isNight = false,
    background = Color(0xFFEDF1F7),
    appCard = Color.White,
    ink = Color.Black,
    inkDim = Color(0xFF4A5568),
    green = Color(0xFF11702F),
    panel = Color(0xFFD9E1EC),
    glyph = Color(0xFF4A5568),
    seam = Color(0xFFCBD5E1),
    accent = Color(0xFF1D4ED8),
    info = Color(0xFF0369A1),
    amber = Color(0xFFB45309),
    danger = Color(0xFFC81E2B),
    actionFill = Home.blue,
    onAccent = Color.White,
    track = Color(0xFFE6ECF4),
    calendarHighlight = Color(0x332E7BD6),
    thumbnailBackdrop = Color(0xCC0B1221),
)

private val CAMERA_OVERLAY_DAY = CameraOverlayColors(DAY.amber, DAY.danger, DAY.green)

private val NIGHT_BACKGROUND = Color(0xFF16181B)
private val NIGHT_INK = Color(0xFFE8EAED)
private val NIGHT_DIM = Color(0xFFA9AFB8)
private val NIGHT_PANEL = Color(0xFF24272B)
private val NIGHT_YELLOW = Color(0xFFF2C94C)

private val NIGHT = LauncherPalette(
    isNight = true,
    background = NIGHT_BACKGROUND,
    appCard = NIGHT_BACKGROUND,
    ink = NIGHT_INK,
    inkDim = NIGHT_DIM,
    green = NIGHT_INK,
    panel = NIGHT_PANEL,
    glyph = NIGHT_DIM,
    seam = Color(0xFF101216),
    accent = NIGHT_INK,
    info = NIGHT_DIM,
    amber = NIGHT_YELLOW,
    danger = Color(0xFFFF7478),
    actionFill = Color(0xFF42464B),
    onAccent = NIGHT_INK,
    track = NIGHT_PANEL,
    calendarHighlight = NIGHT_PANEL,
    thumbnailBackdrop = NIGHT_BACKGROUND.copy(alpha = 0.8f),
)

internal val LocalLauncherPalette = staticCompositionLocalOf { NIGHT }

@Composable
internal fun Za002Theme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val palette = launcherChromePalette(darkTheme)
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.ink,
            onPrimary = palette.background,
            primaryContainer = palette.actionFill,
            onPrimaryContainer = palette.onAccent,
            inversePrimary = palette.background,
            secondary = palette.inkDim,
            onSecondary = palette.background,
            secondaryContainer = palette.actionFill,
            onSecondaryContainer = palette.onAccent,
            tertiary = palette.inkDim,
            onTertiary = palette.background,
            tertiaryContainer = palette.actionFill,
            onTertiaryContainer = palette.onAccent,
            error = palette.danger,
            onError = palette.onDanger,
            errorContainer = palette.panel,
            onErrorContainer = palette.danger,
            background = palette.background,
            onBackground = palette.ink,
            surface = palette.appCard,
            onSurface = palette.ink,
            surfaceVariant = palette.panel,
            onSurfaceVariant = palette.inkDim,
            inverseSurface = palette.inkDim,
            inverseOnSurface = palette.background,
            outline = palette.inkDim,
            outlineVariant = palette.actionFill,
            surfaceTint = palette.background,
            surfaceBright = palette.panel,
            surfaceDim = palette.background,
            surfaceContainerLowest = palette.background,
            surfaceContainerLow = palette.background,
            surfaceContainer = palette.panel,
            surfaceContainerHigh = palette.panel,
            surfaceContainerHighest = palette.actionFill,
        )
    } else {
        lightColorScheme(
            primary = palette.green,
            onPrimary = palette.onAccent,
            background = palette.background,
            onBackground = palette.ink,
            surface = palette.appCard,
            onSurface = palette.ink,
            surfaceVariant = palette.panel,
            onSurfaceVariant = palette.inkDim,
        )
    }
    CompositionLocalProvider(LocalLauncherPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}