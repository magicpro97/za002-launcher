package com.magicpro97.za002launcher.resource

import org.junit.Assert.*
import org.junit.Test

class PersistedGrantTransactionsTest {
    @Test fun simultaneousSameUriSelectionHasOnlyOneOwnerEvenIfOsGrantLaterDisappears() {
        var logClaim: PersistedGrantClaim = PersistedGrantClaim.Absent
        var updaterClaim: PersistedGrantClaim = PersistedGrantClaim.Absent
        var osModes = 0
        val owners = PersistedGrantTransactions({ logClaim }, { updaterClaim })
        val uri = "content://fixture/tree/shared"
        val log = requireNotNull(owners.tryAcquire(GrantOwner.LOG_SYNC))
        assertTrue(log.canTouch(uri))
        assertEquals(0, osModes)
        // Competing async chooser result cannot observe the same absent app-level grant.
        assertNull(owners.tryAcquire(GrantOwner.UPDATER))
        osModes = 3
        logClaim = PersistedGrantClaim.Reserved(uri)
        log.close()
        val updater = requireNotNull(owners.tryAcquire(GrantOwner.UPDATER))
        assertFalse(updater.canTouch(uri))
        assertEquals(3, osModes)
        assertTrue(updater.canTouch("content://fixture/tree/other"))
        updater.close()
        // OS release succeeded, but a durable clear failed: the old reservation still vetoes.
        osModes = 0
        requireNotNull(owners.tryAcquire(GrantOwner.UPDATER)).use {
            assertFalse(it.canTouch(uri))
            assertEquals(0, osModes)
        }
        logClaim = PersistedGrantClaim.Absent
        requireNotNull(owners.tryAcquire(GrantOwner.UPDATER)).use {
            assertTrue(it.canTouch(uri))
            updaterClaim = PersistedGrantClaim.Reserved(uri)
            osModes = 1
        }
        requireNotNull(owners.tryAcquire(GrantOwner.LOG_SYNC)).use {
            assertFalse(it.canTouch(uri))
            assertEquals(1, osModes) // no READ revoke from the other owner's grant
        }
    }

    @Test fun offVetoCanPersistWhileCleanupBusyThenUnknownOrSharedNeverRevokes() {
        val uri = "content://fixture/tree/shared"
        var logClaim: PersistedGrantClaim = PersistedGrantClaim.Unknown
        var enabled = true
        var releases = 0
        val owners = PersistedGrantTransactions({ logClaim }, { PersistedGrantClaim.Reserved(uri) })
        val blocking = requireNotNull(owners.tryAcquire(GrantOwner.LOG_SYNC))
        // Local OFF veto precedes attempting shared grant cleanup.
        enabled = false
        val cleanup = owners.tryAcquire(GrantOwner.UPDATER)
        assertNull(cleanup)
        assertFalse(enabled)
        blocking.close()
        requireNotNull(owners.tryAcquire(GrantOwner.UPDATER)).use {
            if (it.canTouch(uri)) releases++
        }
        logClaim = PersistedGrantClaim.Reserved(uri)
        requireNotNull(owners.tryAcquire(GrantOwner.UPDATER)).use {
            if (it.canTouch(uri)) releases++
        }
        assertEquals(0, releases)
        logClaim = PersistedGrantClaim.Absent
        requireNotNull(owners.tryAcquire(GrantOwner.UPDATER)).use {
            if (it.canTouch(uri)) releases++
        }
        assertEquals(1, releases)
    }
}
