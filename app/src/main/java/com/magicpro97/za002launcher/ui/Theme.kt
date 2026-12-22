package com.magicpro97.za002launcher.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.magicpro97.za002launcher.domain.Home

// Fixed artwork/overlay colors for the camera paths, independent of launcher chrome. Compose types, so
// they stay in ui as extensions on domain.Home and every call site still reads Home.navy.
internal val Home.navy: Color get() = Color(0xFF19233A)
internal val Home.green: Color get() = Color(0xFF23B351)
internal val Home.red: Color get() = Color(0xFFE04A4F)
internal val Home.blue: Color get() = Color(0xFF2A6D9C)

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