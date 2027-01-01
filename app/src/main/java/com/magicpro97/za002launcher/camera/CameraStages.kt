package com.magicpro97.za002launcher.camera

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

// One writer per histogram. The first event counts but has no preceding gap.
private const val FIRST = 129
private const val OVERFLOW = 128

internal class StageHistogram {
    private val bins = AtomicLongArray(FIRST + 1)
    private var lastNs = 0L

    fun event(nowNs: Long) {
        if (lastNs == 0L) bins.incrementAndGet(FIRST) else duration(nowNs - lastNs)
        lastNs = nowNs
    }

    fun duration(ns: Long) {
        bins.incrementAndGet((ns / 1_000_000L).coerceIn(0L, OVERFLOW.toLong()).toInt())
    }

    internal fun read(index: Int) = bins.get(index)

    // Only the main-thread TextureView histogram starts a new timeline in place.
    fun restart(nowNs: Long) { lastNs = nowNs }
}

internal class TargetStages {
    val unique = StageHistogram()
    val swaps = StageHistogram()
    private val peakNs = AtomicLong()
    @Volatile var presented = 0L
        private set
    @Volatile var redraws = 0L
        private set

    fun takeMaxSwapNs() = peakNs.getAndSet(0L)

    fun swap(nowNs: Long, elapsedNs: Long, fresh: Boolean) {
        swaps.duration(elapsedNs)
        if (fresh) unique.event(nowNs) else redraws++
        // Only GL raises the peak. The owning window can reset it concurrently.
        var peak = peakNs.get()
        while (elapsedNs > peak && !peakNs.compareAndSet(peak, elapsedNs)) peak = peakNs.get()
        presented++
    }
}

internal class CameraStages(val session: Long, targetCount: Int) {
    val capture = StageHistogram()
    val oes = StageHistogram()
    val targets = Array(targetCount) { TargetStages() }
}

// Independent read cursors allow overlapping views without resetting a producer.
private class Cursor {
    private val previous = LongArray(FIRST + 1)
    private val delta = LongArray(FIRST + 1)
    var count = 0L
        private set

    fun baseline(source: StageHistogram) {
        for (i in previous.indices) previous[i] = source.read(i)
    }

    fun percentile(source: StageHistogram): String {
        count = 0L
        for (i in previous.indices) {
            val value = source.read(i)
            delta[i] = value - previous[i]
            count += delta[i]
            previous[i] = value
        }
        val samples = count - delta[FIRST]
        if (samples == 0L) return "na"
        var rank = (samples * 95 + 99) / 100
        for (i in 0 until OVERFLOW) {
            rank -= delta[i]
            if (rank <= 0L) return i.toString()
        }
        return "128+"
    }
}

/** Main-thread window. Only take() formats strings, at the existing camdraw boundaries. */
internal class StageWindow {
    private val capture = Cursor()
    private val oes = Cursor()
    private val unique = Cursor()
    private val swaps = Cursor()
    private val tv = Cursor()
    private val updates = StageHistogram()
    private var cpu = 0L
    private var redraws = 0L
    private var index = 0
    var source: CameraStages? = null
        private set

    // The engine may already be on B when the UI flushes A.
    val presented: Long get() = source?.targets?.get(index)?.presented ?: 0L
    fun takeMaxSwapNs(): Long = source?.targets?.get(index)?.takeMaxSwapNs() ?: 0L

    fun start(stages: CameraStages, target: Int, cpuMs: Long, nowNs: Long) {
        source = stages
        index = target
        cpu = cpuMs
        val output = stages.targets[target]
        capture.baseline(stages.capture)
        oes.baseline(stages.oes)
        unique.baseline(output.unique)
        swaps.baseline(output.swaps)
        redraws = output.redraws
        updates.restart(nowNs)
        tv.baseline(updates)
    }

    fun texture(nowNs: Long) = updates.event(nowNs)

    fun close() { source = null }

    fun take(cpuMs: Long): String {
        val stages = source ?: return ""
        val output = stages.targets[index]
        val captureGap = capture.percentile(stages.capture)
        val oesGap = oes.percentile(stages.oes)
        val uniqueGap = unique.percentile(output.unique)
        val current = output.redraws
        val line = "session=${stages.session} cpuMs=${cpuMs - cpu} " +
            "capture=${capture.count} captureP95=$captureGap oes=${oes.count} oesP95=$oesGap " +
            "unique=${unique.count} uniqueP95=$uniqueGap redraw=${current - redraws} " +
            "swapP95=${swaps.percentile(output.swaps)} tvP95=${tv.percentile(updates)}"
        cpu = cpuMs
        redraws = current
        return line
    }
}
