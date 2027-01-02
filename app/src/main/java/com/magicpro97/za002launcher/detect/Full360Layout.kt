package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.camera.CameraViewAngle

/** How the full screen is divided. The angle [CameraViewAngle.ALL_4] is one picture and ignores this. */
internal enum class Full360View { SPLIT, SINGLE, WHEELS, SIDES }

internal data class CameraPane(val angle: CameraViewAngle, val rect: RegionRect)

/** Where the pictures go: the four-camera [surround] picture and the single [cameras]. */
internal data class Full360Panes(val surround: RegionRect?, val cameras: List<CameraPane>)

/** The drawing the owner approved on 26 Dec 2026, in its own 1600 px wide coordinates. */
private const val DRAWING_W = 1600f
internal const val SURROUND_W = 532f

/** One dark pixel separates neighbouring pictures, as in the drawing. */
private const val SEAM = 1f

internal fun full360Panes(view: Full360View, angle: CameraViewAngle, w: Float, h: Float): Full360Panes {
    fun rect(left: Float, right: Float) = RegionRect(w * left / DRAWING_W, 0f, w * right / DRAWING_W, h)
    fun sides(leftEnd: Float, rightStart: Float) = listOf(
        CameraPane(CameraViewAngle.LEFT, rect(0f, leftEnd)),
        CameraPane(CameraViewAngle.RIGHT, rect(rightStart, DRAWING_W)),
    )
    return when {
        angle == CameraViewAngle.ALL_4 -> Full360Panes(rect(0f, DRAWING_W), emptyList())
        view == Full360View.SINGLE -> Full360Panes(null, listOf(CameraPane(angle, rect(0f, DRAWING_W))))
        view == Full360View.WHEELS -> Full360Panes(rect(480f + SEAM, 1120f - SEAM), sides(480f, 1120f))
        view == Full360View.SIDES -> Full360Panes(null, sides(800f - SEAM, 800f))
        else -> Full360Panes(rect(0f, SURROUND_W), listOf(CameraPane(angle, rect(SURROUND_W + SEAM, DRAWING_W))))
    }
}

/** The bottom bar, in order. 3D is left out until there is a 3D view. */
internal enum class DockItem(val label: String, val angle: CameraViewAngle? = null, val view: Full360View? = null) {
    FRONT("Trước", angle = CameraViewAngle.FRONT),
    REAR("Sau", angle = CameraViewAngle.REAR),
    LEFT("Trái", angle = CameraViewAngle.LEFT),
    RIGHT("Phải", angle = CameraViewAngle.RIGHT),
    WHEELS("Bánh xe", view = Full360View.WHEELS),
    SINGLE("1 camera", view = Full360View.SINGLE),
    SIDES("Hai bên", view = Full360View.SIDES),
    MORE("Thêm"),
}

/** What "Thêm" opens, top to bottom. */
internal enum class MoreItem(val label: String) {
    ALL_4("4 camera"),
    CALIBRATE("Căn chỉnh"),
    STOCK("App 360 gốc"),
    HOME("Về Home"),
}

internal const val DOCK_H_DP = 80f
internal const val MIN_TOUCH_DP = 64f

internal fun dockRect(item: DockItem, w: Float, h: Float, density: Float): RegionRect {
    val cell = w / DockItem.entries.size
    return RegionRect(cell * item.ordinal, h - DOCK_H_DP * density, cell * (item.ordinal + 1), h)
}

internal fun moreRect(item: MoreItem, w: Float, h: Float, density: Float): RegionRect {
    val bottom = h - (DOCK_H_DP + MIN_TOUCH_DP * (MoreItem.entries.size - 1 - item.ordinal)) * density
    return RegionRect(w - 200f * density, bottom - MIN_TOUCH_DP * density, w, bottom)
}

/** The drawn close button; [closeTouchRect] around it reaches the corner of the screen. */
internal fun closeRect(right: Float, density: Float) =
    RegionRect(right - 84f * density, 16f * density, right - 16f * density, 76f * density)

internal fun closeTouchRect(right: Float, density: Float) =
    RegionRect(right - 100f * density, 0f, right, 92f * density)

/** Turn signal, option A: everything left of the right column, which starts at 1040 px on the 1600 px panel. */
internal const val TURN_SCREEN_W = 1040f

internal data class TurnPanes(val surround: RegionRect, val camera: RegionRect)

/** The same places for both sides: only the camera and the lit flank of the car change. */
internal fun turnPanes(w: Float, h: Float): TurnPanes {
    fun rect(left: Float, right: Float) = RegionRect(w * left / TURN_SCREEN_W, 0f, w * right / TURN_SCREEN_W, h)
    return TurnPanes(rect(0f, SURROUND_W), rect(534f, 939f))
}

/** Opens the full 360, below the close button in the strip next to the pictures. */
internal fun expandRect(right: Float, density: Float) =
    RegionRect(right - 84f * density, 92f * density, right - 16f * density, 156f * density)

internal const val DOUBLE_TAP_MS = 400L

/** The car in the surround picture counts too: its nose, its tail and its two flanks. */
internal fun surroundAngleAt(px: Float, py: Float, w: Float, h: Float): CameraViewAngle? {
    val car = computeCenterCarRect(w, h)
    if (!car.containsPoint(px, py)) return hitTestQuadRegion(px, py, w, h)
    return when {
        py < car.top + car.height / 3f -> CameraViewAngle.FRONT
        py > car.bottom - car.height / 3f -> CameraViewAngle.REAR
        px < car.centerX -> CameraViewAngle.LEFT
        else -> CameraViewAngle.RIGHT
    }
}

internal const val DOCK_IDLE_MS = 10_000L

/** What the full screen shows. Every change of it is one of the functions below. */
internal data class Full360Ui(
    val angle: CameraViewAngle,
    val view: Full360View = Full360View.SPLIT,
    val dock: Boolean = true,
    val menu: Boolean = false,
) {
    /** A new angle keeps the one-camera view and leaves the views that have no angle of their own. */
    fun show(next: CameraViewAngle) = copy(
        angle = next,
        view = if (view == Full360View.SINGLE && next != CameraViewAngle.ALL_4) view else Full360View.SPLIT,
        menu = false,
    )

    /** The button of the view that is already up goes back to the split view. */
    fun toggle(next: Full360View) = copy(
        angle = if (angle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else angle,
        view = if (view == next) Full360View.SPLIT else next,
        menu = false,
    )

    /** Reverse is always the split view with nothing but the close button on it. */
    fun reversing(internalRear: Boolean = false) = copy(
        angle = if (internalRear) CameraViewAngle.REAR else angle,
        view = Full360View.SPLIT, dock = false, menu = false,
    )

    fun idle() = copy(dock = false, menu = false)

    fun tapPicture() = copy(dock = !dock, menu = false)

    /**
     * The second tap on the camera at [angle]. Called on the state before the first tap, so what that tap did
     * to the buttons is undone.
     */
    fun zoom(angle: CameraViewAngle) = copy(
        angle = angle,
        view = if (view == Full360View.SINGLE) Full360View.SPLIT else Full360View.SINGLE,
        menu = false,
    )

    fun isOn(item: DockItem): Boolean = when {
        item == DockItem.MORE -> menu
        item.view != null -> angle != CameraViewAngle.ALL_4 && view == item.view
        else -> item.angle == angle && (view == Full360View.SPLIT || view == Full360View.SINGLE)
    }
}
