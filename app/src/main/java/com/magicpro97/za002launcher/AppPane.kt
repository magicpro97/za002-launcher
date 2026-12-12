package com.magicpro97.za002launcher

import android.app.ActivityOptions
import android.graphics.Rect
import kotlin.math.roundToInt

/** `WindowConfiguration.WINDOWING_MODE_FREEFORM`, @hide on the SDK stubs. */
private const val WINDOWING_MODE_FREEFORM = 5

/**
 * Puts [options] into the freeform windowing mode, the half a bounds-only launch is missing: some
 * images ignore `setLaunchBounds` unless the mode is named too and the app then opens full screen.
 * The setter is @hide, so it is reflected; the verdict is returned verbatim for the probe log.
 */
internal fun ActivityOptions.applyFreeformMode(): String = runCatching {
    ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
        .invoke(this, WINDOWING_MODE_FREEFORM)
    "freeform"
}.getOrElse { "none ${it.javaClass.simpleName}" }

/**
 * Pane geometry in physical pixels, for the freeform window an app opens in. [Home] geometry is in
 * dp at the panel's density (160 on the unit), and `setLaunchBounds` wants real pixels, so scale by
 * the running display's density rather than assuming the unit's.
 *
 * ponytail: the embedded path (`android.app.ActivityView`, @SystemApi) is gone. Its StateCallback is
 * an abstract class, so the Proxy this launcher built could never be its callback -
 * `IllegalArgumentException: ActivityView.StateCallback is not interface` - and a hidden-API class
 * is blocked anyway. Apps open as a system freeform window (the stock HLauncher's own path) or full
 * screen; add an embed path back only with a real StateCallback subclass.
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
