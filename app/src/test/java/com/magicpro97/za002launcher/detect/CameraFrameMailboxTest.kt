package com.magicpro97.za002launcher.detect

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors

class CameraFrameMailboxTest {
    @Test
    fun cameraCanDrainWhileInferenceOwnsTheOtherSlot() {
        val mailbox = CameraFrameMailbox { IntArray(1) }
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        assertTrue(mailbox.offer { it[0] = 1 })
        val consumer = executor.submit<Boolean> {
            mailbox.take {
                started.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
                check(it[0] == 1)
            }
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            for (frame in 2..17) assertFalse(mailbox.offer { it[0] = frame })
            assertEquals(15L, mailbox.drops)
            resume.countDown()
            assertTrue(consumer.get(5, TimeUnit.SECONDS))
            assertTrue(mailbox.take { assertEquals(17, it[0]) })
            assertFalse(mailbox.take { error("queue should be empty") })
            assertTrue(mailbox.offer { it[0] = 18 })
            mailbox.clear()
            assertFalse(mailbox.take { error("stale frame survived close") })
        } finally {
            resume.countDown()
            executor.shutdownNow()
        }
    }
}
