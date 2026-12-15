package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Verifies [yieldCamera2] ordering contract and thread-independence. */
class CameraYieldTest {

    @Test
    fun closeOrder_sessionBeforeDevice_thenOnClosed() {
        val events = mutableListOf<String>()
        yieldCamera2(
            closeSession = { events += "session" },
            closeDevice = { events += "device" },
            onClosed = { events += "closed" },
        )
        assertEquals(listOf("session", "device", "closed"), events)
    }

    @Test
    fun oem_notified_only_after_both_camera_objects_closed() {
        val events = mutableListOf<String>()
        yieldCamera2(
            closeSession = { events += "sess-close" },
            closeDevice = { events += "dev-close" },
            onClosed = { events += "notify-oem" },
        )
        val notifyIdx = events.indexOf("notify-oem")
        assertTrue("session must close before OEM notify", events.indexOf("sess-close") < notifyIdx)
        assertTrue("device must close before OEM notify", events.indexOf("dev-close") < notifyIdx)
    }

    @Test
    fun releaseNotBlockedByBusyDetectThread() {
        // Camera close runs on the calling thread, never blocked by the detect HandlerThread.
        var callerThread: Thread? = null
        val latch = CountDownLatch(1)

        // Simulate a busy "detect" HandlerThread doing TFLite inference.
        val detectThread = Thread { Thread.sleep(500) }.also { it.name = "detect"; it.start() }

        // Camera yield from "main": must complete without waiting for detectThread.
        yieldCamera2(
            closeSession = { callerThread = Thread.currentThread() },
            closeDevice = null,
            onClosed = { latch.countDown() },
        )

        assertTrue("yield must complete immediately, not block on detect thread",
            latch.await(100, TimeUnit.MILLISECONDS))
        assertNotEquals("detect", callerThread?.name)
        detectThread.join()
    }

    @Test
    fun nullsAreSkipped_onlyOnClosedCalled() {
        val events = mutableListOf<String>()
        yieldCamera2(closeSession = null, closeDevice = null, onClosed = { events += "closed" })
        assertEquals(listOf("closed"), events)
    }
}
