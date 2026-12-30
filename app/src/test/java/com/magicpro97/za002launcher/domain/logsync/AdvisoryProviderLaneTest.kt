package com.magicpro97.za002launcher.domain.logsync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AdvisoryProviderLaneTest {
    @Test fun oldAdvisoryCannotReviveAfterOffEvenIfLocalSaveFailed() {
        assertTrue(canApplyDiagnosticAdvisory(true, 1, 1, false, false))
        assertFalse(canApplyDiagnosticAdvisory(true, 1, 2, false, false))
        assertFalse(canApplyDiagnosticAdvisory(true, 1, 1, true, false))
        assertFalse(canApplyDiagnosticAdvisory(true, 1, 1, false, true))
        assertFalse(canApplyDiagnosticAdvisory(false, 1, 1, false, false))
    }

    @Test fun contentionIsNotAnAdmittedFailureAndCompletionOwnsReservation() = runTest {
        val lane = AdvisoryProviderLane(backgroundScope)
        var completed = 0
        var calls = 0
        assertTrue(lane.tryAcquire())
        assertNull(lane.readAdmitted(100, { completed++ }) { calls++; true })
        assertEquals(0, completed)
        assertEquals(0, calls)
        lane.release()
        val blocked = CompletableDeferred<Boolean>()
        val first = async { lane.readAdmitted(100, { completed++ }) { calls++; blocked.await() } }
        assertEquals(false, first.await())
        assertEquals(1, calls)
        assertEquals(0, completed)
        assertNull(lane.readAdmitted(100, { completed++ }) { calls++; true })
        blocked.complete(true)
        testScheduler.runCurrent()
        assertEquals(1, completed)
        assertFalse(lane.busy)
    }

    @Test fun timeoutDoesNotQueueOrAdmitAnotherProviderReadUntilQuiescent() = runTest {
        val lane = AdvisoryProviderLane(backgroundScope)
        val blocked = CompletableDeferred<Boolean>()
        var calls = 0
        val first = async { lane.read(100) { calls++; blocked.await() } }
        assertFalse(first.await())
        assertTrue(lane.busy)
        assertFalse(lane.read(100) { calls++; true })
        assertNull(lane.exclusive { calls++; true })
        assertEquals(1, calls)
        blocked.complete(true)
        testScheduler.runCurrent()
        assertFalse(lane.busy)
        assertTrue(lane.read(100) { calls++; true })
        assertEquals(2, calls)
    }
}
