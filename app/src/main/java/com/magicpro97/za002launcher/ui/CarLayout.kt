package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.domain.CarColor
import com.magicpro97.za002launcher.domain.CarModel
import androidx.compose.ui.graphics.Color

/** The swatch dot for a paint. */
internal val CarColor.swatch: Color
    get() = when (this) {
        CarColor.YELLOW -> Color(0xFFF0C020)
        CarColor.WHITE -> Color(0xFFEDEDED)
        CarColor.BLACK -> Color(0xFF15181C)
        CarColor.RED -> Color(0xFFD32F2F)
        CarColor.BLUE -> Color(0xFF2A6D9C)
    }

/** All five drawables share one geometry and differ only in colour. */
internal val CarColor.res: Int
    get() = when (this) {
        CarColor.YELLOW -> R.drawable.vf3_model_yellow
        CarColor.WHITE -> R.drawable.vf3_model_white
        CarColor.BLACK -> R.drawable.vf3_model_black
        CarColor.RED -> R.drawable.vf3_model_red
        CarColor.BLUE -> R.drawable.vf3_model_blue
    }

/** The drawable for a paint. Pure, so a JVM test pins the mapping without an Android runtime. */
internal fun carDrawable(color: CarColor): Int = color.res

/** Dark body, bright trim, like the pane's own palette. */
internal val CarModel.body: Color
    get() = if (id == "vf3") Color(0xFF23364E) else Color(0xFF3A2A20)

internal val CarModel.trim: Color
    get() = if (id == "vf3") Color(0xFF8FB2D6) else Color(0xFFCBA98A)

/**
 * VF3 ships a real photograph: `photo` marks it as photo-capable and names the default yellow
 * render, which the pane swaps for [CarColor]'s drawable. The other model has no photo yet.
 */
internal val CarModel.photo: Int?
    get() = if (id == "vf3") R.drawable.vf3_model_yellow else null

/**
 * The bundled P.127 sign for a posted speed, null when no source answered or the set carries no art
 * for that value (35, 55 …) — those draw the same disc in Compose instead.
 */
internal fun p127Drawable(kmh: Int?): Int? = when (kmh) {
    5 -> R.drawable.p127_5
    20 -> R.drawable.p127_20
    30 -> R.drawable.p127_30
    40 -> R.drawable.p127_40
    45 -> R.drawable.p127_45
    50 -> R.drawable.p127_50
    60 -> R.drawable.p127_60
    70 -> R.drawable.p127_70
    80 -> R.drawable.p127_80
    90 -> R.drawable.p127_90
    100 -> R.drawable.p127_100
    110 -> R.drawable.p127_110
    120 -> R.drawable.p127_120
    else -> null
}
