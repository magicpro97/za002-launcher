package com.magicpro97.za002launcher.data

import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Bound retained diagnostic text (UTF-16 code units); synchronous crash traces use their own path. */
internal const val LOG_ASYNC_BODY_MAX_CHARS = 4096
internal const val LOG_PENDING_CAPACITY = 256
internal const val LOG_URGENT_RESERVE = 32
private val LOG_OVERLOAD_REPORT_INTERVAL_NS = TimeUnit.SECONDS.toNanos(8)

/**
 * Process-lifetime single writer. Producers never wait for storage or run an append inline.
 * Keep FIFO among admitted entries and leave spare slots for critical diagnostics even during a
 * routine burst. On full capacity urgent entries can also be lost; report counts on recovery.
 */
internal class BoundedLogExecutor(
    capacity: Int = LOG_PENDING_CAPACITY,
    urgentReserve: Int = LOG_URGENT_RESERVE,
    private val nanoTime: () -> Long = System::nanoTime,
) : AutoCloseable {
    init {
        require(capacity > 0 && urgentReserve in 1 until capacity)
    }

    private val routineLimit = capacity - urgentReserve
    private val queue = ArrayBlockingQueue<Runnable>(capacity)
    private val worker = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, queue,
        { runnable -> Thread(runnable, "applog-io").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )
    private var droppedRoutine = 0L
    private var droppedUrgent = 0L
    private var lastReportNs: Long? = null

    fun submit(
        at: Instant,
        body: String,
        urgent: Boolean,
        append: (Instant, String, Boolean) -> Unit,
    ): Boolean = submitWithCompletion(at, body, urgent, append, {}, {})

    // Only admission/accounting is under this monitor, never append, I/O or mirror IPC.
    // The typed producer owns one pending slot; completion must run even if append fails.
    @Synchronized
    fun submitWithCompletion(
        at: Instant,
        body: String,
        urgent: Boolean,
        append: (Instant, String, Boolean) -> Unit,
        afterAppend: () -> Unit,
        onComplete: () -> Unit,
    ): Boolean {
        if ((!urgent && queue.size >= routineLimit) || queue.remainingCapacity() == 0) {
            recordDrop(urgent)
            return false
        }
        val bounded = if (body.length <= LOG_ASYNC_BODY_MAX_CHARS) body else {
            val suffix = "…[truncated]"
            body.take(LOG_ASYNC_BODY_MAX_CHARS - suffix.length) + suffix
        }
        return try {
            worker.execute {
                try {
                    val dropped = takeDropped()
                    if (dropped != null) {
                        append(at, "tag=carprobe applog overload droppedRoutine=${dropped.first} droppedUrgent=${dropped.second}", false)
                    }
                    append(at, bounded, urgent)
                    afterAppend()
                } finally {
                    onComplete()
                }
            }
            true
        } catch (_: RejectedExecutionException) {
            recordDrop(urgent)
            false
        }
    }

    private fun recordDrop(urgent: Boolean) {
        if (urgent) droppedUrgent++ else droppedRoutine++
    }

    @Synchronized
    private fun takeDropped(): Pair<Long, Long>? {
        if (droppedRoutine == 0L && droppedUrgent == 0L) return null
        val now = nanoTime()
        // Monotonic elapsed time; a wall-clock correction cannot cause a report burst.
        // Keep counts until an eligible admitted write; no timer or flush task is spawned.
        val previous = lastReportNs
        if (previous != null && now - previous < LOG_OVERLOAD_REPORT_INTERVAL_NS) return null
        return (droppedRoutine to droppedUrgent).also {
            lastReportNs = now
            droppedRoutine = 0
            droppedUrgent = 0
        }
    }

    override fun close() = worker.shutdown()

    fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = worker.awaitTermination(timeout, unit)
}
