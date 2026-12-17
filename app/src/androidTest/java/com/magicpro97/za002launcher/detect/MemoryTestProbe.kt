package com.magicpro97.za002launcher.detect

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal enum class MemoryMetric(val limitKiB: Long, val slopeKiBPerMinute: Double) {
    TOTAL_PSS(8192, 512.0),
    DALVIK_PSS(3072, 192.0),
    NATIVE_PSS(4096, 256.0),
    GRAPHICS(2048, 128.0),
    NATIVE_HEAP(2048, 128.0),
    JAVA_HEAP(1024, 64.0),
}

internal data class MemoryCheckpoint(val elapsedMs: Long, val kib: List<Long>) {
    operator fun get(metric: MemoryMetric): Long = kib[metric.ordinal]
}

internal class MemoryTestProbe(context: Context) : AutoCloseable {
    private val runtime = Runtime.getRuntime()
    private val finalizer = Executors.newSingleThreadExecutor { action ->
        Thread(action, "memory-test-finalization").apply { isDaemon = true }
    }
    private val activityManager = checkNotNull(context.getSystemService(ActivityManager::class.java))
    private val info = Debug.MemoryInfo()

    fun settle() {
        check(Looper.myLooper() !== Looper.getMainLooper())
        gcCheckpoint()
        val task = finalizer.submit { runtime.runFinalization() }
        try {
            task.get(2, TimeUnit.SECONDS)
        } finally {
            task.cancel(true)
        }
        gcCheckpoint()
    }

    private fun gcCheckpoint() {
        val queue = ReferenceQueue<Any>()
        val marker = gcMarker(queue)
        val deadline = SystemClock.elapsedRealtime() + 2_000
        do {
            runtime.gc()
            if (queue.remove(50) === marker) return
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("No GC marker reached ReferenceQueue within 2 seconds")
    }

    private fun gcMarker(queue: ReferenceQueue<Any>): WeakReference<Any> = WeakReference(Any(), queue)

    fun sample(elapsedMs: () -> Long): MemoryCheckpoint {
        settle()
        val readings = List(3) {
            Debug.getMemoryInfo(info)
            val directGraphics = info.graphics("Debug.getMemoryInfo")
            val processInfo = activityManager.getProcessMemoryInfo(intArrayOf(Process.myPid())).single()
            val activityGraphics = processInfo.graphics("ActivityManager.getProcessMemoryInfo")
            listOf(
                info.totalPss.toLong(),
                info.dalvikPss.toLong(),
                info.nativePss.toLong(),
                if (directGraphics != 0L) directGraphics else activityGraphics,
                Debug.getNativeHeapAllocatedSize() / 1024,
                (runtime.totalMemory() - runtime.freeMemory()) / 1024,
            )
        }
        return MemoryCheckpoint(elapsedMs(), MemoryMetric.entries.map { metric ->
            readings.map { it[metric.ordinal] }.sorted()[1]
        })
    }

    private fun Debug.MemoryInfo.graphics(source: String): Long {
        val stat = getMemoryStat("summary.graphics")
        return stat?.toLongOrNull()?.takeIf { it >= 0 }
            ?: throw AssertionError("$source invalid summary.graphics: $stat")
    }

    override fun close() {
        finalizer.shutdownNow()
    }
}

internal fun verifySoakMemory(
    checkpoints: List<MemoryCheckpoint>,
    checkSlope: Boolean,
    report: (String) -> Unit,
) {
    check(checkpoints.size >= 4)
    val violations = mutableListOf<String>()
    for (metric in MemoryMetric.entries) {
        if (metric == MemoryMetric.GRAPHICS && checkpoints.all { it[metric] == 0L }) {
            report("emulator driver trả graphics=0, thiếu tín hiệu graphics driver (Debug and ActivityManager)")
            continue
        }
        val baseline = checkpoints.first()[metric]
        val delta = checkpoints.last()[metric] - baseline
        val maxRollingDelta = checkpoints.drop(1).windowed(3).maxOf { window ->
            window.map { it[metric] }.sorted()[1] - baseline
        }
        val slope = if (checkSlope) theilSen(checkpoints, metric) else null
        report("$metric baseline=$baseline endpointDelta=$delta maxRollingDelta=$maxRollingDelta slope=$slope")
        if (delta > metric.limitKiB || maxRollingDelta > metric.limitKiB ||
            (slope != null && slope > metric.slopeKiBPerMinute)
        ) {
            violations.add("$metric exceeded +${metric.limitKiB} KiB or ${metric.slopeKiBPerMinute} KiB/min")
        }
    }
    if (violations.isNotEmpty()) throw AssertionError(violations.joinToString("\n"))
}

private fun theilSen(points: List<MemoryCheckpoint>, metric: MemoryMetric): Double {
    val slopes = points.flatMapIndexed { i, left ->
        points.subList(i + 1, points.size).map { right ->
            (right[metric] - left[metric]) * 60_000.0 / (right.elapsedMs - left.elapsedMs)
        }
    }.sorted()
    val middle = slopes.size / 2
    return (slopes[middle] + slopes[(slopes.size - 1) / 2]) / 2
}
