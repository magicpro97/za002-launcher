package com.magicpro97.za002launcher.detect

import kotlin.math.abs

/** Fits each visible edge independently in a small, cached front-camera ground grid. */
internal class BevLaneTracker(private val lens: Vf3Fisheye) {
    private val indices = IntArray(COLS * ROWS)
    private val samples = IntArray(indices.size)
    private val ridges = BooleanArray(indices.size)
    private val motionSamples = IntArray(96)
    private var hasMotionSample = false
    private var width = 0
    private var height = 0
    private val left = EdgeHistory()
    private val right = EdgeHistory()

    fun reset() {
        hasMotionSample = false
        left.reset()
        right.reset()
    }

    fun update(gray: IntArray, w: Int, h: Int, now: Long, parked: Boolean, moving: Boolean? = null): LaneFit? {
        if (parked || w < 4 || h < 4 || h > gray.size / w) {
            reset()
            return null
        }
        if (w != width || h != height) {
            width = w
            height = h
            reset()
            for (row in 0 until ROWS) for (col in 0 until COLS) {
                val p = lens.projectGround(metres(col.toDouble()), depth(row))
                val maskBottom = 0.84 - 0.12 * (2 * p.x - 1) * (2 * p.x - 1)
                indices[row * COLS + col] = if (p.x in 0.065..0.935 && p.y in 0.21..maskBottom) {
                    (p.y * h).toInt() * w + (p.x * w).toInt()
                } else -1
            }
        }
        val apparentMotion = sampleMotion(gray, w, h)
        if (!(moving ?: apparentMotion)) {
            left.reset()
            right.reset()
            return null
        }
        for (i in indices.indices) samples[i] = if (indices[i] >= 0) gray[indices[i]] else -1
        for (row in 0 until ROWS) for (col in 3 until COLS - 3) {
            val i = row * COLS + col
            val leftFlank = samples[i - 3]
            val rightFlank = samples[i + 3]
            val center = samples[i]
            ridges[i] = leftFlank >= 0 && rightFlank >= 0 && center - maxOf(leftFlank, rightFlank) >= 9
        }
        val observedLeft = fit(16..41)
        val observedRight = fit(55..80)
        // The two near offsets must bound the ego camera and the tracks must stay roughly parallel.
        val paired = observedLeft != null && observedRight != null &&
            metres((observedRight.column - observedLeft.column) + CENTER) in 2.6..4.2 &&
            abs(observedLeft.step - observedRight.step) <= 2
        val l = left.update(observedLeft, now)
        val r = right.update(observedRight, now)
        val useLeft = l != null && (paired || r == null || l.hits >= r.hits)
        val useRight = r != null && (paired || l == null || r.hits > l.hits)
        if (!useLeft && !useRight) return null

        val a = l?.takeIf { useLeft }?.let(::imageLine)
        val b = r?.takeIf { useRight }?.let(::imageLine)
        val top = maxOf(a?.top ?: 0f, b?.top ?: 0f)
        val bottom = minOf(a?.bottom ?: height.toFloat(), b?.bottom ?: height.toFloat())
        if (bottom - top < 4f) return null
        val offset = if (a != null && b != null) {
            (a.at(bottom) + b.at(bottom) - width) / width
        } else 0f
        return LaneFit(
            a?.slope ?: 0f, a?.intercept ?: 0f, b?.slope ?: 0f, b?.intercept ?: 0f,
            top, bottom, offset, maxOf(l?.hits ?: 0, r?.hits ?: 0),
            leftObserved = a != null, rightObserved = b != null,
        )
    }

    private fun sampleMotion(gray: IntArray, w: Int, h: Int): Boolean {
        var absolute = 0
        var signed = 0
        var i = 0
        for (row in 5..10) for (column in 8..23) {
            val value = gray[(row * h / 16) * w + column * w / 32]
            val difference = value - motionSamples[i]
            absolute += abs(difference)
            signed += difference
            motionSamples[i++] = value
        }
        val moving = hasMotionSample && absolute - abs(signed) > 3 * motionSamples.size
        hasMotionSample = true
        return moving
    }

    private fun fit(positions: IntRange): Edge? {
        var best: Edge? = null
        for (column in positions) for (step in -5..5) {
            var hits = 0
            var first = ROWS
            var last = 0
            for (row in 0 until ROWS) {
                val x = column + (step * row) / 16
                if (x !in 1 until COLS - 1) continue
                val i = row * COLS + x
                if (ridges[i] || ridges[i - 1] || ridges[i + 1]) {
                    hits++
                    first = minOf(first, row)
                    last = row
                }
            }
            if (hits >= 14 && last - first >= 22 && hits > (best?.hits ?: 0)) {
                best = Edge(column.toDouble(), step, hits)
            }
        }
        return best
    }

    private fun imageLine(edge: Edge): ImageLine {
        val a = lens.projectGround(metres(edge.column), depth(0))
        val b = lens.projectGround(metres(edge.column + edge.step * (ROWS - 1) / 16.0), depth(ROWS - 1))
        val bottom = (a.y * height).toFloat()
        val top = (b.y * height).toFloat()
        val slope = (a.x - b.x).toFloat() * width / (bottom - top).coerceAtLeast(1f)
        return ImageLine(slope, (a.x * width).toFloat() - slope * bottom, top, bottom)
    }

    private data class ImageLine(val slope: Float, val intercept: Float, val top: Float, val bottom: Float) {
        fun at(y: Float) = slope * y + intercept
    }

    private data class Edge(val column: Double, val step: Int, val hits: Int)

    private class EdgeHistory {
        private var last: Edge? = null
        private var confirmed: Edge? = null
        private var seen = 0L

        fun reset() {
            last = null
            confirmed = null
            seen = 0L
        }

        fun update(edge: Edge?, now: Long): Edge? {
            if (now - seen > 1100 || now < seen) reset()
            if (edge == null) return confirmed
            if (now == seen && last != null) return confirmed
            val previous = last
            confirmed = if (previous != null && abs(previous.column - edge.column) <= 4 &&
                abs(previous.step - edge.step) <= 3
            ) {
                edge.copy(column = 0.6 * edge.column + 0.4 * previous.column)
            } else null
            last = edge
            seen = now
            return confirmed
        }
    }

    private fun metres(column: Double) = (column - CENTER) * 0.085
    private fun depth(row: Int) = 0.9 + row * 0.14

    private companion object {
        const val ROWS = 58
        const val COLS = 97
        const val CENTER = 48.0
    }
}
