package com.magicpro97.za002launcher.update

import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class RecoveryDemandGateTest {
    @Test fun oldCompletionOrEarlyRefusalCannotClearSuccessor() {
        val wanted = mutableListOf<Boolean>()
        val gate = RecoveryDemandGate { wanted += it }
        val old = requireNotNull(gate.claim())
        assertTrue(old.set(true))
        assertNull(gate.claim()) // refusal cannot revoke existing claim
        old.close()
        val successor = requireNotNull(gate.claim())
        assertTrue(successor.set(true))
        assertFalse(old.set(false))
        old.close()
        assertEquals(listOf(true, false, true), wanted)
        assertTrue(successor.current())
        successor.close()
        assertEquals(listOf(true, false, true, false), wanted)
    }

    @Test fun cancellationBeforeAttachCannotLeaveAStaleDemandOrJob() {
        val wanted = mutableListOf<Boolean>()
        val gate = RecoveryDemandGate { wanted += it }
        val abandoned = requireNotNull(gate.claim())
        abandoned.set(true)
        gate.cancelActive()
        val successor = requireNotNull(gate.claim())
        successor.set(true)
        val lateJob = Job()
        abandoned.attach(lateJob)
        assertTrue(lateJob.isCancelled)
        assertTrue(successor.current())
        assertEquals(listOf(true, false, true), wanted)
        successor.close()
    }
    @Test fun completedBeforeStartReleasesClaimWithoutClearingLaterOwner() {
        val wanted = mutableListOf<Boolean>()
        val gate = RecoveryDemandGate { wanted += it }
        val abandoned = requireNotNull(gate.claim())
        val job = Job().apply { cancel() }
        abandoned.attach(job)
        val successor = requireNotNull(gate.claim())
        successor.set(true)
        abandoned.close()
        assertTrue(successor.current())
        assertEquals(listOf(false, true), wanted)
        successor.close()
    }

    @Test fun returnedCallbackWhileDispatchingAttemptIsTerminalCannotBeDropped() {
        val wanted = mutableListOf<Boolean>()
        val gate = RecoveryDemandGate { wanted += it }
        val dispatching = requireNotNull(gate.claimOrRequest("generation4:DISPATCHING"))
        dispatching.set(true)
        assertNull(gate.claimOrRequest("generation4:RETURNED")) // callback during old inspect
        assertTrue(dispatching.releaseOrContinue()) // old terminal response must re-read
        assertTrue(dispatching.current())
        assertNull(gate.claimOrRequest("generation4:RETURNED")) // duplicate doesn't spin
        assertFalse(dispatching.releaseOrContinue()) // atomic terminal release
        val successor = requireNotNull(gate.claimOrRequest("generation5:RETURNED"))
        successor.set(true)
        dispatching.close() // old finally cannot release successor
        assertTrue(successor.current())
        assertEquals(listOf(true, false, true), wanted)
        successor.close()
    }

    @Test fun callbackAfterTerminalReleaseBeforeOldCloseClaimsSuccessor() {
        val gate = RecoveryDemandGate {}
        val old = requireNotNull(gate.claimOrRequest("DISPATCHING"))
        assertFalse(old.releaseOrContinue())
        val returned = requireNotNull(gate.claimOrRequest("RETURNED"))
        old.close()
        assertTrue(returned.current())
        returned.close()
    }

}
