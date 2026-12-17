package com.magicpro97.za002launcher.detect

import kotlin.math.abs

/**
 * Clean road band for lane scanning: Y `0.55..0.84` skips sky above and the 16% VF3 hood/bumper
 * specular rim (empirically measured at Y=85.3..92% with 52..83 luma glare vs 21..32 on asphalt).
 */
const val LANE_SCAN_TOP_FRACTION = 0.55f
const val LANE_SCAN_BOTTOM_FRACTION = 0.84f

/** Horizontal margin excluded from row mean & stripe search to avoid dark circular fisheye corners. */
const val LANE_SCAN_X_MARGIN = 0.06f

/** Minimum separation at [LANE_SCAN_TOP_FRACTION] (fraction of width) so glare-crossed X lines are rejected. */
const val LANE_MIN_TOP_GAP = 0.04f

/** Kept for backward reference: vertical span of the road band below the horizon. */
const val LANE_BOTTOM_FRACTION = 1f - LANE_SCAN_TOP_FRACTION

/** A pixel must beat its own row's mean by this many 8-bit levels to count as painted paint (fisheye AHD tuned). */
const val LANE_MIN_CONTRAST = 20

/** Fewer rows than this on either side is glare, not a lane. */
const val LANE_MIN_ROWS = 5

/** Scan every 2nd row across the clean road band for dense dashed-line sampling. */
const val LANE_SCAN_STEP = 2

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
    /** (lane centre - frame centre) / half frame width; positive means the car sits left of it. */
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
    val topY = (height * LANE_SCAN_TOP_FRACTION).toInt().coerceIn(0, height - 1)
    val bottomY = (height * LANE_SCAN_BOTTOM_FRACTION).toInt().coerceIn(topY, height - 1)
    val left = Fit()
    val right = Fit()
    val half = width / 2
    val xMin = (width * LANE_SCAN_X_MARGIN).toInt().coerceIn(0, half - 1)
    val xMax = (width - xMin).coerceIn(half + 1, width)
    val span = (xMax - xMin).coerceAtLeast(1)
    for (y in bottomY downTo topY step LANE_SCAN_STEP) {
        val base = y * width
        var sum = 0L
        for (x in xMin until xMax) sum += gray[base + x]
        val need = sum.toFloat() / span + LANE_MIN_CONTRAST
        // Nearest stripe to the centre on each side, not the globally brightest: the far kerb and
        // oncoming headlights are brighter and would steal the fit.
        var leftX = -1
        for (x in half - 1 downTo xMin) if (gray[base + x] >= need) { leftX = x; break }
        var rightX = -1
        for (x in half until xMax) if (gray[base + x] >= need) { rightX = x; break }
        if (leftX < 0 || rightX < 0) continue
        left.add(y.toFloat(), leftX.toFloat())
        right.add(y.toFloat(), rightX.toFloat())
    }
    if (left.n < LANE_MIN_ROWS || right.n < LANE_MIN_ROWS) return null
    val (leftSlope, leftIntercept) = left.line() ?: return null
    val (rightSlope, rightIntercept) = right.line() ?: return null
    val bottom = bottomY.toFloat()
    val top = topY.toFloat()
    val leftBottom = leftSlope * bottom + leftIntercept
    val rightBottom = rightSlope * bottom + rightIntercept
    val laneWidth = rightBottom - leftBottom
    if (laneWidth < width * LANE_MIN_WIDTH || laneWidth > width * LANE_MAX_WIDTH) return null
    // Reject glare-crossed X lines where left and right edges intersect inside the scanned road band.
    val leftTop = leftSlope * top + leftIntercept
    val rightTop = rightSlope * top + rightIntercept
    if (leftTop >= rightTop - width * LANE_MIN_TOP_GAP) return null
    val offset = ((leftBottom + rightBottom) / 2f - width / 2f) / (width / 2f)
    return LaneFit(
        leftSlope, leftIntercept, rightSlope, rightIntercept,
        top, bottom, offset, minOf(left.n, right.n),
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
 * Lane is shown once [need] consecutive frames agree on the offset within [tolerance], and survives
 * up to [graceMisses] consecutive missed frames without dropping [latest] (critical for dashed
 * highway/urban lane markings in Vietnam). More than [graceMisses] misses resets cleanly.
 */
class LaneStabilizer(
    private val need: Int = 2,
    private val tolerance: Float = 0.15f,
    private val graceMisses: Int = 2,
) {
    private val recent = ArrayDeque<Float>()
    private var missCount = 0
    var latest: LaneFit? = null
        private set

    fun update(fit: LaneFit?): LaneFit? {
        if (fit == null) {
            if (latest != null && missCount < graceMisses) {
                missCount++
                return latest
            }
            missCount = 0
            recent.clear()
            latest = null
            return null
        }
        missCount = 0
        recent.addLast(fit.offset)
        if (recent.size > need) recent.removeFirst()
        latest = if (recent.size == need && recent.max() - recent.min() <= tolerance) fit else null
        return latest
    }

    fun reset() {
        missCount = 0
        recent.clear()
        latest = null
    }
}
