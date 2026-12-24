package com.magicpro97.za002launcher.domain.pane

import com.magicpro97.za002launcher.domain.CAR_SETTINGS_PACKAGE

/**
 * Packages that depend heavily on full-screen soft-keyboard (IME) input or have Android 10
 * freeform focusability quirks (`com.termux` F-Droid uses `targetSdkVersion=28` + custom
 * `TerminalView` input; `com.android.settings` has multi-pane forms/search).
 *
 * A normal tap in the App Grid launches these full-screen automatically; long-pressing any tile
 * still places the app into a floating side slot when explicitly desired.
 */
internal val FULLSCREEN_PREFERRED_PACKAGES: Set<String> = setOf(
    "com.termux",
    "com.android.settings",
)

/**
 * Packages that must ALWAYS launch full-screen (`PaneLaunchMode.FULLSCREEN`) with zero launch
 * bounds (`464×656` floating panes are unusable for 360 surround cameras and automotive DSP/EQ
 * consoles on 1600×720 head units).
 */
internal val ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES: Set<String> = setOf(
    "ivicar.cn.ivicaravm",
    "com.auto.hcamera",
    "com.hcn.avm",
    "com.tmas.camera360",
)

internal val ALWAYS_FULLSCREEN_AUDIO_EQ_PACKAGES: Set<String> = setOf(
    "com.hcn.autoeq",
    "com.hcn.dsp",
    "com.hcn.sound",
    "com.hcn.eq",
    "com.tmas.dsp",
    "com.tmas.eq",
    "com.android.musicfx",
    "com.syu.eq",
    "com.ts.eq",
)

internal val ALWAYS_FULLSCREEN_VEHICLE_SETTINGS_PACKAGES: Set<String> = setOf(
    CAR_SETTINGS_PACKAGE,
)

internal val ALWAYS_FULLSCREEN_PACKAGES: Set<String> =
    ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES +
        ALWAYS_FULLSCREEN_AUDIO_EQ_PACKAGES +
        ALWAYS_FULLSCREEN_VEHICLE_SETTINGS_PACKAGES

/**
 * Returns `true` when [packageName] must ALWAYS open full-screen (Camera 360 apps, Audio/EQ/DSP
 * consoles, vendor Car Settings, or any user/resolved package passed in [extraFullscreenPackages]).
 */
internal fun isAlwaysFullscreenPackage(
    packageName: String?,
    extraFullscreenPackages: Set<String> = emptySet(),
): Boolean {
    val clean = packageName?.trim().orEmpty()
    if (clean.isEmpty()) return false
    return clean in ALWAYS_FULLSCREEN_PACKAGES || clean in extraFullscreenPackages
}

/**
 * Returns `true` when [packageName] must NEVER be persisted into floating-pane state
 * (`activePaneApp` / `leftPaneApp` / `rightPaneApp`) or launched by `auto-restore`:
 * covers every [isAlwaysFullscreenPackage] (including `ivicar.cn.ivicaravm`, `com.hcn.autoeq`,
 * `com.hcn.autosetting`, fullscreen quick-slot apps) plus [FULLSCREEN_PREFERRED_PACKAGES]
 * (`com.termux`, `com.android.settings`).
 */
internal fun isAutoRestoreBlockedPackage(
    packageName: String?,
    extraFullscreenPackages: Set<String> = emptySet(),
): Boolean {
    val clean = packageName?.trim().orEmpty()
    if (clean.isEmpty()) return false
    return isAlwaysFullscreenPackage(clean, extraFullscreenPackages) || clean in FULLSCREEN_PREFERRED_PACKAGES
}
