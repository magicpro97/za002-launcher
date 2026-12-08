package com.magicpro97.za002launcher.detect

import kotlin.math.abs

/** Only this bottom slice is road: the rest of the 360 frame is sky, bonnet and the stock UI. */
const val LANE_BOTTOM_FRACTION = 0.40f

/** A pixel must beat its own row's mean by this many 8-bit levels to count as painted paint. */
const val LANE_MIN_CONTRAST = 30

/** Fewer rows than this on either side is glare, not a lane. */
const val LANE_MIN_ROWS = 6

/** Scan every 4th row from the bottom up: cheap, and still ~14 rows on a 144-px frame. */
const val LANE_SCAN_STEP = 4

/** Lane width at the bottom row, in frame widths: a real lane is never narrower/wider than this. */
const val LANE_MIN_WIDTH = 0.15f
const val LANE_MAX_WIDTH = 1.1f

/** Offset ladder in half-widths: inside 0.15 green, inside 0.4 yellow, beyond orange. */
const val LANE_GREEN_OFFSET = 0.15f
const val LANE_YELLOW_OFFSET = 0.40f

/** Colour ladder of the lane overlay, independent of the warning ladder. */
enum class LaneLevel { GREEN, YELLOW, ORANGE }

/**
 * Both lane edges as straight fits `x = slope * y + intercept`, kept in frame pixels so the pane
 * scales them like every other overlay. ponytail: no perspective model, no Hough - straight lines on
 * a curved road are already only true for the 20 m ahead that matters here.
 */
data class LaneFit(
    val leftSlope: Float,
    val leftIntercept: Float,
    val rightSlope: Float,
    val rightIntercept: Float,
    val topY: Float,
    val bottomY: Float,
    /** (lane centre - frame centre) / half frame width; negative means the car sits left of it. */
    val offset: Float,
    val rows: Int,
) {
    fun leftAt(y: Float) = leftSlope * y + leftIntercept
    fun rightAt(y: Float) = rightSlope * y + rightIntercept

    val level: LaneLevel
        get() = when {
            abs(offset) <= LANE_GREEN_OFFSET -> LaneLevel.GREEN
            abs(offset) <= LANE_YELLOW_OFFSET -> LaneLevel.YELLOW
            else -> LaneLevel.ORANGE
        }
}

/**
 * The two brightest stripes nearest the frame centre, one per scan row in the bottom
 * [LANE_BOTTOM_FRACTION], each side fitted to a line. Null whenever either side has too few rows or
 * the two edges do not enclose a lane-width gap - the pane then draws nothing instead of a made-up
 * lane. Needs a grayscale [IntArray] of [width] x [height]; caller converts once per frame.
 */
fun findLane(gray: IntArray, width: Int, height: Int): LaneFit? {
    if (width < 4 || height < 4 || gray.size < width * height) return null
    val topY = (height * (1f - LANE_BOTTOM_FRACTION)).toInt().coerceIn(0, height - 1)
    val left = Fit()
    val right = Fit()
    val half = width / 2
    for (y in height - 1 downTo topY step LANE_SCAN_STEP) {
        val base = y * width
        var sum = 0L
        for (x in 0 until width) sum += gray[base + x]
        val need = sum.toFloat() / width + LANE_MIN_CONTRAST
        // Nearest stripe to the centre on each side, not the globally brightest: the far kerb and
        // oncoming headlights are brighter and would steal the fit.
        var leftX = -1
        for (x in half - 1 downTo 0) if (gray[base + x] >= need) { leftX = x; break }
        var rightX = -1
        for (x in half until width) if (gray[base + x] >= need) { rightX = x; break }
        if (leftX < 0 || rightX < 0) continue
        left.add(y.toFloat(), leftX.toFloat())
        right.add(y.toFloat(), rightX.toFloat())
    }
    if (left.n < LANE_MIN_ROWS || right.n < LANE_MIN_ROWS) return null
    val (leftSlope, leftIntercept) = left.line() ?: return null
    val (rightSlope, rightIntercept) = right.line() ?: return null
    val bottom = (height - 1).toFloat()
    val leftBottom = leftSlope * bottom + leftIntercept
    val rightBottom = rightSlope * bottom + rightIntercept
    val laneWidth = rightBottom - leftBottom
    if (laneWidth < width * LANE_MIN_WIDTH || laneWidth > width * LANE_MAX_WIDTH) return null
    val offset = ((leftBottom + rightBottom) / 2f - width / 2f) / (width / 2f)
    return LaneFit(
        leftSlope, leftIntercept, rightSlope, rightIntercept,
        topY.toFloat(), bottom, offset, minOf(left.n, right.n),
    )
}

/** Least squares of x on y for one stripe. */
private class Fit {
    var n = 0
        private set
    private var sy = 0f
    private var sx = 0f
    private var syy = 0f
    private var sxy = 0f

    fun add(y: Float, x: Float) {
        n++
        sy += y
        sx += x
        syy += y * y
        sxy += x * y
    }

    /** Slope and intercept, or null when every point sits on one row. */
    fun line(): Pair<Float, Float>? {
        if (n < 2) return null
        val d = n * syy - sy * sy
        if (abs(d) < 1e-3f) return null
        val slope = (n * sxy - sy * sx) / d
        return slope to (sx - slope * sy) / n
    }
}

/**
 * Lane is only shown once [need] consecutive frames agree on the offset within [tolerance]: a single
 * frame of white road markings at night is not a lane, and a lane that flickers is worse than none.
 * Losing the fit once resets the window, so it also disappears immediately when the view leaves the
 * road (map, menu, 360 grid view).
 */
class LaneStabilizer(
    private val need: Int = 3,
    private val tolerance: Float = 0.15f,
) {
    private val recent = ArrayDeque<Float>()
    var latest: LaneFit? = null
        private set

    fun update(fit: LaneFit?): LaneFit? {
        if (fit == null) {
            recent.clear()
            latest = null
            return null
        }
        recent.addLast(fit.offset)
        if (recent.size > need) recent.removeFirst()
        latest = if (recent.size == need && recent.max() - recent.min() <= tolerance) fit else null
        return latest
    }
}
