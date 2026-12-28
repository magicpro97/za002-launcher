package com.magicpro97.za002launcher.resource

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

class OptionalIoLeaseTest {
    @Test fun nonQueuedCrossOwnerLeaseAndIdempotentRelease() {
        val shared = OptionalIoLease()
        val log = requireNotNull(shared.tryAcquire())
        assertTrue(shared.busy)
        assertNull(shared.tryAcquire()) // updater cannot queue
        log.close()
        val update = requireNotNull(shared.tryAcquire())
        log.close() // old token can never release another owner's work
        assertTrue(shared.busy)
        assertNull(shared.tryAcquire())
        update.close()
        assertFalse(shared.busy)
    }

    @Test fun abandonedWaitDoesNotReleaseStillRunningProvider() = runTest {
        val shared = OptionalIoLease()
        val started = CompletableDeferred<Unit>()
        val actualReturn = CompletableDeferred<Unit>()
        val operation = async {
            requireNotNull(shared.tryAcquire()).use {
                started.complete(Unit)
                actualReturn.await()
            }
        }
        started.await()
        assertNull(withTimeoutOrNull(10) { operation.await(); true })
        assertNull(shared.tryAcquire())
        actualReturn.complete(Unit)
        operation.await()
        requireNotNull(shared.tryAcquire()).close()
        assertFalse(shared.busy)
    }
}
