package com.magicpro97.za002launcher.domain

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

    val VI_WEEKDAY = listOf("Thứ 2", "Thứ 3", "Thứ 4", "Thứ 5", "Thứ 6", "Thứ 7", "Chủ nhật")
    val CAL_HEADER = listOf("CN", "T2", "T3", "T4", "T5", "T6", "T7")
}
