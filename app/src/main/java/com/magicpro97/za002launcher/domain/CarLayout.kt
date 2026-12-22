package com.magicpro97.za002launcher.domain

/** Longest car name / plate the home accepts, in characters. */
internal const val PLATE_MAX = 12

/** What the plate shows before the owner renames it. */
internal const val DEFAULT_PLATE = "VF3"

/**
 * A paint the VF3 render can wear. Its swatch dot and drawable live in ui as extensions;
 * [YELLOW] is the default the pane opens on.
 */
enum class CarColor(val id: String, val label: String) {
    YELLOW("yellow", "vàng"),
    WHITE("white", "trắng"),
    BLACK("black", "đen"),
    RED("red", "đỏ"),
    BLUE("blue", "xanh"),
}

/** The saved id when it still names a paint, else the yellow default. */
internal fun carColor(id: String): CarColor = CarColor.entries.firstOrNull { it.id == id } ?: CarColor.YELLOW

/**
 * A car the centre pane can draw. Its body/trim colours and photo live in ui as extensions; a model
 * without a photo is drawn as vectors from `width`/`length`.
 */
class CarModel(
    val id: String,
    val label: String,
    val width: Float,
    val length: Float,
)

/** At least two models, one drawn frame. */
internal val CAR_MODELS = listOf(
    CarModel("vf3", "VF3", width = 150f, length = 300f),
    CarModel("vf5", "VF5", width = 174f, length = 318f),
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
data class CarSign(val art: Int? = null, val kmh: Int? = null, val label: String)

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
