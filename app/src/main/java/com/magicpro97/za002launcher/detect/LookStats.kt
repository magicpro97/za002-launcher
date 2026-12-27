package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.SurroundSide

/**
 * How often each direction was really looked at, and the longest it went unseen, for one line in ten seconds.
 * `up` is the brightness of the top/right/bottom/left edge of a side picture as the detector got it: by day the
 * sky belongs at the top, so a large value anywhere else means the picture is lying on its side again.
 */
internal class LookStats {
    private val counts = IntArray(SurroundSide.entries.size)
    private val lastMs = LongArray(SurroundSide.entries.size)
    private val longestMs = LongArray(SurroundSide.entries.size)
    private val edges = arrayOfNulls<IntArray>(SurroundSide.entries.size)

    fun look(side: SurroundSide, nowMs: Long, edgeLuma: IntArray? = null) {
        val i = side.ordinal
        counts[i]++
        if (lastMs[i] > 0L) longestMs[i] = maxOf(longestMs[i], nowMs - lastMs[i])
        lastMs[i] = nowMs
        if (edgeLuma != null) edges[i] = edgeLuma
    }

    fun drain(nowMs: Long): String = SurroundSide.entries.joinToString(" ") { side ->
        val i = side.ordinal
        val gap = maxOf(longestMs[i], if (lastMs[i] > 0L) nowMs - lastMs[i] else 0L)
        ("$side=${counts[i]}/${gap}ms" + (edges[i]?.let { " up$side=${it.joinToString("/")}" } ?: "")).also {
            counts[i] = 0
            longestMs[i] = 0L
            edges[i] = null
        }
    }

    fun reset() {
        counts.fill(0)
        lastMs.fill(0L)
        longestMs.fill(0L)
        edges.fill(null)
    }
}

/** Mean brightness of the top, right, bottom and left tenth, over the middle half of each edge. */
internal fun edgeLuma(luma: IntArray, w: Int, h: Int): IntArray {
    fun mean(xs: IntRange, ys: IntRange): Int {
        var sum = 0L
        var n = 0
        for (y in ys step 3) for (x in xs step 3) {
            sum += luma[y * w + x]
            n++
        }
        return (sum / n.coerceAtLeast(1)).toInt()
    }
    val midX = w / 4 until w * 3 / 4
    val midY = h / 4 until h * 3 / 4
    return intArrayOf(
        mean(midX, 0 until h / 10), mean(w - w / 10 until w, midY), mean(midX, h - h / 10 until h), mean(0 until w / 10, midY),
    )
}
