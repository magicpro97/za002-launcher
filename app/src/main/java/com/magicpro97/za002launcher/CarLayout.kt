package com.magicpro97.za002launcher

import androidx.compose.ui.graphics.Color

/** Longest car name / plate the home accepts, in characters. */
internal const val PLATE_MAX = 12

/** What the plate shows before the owner renames it. */
internal const val DEFAULT_PLATE = "TMAS"

/**
 * A paint the VF3 render can wear. All five drawables share one geometry and differ only in colour,
 * so the swatch dot and the drawable live together here; [YELLOW] is the default the pane opens on.
 */
internal enum class CarColor(val id: String, val label: String, val swatch: Color, val res: Int) {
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
internal class CarModel(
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

/** Keep the draggable 360 bubble fully on the panel: clamp its top-left corner to the bounds. */
internal fun clampBubble(
    x: Float,
    y: Float,
    size: Float,
    width: Float = 1600f,
    height: Float = 720f,
): Pair<Float, Float> = x.coerceIn(0f, width - size) to y.coerceIn(0f, height - size)
