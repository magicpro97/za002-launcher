package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.R
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Longest car name / plate the home accepts, in characters. */
internal const val PLATE_MAX = 12

/** What the plate shows before the owner renames it. */
internal const val DEFAULT_PLATE = "VF3"

/**
 * A paint the VF3 render can wear. All five drawables share one geometry and differ only in colour,
 * so the swatch dot and the drawable live together here; [YELLOW] is the default the pane opens on.
 */
enum class CarColor(val id: String, val label: String, val swatch: Color, val res: Int) {
    YELLOW("yellow", "vàng", Color(0xFFF0C020), R.drawable.vf3_model_yellow),
    WHITE("white", "trắng", Color(0xFFEDEDED), R.drawable.vf3_model_white),
    BLACK("black", "đen", Color(0xFF15181C), R.drawable.vf3_model_black),
    RED("red", "đỏ", Color(0xFFD32F2F), R.drawable.vf3_model_red),
    BLUE("blue", "xanh", Color(0xFF2A6D9C), R.drawable.vf3_model_blue),
}

/** The drawable for a paint. Pure, so a JVM test pins the mapping without an Android runtime. */
internal fun carDrawable(color: CarColor): Int = color.res

/** The saved id when it still names a paint, else the yellow default. */
internal fun carColor(id: String): CarColor = CarColor.entries.firstOrNull { it.id == id } ?: CarColor.YELLOW

/**
 * A car the centre pane can draw. VF3 ships a real photograph: `photo` marks it as photo-capable and
 * names the default yellow render, which the pane swaps for [CarColor]'s drawable. The other model
 * has no photo yet and is still drawn as vectors from `width`/`length`.
 */
@Immutable
class CarModel(
    val id: String,
    val label: String,
    val body: Color,
    val trim: Color,
    val width: Float,
    val length: Float,
    val photo: Int? = null,
)

/** At least two models, one drawn frame. Dark body, bright trim, like the pane's own palette. */
internal val CAR_MODELS = listOf(
    CarModel(
        "vf3", "VF3", Color(0xFF23364E), Color(0xFF8FB2D6), width = 150f, length = 300f,
        photo = R.drawable.vf3_model_yellow,
    ),
    CarModel("vf5", "VF5", Color(0xFF3A2A20), Color(0xFFCBA98A), width = 174f, length = 318f),
)

/** The saved id when it still names a model, else the first one. */
internal fun carModel(id: String): CarModel = CAR_MODELS.firstOrNull { it.id == id } ?: CAR_MODELS.first()

/**
 * One line, the character ceiling, and a non-empty name: a saved plate is shown verbatim
 * otherwise, and an empty one (the owner cleared the box) falls back to the default.
 */
internal fun sanitizePlate(raw: String): String =
    raw.replace('\n', ' ').replace('\r', ' ').trim().take(PLATE_MAX).ifEmpty { DEFAULT_PLATE }

/**
 * One sign in the row above the car: the bundled P.127 artwork, or the number to draw when the set
 * carries no art for that speed. [label] is the content description.
 */
@Immutable
data class CarSign(val art: Int? = null, val kmh: Int? = null, val label: String)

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

/** Keep the draggable 360 bubble fully on the panel: clamp its top-left corner to the bounds. */
internal fun clampBubble(
    x: Float,
    y: Float,
    size: Float,
    width: Float = 1600f,
    height: Float = 720f,
): Pair<Float, Float> = x.coerceIn(0f, width - size) to y.coerceIn(0f, height - size)

/** The car box the pane draws into, in its own pixels (density 160: 1 px = 1 dp). */
internal const val CAR_BOX_W = 480f
internal const val CAR_BOX_H = 380f

/** The model shrinks by this inside the pane; the map is drawn at the pane's own scale. */
internal const val OVERLAY_SCALE = 1f / 3f
