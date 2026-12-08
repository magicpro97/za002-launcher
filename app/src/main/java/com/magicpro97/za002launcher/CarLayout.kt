package com.magicpro97.za002launcher

import androidx.compose.ui.graphics.Color

/** Longest car name / plate the home accepts, in characters. */
internal const val PLATE_MAX = 12

/** What the plate shows before the owner renames it. */
internal const val DEFAULT_PLATE = "VF3"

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

/**
 * One sign in the row above the car: the bundled P.127 artwork, or the number to draw when the set
 * carries no art for that speed. [label] is the content description.
 */
internal data class CarSign(val art: Int? = null, val kmh: Int? = null, val label: String)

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

/** The two lane lines: a straight run from the bottom edge up to the horizon. */
internal const val LANE_BOTTOM_Y = 372f
internal const val LANE_TOP_Y = 20f
internal const val LANE_LEFT_BOTTOM = 52f
internal const val LANE_LEFT_TOP = 150f
internal const val LANE_RIGHT_BOTTOM = 428f
internal const val LANE_RIGHT_TOP = 330f

/** The VF3 render's own 512:495, so the fitted photo and its width agree. */
internal const val VF3_ASPECT = 512f / 495f

/**
 * Everything drawn inside the car screen - the model and its lane - shrinks by this about the car's
 * bottom centre. The owner asked for a third: the photograph at half the box read as a billboard,
 * and the lane lines filled the pane.
 */
internal const val OVERLAY_SCALE = 1f / 3f

/**
 * How long one speed streak takes to travel the lane, in ms: fixed distance, so time falls as speed
 * rises. Clamped at both ends - below [STREAK_MS_MIN] the streaks strobe into a grey blur, above
 * [STREAK_MS_MAX] a crawling car looks stuck. Null means nothing to animate (no speed, or parked).
 */
internal fun streakDurationMs(kmh: Int?): Int? {
    val speed = kmh ?: return null
    if (speed <= 0) return null
    return (STREAK_MS_PER_KMH / speed).coerceIn(STREAK_MS_MIN, STREAK_MS_MAX)
}

internal const val STREAK_MS_PER_KMH = 24_000
internal const val STREAK_MS_MIN = 180
internal const val STREAK_MS_MAX = 1_600

/** A lane line's x at [y]. One interpolation serves both the drawing and the status. */
internal fun laneX(
    y: Float,
    bottomX: Float = LANE_LEFT_BOTTOM,
    topX: Float = LANE_LEFT_TOP,
): Float = bottomX + (LANE_BOTTOM_Y - y) / (LANE_BOTTOM_Y - LANE_TOP_Y) * (topX - bottomX)

/**
 * Lane keeping on the drawn geometry: text for the pane, colour for the ladder
 * blue (holding) → yellow (touching) → orange (over the line) → red (past it).
 */
internal enum class LaneState(val text: String, val color: Color) {
    HOLDING("giữ làn", Color(0xFF7FC4F5)),
    NEAR_LEFT("sát vạch trái", Color(0xFFFFC107)),
    NEAR_RIGHT("sát vạch phải", Color(0xFFFFC107)),
    OVER_LEFT("đè vạch trái", Color(0xFFFF9800)),
    OVER_RIGHT("đè vạch phải", Color(0xFFFF9800)),
    DEEP_LEFT("lấn làn trái", Color(0xFFFF8672)),
    DEEP_RIGHT("lấn làn phải", Color(0xFFFF8672)),
}

/**
 * Which lane state a [carW]-wide body centred at [carCx] is in, given the lane lines' x on the same
 * row: a gap under 8 px is touching, a body over a line is over it, 16 px past it is past it.
 *
 * ponytail: 8/16 px are screen pixels on the fixed 1600x720 panel (density 160); recalibrate here
 * if the panel or the drawn car width changes.
 */
internal fun laneStatus(carCx: Float, laneLeft: Float, laneRight: Float, carW: Float): LaneState {
    val half = carW / 2f
    val leftGap = carCx - half - laneLeft
    val rightGap = laneRight - carCx - half
    return when {
        leftGap < -16f -> LaneState.DEEP_LEFT
        rightGap < -16f -> LaneState.DEEP_RIGHT
        leftGap < 0f -> LaneState.OVER_LEFT
        rightGap < 0f -> LaneState.OVER_RIGHT
        leftGap < 8f -> LaneState.NEAR_LEFT
        rightGap < 8f -> LaneState.NEAR_RIGHT
        else -> LaneState.HOLDING
    }
}
