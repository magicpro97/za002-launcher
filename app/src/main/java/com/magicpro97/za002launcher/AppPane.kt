package com.magicpro97.za002launcher

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.provider.Settings
import kotlin.math.roundToInt

/** `WindowConfiguration.WINDOWING_MODE_FREEFORM`, @hide on the SDK stubs. */
internal const val WINDOWING_MODE_FREEFORM = 5

/** `WindowConfiguration.WINDOWING_MODE_PINNED`, @hide: the mode a Picture-in-Picture window lives in. */
internal const val WINDOWING_MODE_PINNED = 2

/**
 * `ActivityInfo.FLAG_SUPPORTS_PICTURE_IN_PICTURE`: the app said `android:supportsPictureInPicture`.
 * The platform stubs hide the constant, so it is measured: on emulator-5554 (API 33) this app's PiP
 * activity reports flags 0x410200 and com.android.settings (no PiP) 0x310200 - the differing bit.
 */
internal const val FLAG_SUPPORTS_PICTURE_IN_PICTURE = 0x00400000

/**
 * Asks [options] for `windowingMode` through the @hide `setLaunchWindowingMode`, the half a
 * bounds-only launch is missing: some images ignore `setLaunchBounds` unless the mode is named too
 * and the app then opens full screen. The setter is @hide, so it is reflected; the verdict is
 * returned verbatim for the probe log.
 */
internal fun ActivityOptions.applyPaneMode(windowingMode: Int): String = runCatching {
    ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
        .invoke(this, windowingMode)
    "ok"
}.getOrElse { "none ${it.javaClass.simpleName}" }

/** The `pane mode=` name for [windowingMode]. */
internal fun paneModeName(windowingMode: Int): String =
    if (windowingMode == WINDOWING_MODE_PINNED) "pip" else "freeform"

/** Whether this image still has the @hide `setLaunchWindowingMode` a bounds-only pane needs. */
internal fun hasLaunchWindowingMode(): Boolean = runCatching {
    ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
}.isSuccess

/**
 * Freeform is a global switch. The launcher asks for WRITE_SECURE_SETTINGS so it can flip the
 * switch itself instead of asking the owner for adb, but a normal install is refused and then the
 * read-back stays 0 - which is exactly what the unit reports (`ro.build.characteristics=default`,
 * no `android.software.freeform_window_management`).
 *
 * ponytail: runtime write, no recovery if a ROM drops freeform from config_freeformWindows; that
 * case still reads back 0 and the caller falls back to the PiP window or full screen.
 */
internal fun freeformOn(context: Context): Boolean = runCatching {
    // The pair the stock launcher sets together: without it an app that is not resizable ignores
    // the bounds and opens full screen.
    for (key in arrayOf("enable_freeform_support", "force_resizable_activities")) {
        if (Settings.Global.getInt(context.contentResolver, key, 0) == 0) {
            Settings.Global.putInt(context.contentResolver, key, 1)
        }
    }
    Settings.Global.getInt(context.contentResolver, "enable_freeform_support", 0) != 0
}.getOrDefault(false)

/**
 * The windowing mode one pane launch can ask for, and why it cannot be a pane at all (`mode` null).
 *
 * Freeform when the ROM really took the switch and the @hide setter is there. Otherwise the unit's
 * own Picture-in-Picture window: [PackageManager.FEATURE_PICTURE_IN_PICTURE] is on the ZA002
 * (`pm list features`) even though freeform is not, and the pane app owns its
 * `PictureInPictureParams` - `enterPictureInPictureMode` only ever moves the calling activity, so a
 * launcher can ask the window manager for the pinned mode and nothing more.
 */
internal fun paneMode(context: Context, component: ComponentName): Pair<Int?, String> {
    val pm = context.packageManager
    return paneModeFor(
        freeform = freeformOn(context) && hasLaunchWindowingMode(),
        pipFeature = pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE),
        flags = runCatching { pm.getActivityInfo(component, 0).flags }.getOrNull(),
    )
}

/** [paneMode] without the platform lookups, so the decision itself is what the test pins down. */
internal fun paneModeFor(freeform: Boolean, pipFeature: Boolean, flags: Int?): Pair<Int?, String> = when {
    freeform -> WINDOWING_MODE_FREEFORM to "freeform on"
    !pipFeature -> null to "freeform off no pip feature"
    flags == null -> null to "freeform off no activity"
    flags and FLAG_SUPPORTS_PICTURE_IN_PICTURE == 0 ->
        null to "freeform off no supportsPictureInPicture flags=0x${flags.toString(16)}"
    else -> WINDOWING_MODE_PINNED to "freeform off"
}

/**
 * Pane geometry in physical pixels, for the window an app opens in. [Home] geometry is in dp at the
 * panel's density (160 on the unit), and `setLaunchBounds` wants real pixels, so scale by the
 * running display's density rather than assuming the unit's.
 *
 * ponytail: the embedded path (`android.app.ActivityView`, @SystemApi) is gone. Its StateCallback is
 * an abstract class, so the Proxy this launcher built could never be its callback -
 * `IllegalArgumentException: ActivityView.StateCallback is not interface` - and a hidden-API class
 * is blocked anyway. Apps open as a freeform window (the stock HLauncher's own path), as a PiP
 * window when the ROM has no freeform, or full screen; add an embed path back only with a real
 * StateCallback subclass.
 */

/**
 * Pane geometry helpers. The grid pane: [paneEdges] is x from the rail's right edge to the grid's,
 * y over the whole panel height - the same rect the Compose pane occupies, so the window lands on
 * the empty column and the rail/chrome stay visible around it. [columnEdges] is the widget column.
 */
internal fun paneEdges(density: Float): IntArray = intArrayOf(
    (Home.RAIL * density).roundToInt(),
    0,
    ((Home.RAIL + Home.GRID) * density).roundToInt(),
    (Home.H * density).roundToInt(),
)

/** [paneEdges] as the Rect `setLaunchBounds` takes. */
internal fun paneBounds(density: Float): Rect =
    paneEdges(density).let { Rect(it[0], it[1], it[2], it[3]) }

/**
 * The widget column in physical pixels: the same rect the Compose widget column occupies
 * (`Home.RAIL + Home.GRID + Home.CAR` wide, [Home.COL] across, full height), so an app opened from
 * the grid takes that column whole and the car pane stays visible beside it.
 * Same density scaling as [paneEdges].
 */
internal fun columnEdges(density: Float): IntArray = intArrayOf(
    ((Home.RAIL + Home.GRID + Home.CAR) * density).roundToInt(),
    0,
    ((Home.RAIL + Home.GRID + Home.CAR + Home.COL) * density).roundToInt(),
    (Home.COLUMN_H * density).roundToInt(),
)

/** [columnEdges] as the Rect `setLaunchBounds` takes. */
internal fun columnBounds(density: Float): Rect =
    columnEdges(density).let { Rect(it[0], it[1], it[2], it[3]) }
