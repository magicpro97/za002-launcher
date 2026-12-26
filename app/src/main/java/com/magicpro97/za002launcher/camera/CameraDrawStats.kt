package com.magicpro97.za002launcher.camera

import java.util.Locale

/** The pictures one camera screen really put on the display, summed up for one log line. Main thread only. */
internal class CameraDrawStats {
    var screen = ""
    private var sinceNs = 0L
    private var lastNs = 0L
    private var frames = 0
    private var maxGapNs = 0L
    private var gaps60 = 0
    private var gaps100 = 0

    fun frame(nowNs: Long) {
        if (lastNs == 0L) {
            sinceNs = nowNs // The first picture only starts the clock.
        } else {
            frames++
            gap(nowNs - lastNs)
        }
        lastNs = nowNs
    }

    /** The camera sends a picture every 40 ms, so a gap over 60 ms has lost at least one. */
    private fun gap(ns: Long) {
        maxGapNs = maxOf(maxGapNs, ns)
        if (ns > 60_000_000L) gaps60++
        if (ns > 100_000_000L) gaps100++
    }

    fun due(nowNs: Long): Boolean = lastNs != 0L && nowNs - sinceNs >= PERIOD_NS

    /** The line for the time since the last one, or null without a picture. Only "tick" goes on counting. */
    fun take(nowNs: Long, maxSwapNs: Long, end: String): String? {
        if (lastNs == 0L) return null
        // One late picture after a close is not a screen.
        if (frames == 0 && end != "tick") {
            lastNs = 0L
            return null
        }
        val seconds = (nowNs - sinceNs) / 1e9
        val line = String.format(
            Locale.US, "camdraw screen=%s end=%s sec=%.1f fps=%.1f maxGapMs=%d gaps60=%d gaps100=%d maxSwapMs=%d",
            screen, end, seconds, if (seconds > 0) frames / seconds else 0.0,
            maxOf(maxGapNs, nowNs - lastNs) / 1_000_000, gaps60, gaps100, maxSwapNs / 1_000_000,
        )
        sinceNs = nowNs
        if (end != "tick") lastNs = 0L
        frames = 0
        maxGapNs = 0L
        gaps60 = 0
        gaps100 = 0
        return line
    }

    private companion object {
        const val PERIOD_NS = 30_000_000_000L
    }
}
