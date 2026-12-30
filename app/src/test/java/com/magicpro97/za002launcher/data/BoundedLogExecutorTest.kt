package com.magicpro97.za002launcher.data

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class BoundedLogExecutorTest {
    @Test(timeout = 10_000)
    fun stalledWriterBoundsTheBacklogReservesUrgentSlotsAndRecovers() {
        val executor = BoundedLogExecutor(capacity = 4, urgentReserve = 1)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val recovered = CountDownLatch(1)
        val seen = mutableListOf<String>()
        val now = Instant.parse("2026-12-27T00:00:00Z")
        val append: (Instant, String, Boolean) -> Unit = { _, body, _ ->
            if (body == "first") {
                started.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
            }
            seen += body
            if (body == "urgent") recovered.countDown()
        }
        try {
            assertTrue(executor.submit(now, "first", false, append))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            repeat(3) { assertTrue(executor.submit(now, "routine-$it", false, append)) }
            repeat(1_000) { assertFalse(executor.submit(now, "drop-$it", false, append)) }
            assertTrue(executor.submit(now, "urgent", true, append))
            assertFalse(executor.submit(now, "extra urgent", true, append))
            resume.countDown()
            assertTrue(recovered.await(5, TimeUnit.SECONDS))
            assertTrue(executor.submit(now, "after", false, append))
        } finally {
            resume.countDown()
            executor.close()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
        assertEquals(listOf("first", "routine-0", "routine-1", "routine-2", "urgent", "after"),
            seen.filterNot { it.startsWith("tag=carprobe applog overload") })
        assertEquals(1, seen.count { it == "tag=carprobe applog overload droppedRoutine=1000 droppedUrgent=1" })
    }

    @Test(timeout = 10_000)
    fun sustainedOverflowIsRateLimitedAndPendingCountsSurviveUntilNextEligibleWrite() {
        val clock = AtomicLong(0)
        val executor = BoundedLogExecutor(capacity = 2, urgentReserve = 1, nanoTime = clock::get)
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val blockStarted = CountDownLatch(1)
        val releaseBlock = CountDownLatch(1)
        val withinWritten = CountDownLatch(1)
        val urgentWritten = CountDownLatch(1)
        val seen = mutableListOf<String>()
        val append: (Instant, String, Boolean) -> Unit = { _, body, _ ->
            seen += body
            when (body) {
                "first" -> {
                    firstStarted.countDown()
                    check(releaseFirst.await(5, TimeUnit.SECONDS))
                }
                "block" -> {
                    blockStarted.countDown()
                    check(releaseBlock.await(5, TimeUnit.SECONDS))
                }
                "within" -> withinWritten.countDown()
                "urgent" -> urgentWritten.countDown()
            }
        }
        fun submit(body: String, urgent: Boolean = false) =
            executor.submit(Instant.EPOCH, body, urgent, append)
        try {
            assertTrue(submit("first"))
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
            assertTrue(submit("block"))
            repeat(2) { assertFalse(submit("drop-$it")) }
            releaseFirst.countDown()
            // The first overload report precedes "block". Generate more losses during its write.
            assertTrue(blockStarted.await(5, TimeUnit.SECONDS))
            clock.set(TimeUnit.SECONDS.toNanos(8) - 1)
            assertTrue(submit("within"))
            repeat(3) { assertFalse(submit("drop-$it")) }
            assertTrue(submit("urgent", true))
            assertFalse(submit("drop-urgent", true))
            releaseBlock.countDown()
            assertTrue(withinWritten.await(5, TimeUnit.SECONDS))
            // Ensure urgent is drained before advancing the injected clock.
            assertTrue(urgentWritten.await(5, TimeUnit.SECONDS))
            // A later admitted entry at the boundary must flush the accumulated losses once.
            clock.set(TimeUnit.SECONDS.toNanos(8))
            assertTrue(submit("later", true))
        } finally {
            releaseFirst.countDown()
            releaseBlock.countDown()
            executor.close()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
        assertEquals(listOf(
            "first",
            "tag=carprobe applog overload droppedRoutine=2 droppedUrgent=0",
            "block", "within", "urgent",
            "tag=carprobe applog overload droppedRoutine=3 droppedUrgent=1",
            "later",
        ), seen)
    }

    @Test(timeout = 10_000)
    fun oversizedBodiesAreTruncatedBeforeQueueRetention() {
        val executor = BoundedLogExecutor(capacity = 2, urgentReserve = 1)
        val seen = mutableListOf<String>()
        val oversized = "tag=carprobe cam " + "x".repeat(100_000)
        try {
            assertTrue(executor.submit(Instant.EPOCH, oversized, true) { _, body, urgent ->
                assertTrue(urgent)
                seen += body
            })
        } finally {
            executor.close()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
        assertEquals(1, seen.size)
        assertEquals(LOG_ASYNC_BODY_MAX_CHARS, seen.single().length)
        assertTrue(seen.single().startsWith("tag=carprobe cam "))
        assertTrue(seen.single().endsWith("…[truncated]"))
    }
}
