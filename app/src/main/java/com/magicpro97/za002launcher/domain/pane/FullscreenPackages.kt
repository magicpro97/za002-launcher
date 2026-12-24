package com.magicpro97.za002launcher.domain.pane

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
