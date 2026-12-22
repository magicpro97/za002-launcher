package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp

/**
 * The one place that says where an icon sits inside its chip.
 *
 * Every circle/pill/chip that carries a drawn glyph goes through [IconChip], so the glyph and its
 * background can never drift apart again. The inset is the same on both sides of an axis, which is
 * exactly what makes the two centres coincide: chip - 2 * inset == icon.
 */
internal fun chipInsets(chipW: Int, chipH: Int, iconW: Int, iconH: Int): Pair<Int, Int> {
    require(iconW in 1..chipW) { "icon ${iconW}dp does not fit in a ${chipW}dp chip" }
    require(iconH in 1..chipH) { "icon ${iconH}dp does not fit in a ${chipH}dp chip" }
    return (chipW - iconW) / 2 to (chipH - iconH) / 2
}

/**
 * A chip of [chipW] x [chipH] with a [iconW] x [iconH] glyph dead in its centre: the glyph's own
 * box is the chip minus the equal inset on every side, so its centre is the chip's centre.
 */
@Composable
internal fun IconChip(
    chipW: Int,
    iconW: Int,
    modifier: Modifier = Modifier,
    chipH: Int = chipW,
    iconH: Int = iconW,
    background: Color = Color.Transparent,
    shape: Shape = CircleShape,
    draw: DrawScope.() -> Unit,
) {
    val (x, y) = chipInsets(chipW, chipH, iconW, iconH)
    Box(modifier.size(chipW.dp, chipH.dp).background(background, shape)) {
        Canvas(
            Modifier.fillMaxSize()
                .padding(start = x.dp, end = x.dp, top = y.dp, bottom = y.dp)
        ) { draw() }
    }
}
