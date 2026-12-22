package com.magicpro97.za002launcher.detect

import org.junit.Assert.*
import org.junit.Test

class Stock360HandoverTest {
    @Test
    fun cancelledRequestCannotActivateWhenTheOldDeviceCloses() {
        val gate = Stock360Handover()
        assertTrue(gate.acquireCamera())
        val first = checkNotNull(gate.begin())
        var acknowledgments = 0
        try {
            gate.awaitIdle(first) { acknowledgments++ }
            assertNull(gate.begin())
            assertFalse(gate.activate(first))
        } finally {
            gate.cancel(first)
            gate.releaseCamera()
        }
        assertEquals(0, acknowledgments)
        val second = checkNotNull(gate.begin())
        try {
            gate.awaitIdle(first) { acknowledgments++ }
            gate.awaitIdle(second) { acknowledgments++ }
            assertEquals(1, acknowledgments)
            assertTrue(gate.activate(second))
            assertFalse(gate.activate(second))
            assertFalse(gate.acquireCamera())
        } finally {
            gate.cancel(second)
        }
    }

    @Test
    fun openingOrClosingCameraMustReleaseBeforeAcknowledgment() {
        val gate = Stock360Handover()
        assertTrue(gate.acquireCamera())
        val token = checkNotNull(gate.begin())
        val trace = mutableListOf("yield")
        try {
            gate.awaitIdle(token) { trace += "ack" }
            assertFalse(gate.activate(token))
            trace += "onClosed"
            gate.releaseCamera()
            assertTrue(gate.activate(token))
            trace += "launch"
            assertEquals(listOf("yield", "onClosed", "ack", "launch"), trace)
        } finally {
            gate.cancel(token)
        }
    }
}
