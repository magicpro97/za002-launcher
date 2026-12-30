package com.magicpro97.za002launcher.update

import com.magicpro97.za002launcher.domain.update.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class UpdateConsentStoreTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun durableGuardAndPendingFaultNeitherAuthorizeRestart() {
        val dir = temp.newFolder()
        val store = UpdateConsentStore(dir) {}
        val on = UpdateConsent(true, 1, false, "content://fixture/tree", true)
        assertTrue(store.save(on))
        assertTrue(store.load().usable)
        val guarded = requireNotNull(guardedUpdateMutation(on, store::save))
        assertFalse(store.load().usable)
        val faulty = UpdateConsentStore(dir) { throw IOException("fixture") }
        assertFalse(faulty.save(guarded.copy(enabled = false)))
        assertTrue(runCatching { store.load() }.isFailure)
    }
    @Test fun persistedHandoffPhasesSurviveStoreReopenAndOffGuardRetainsProof() {
        val dir = temp.newFolder()
        val store = UpdateConsentStore(dir) {}
        val hash = "a".repeat(64)
        val proof = ReadyUpdateProof(1, "fixture metadata", "fixture signature")
        val prepared = UpdateHandoff(HandoffPhase.PREPARED, 1_800_000_000, 401, hash, hash)
        val state = UpdateConsent(true, 1, false, "content://fixture/tree", true,
            lastAttemptedHash = hash, attemptedVersion = 402, attemptedSequence = 12,
            readyProof = proof, handoff = prepared)
        assertTrue(store.save(state))
        assertEquals(state, UpdateConsentStore(dir) {}.load())
        val dispatch = state.copy(handoff = prepared.copy(phase = HandoffPhase.DISPATCHING))
        assertTrue(store.save(dispatch))
        val restart = UpdateConsentStore(dir) {}.load()
        assertEquals(HandoffPhase.DISPATCHING, restart.handoff?.phase)
        val guarded = requireNotNull(guardedUpdateMutation(restart, store::save))
        assertTrue(guarded.handoffPending)
        assertEquals(guarded.generation, guarded.readyProof?.generation)
        assertFalse(guarded.usable)
    }

    @Test fun absenceIsDistinctFromPendingSymlinkAndNonregularLedger() {
        val dir = temp.newFolder()
        val store = UpdateConsentStore(dir) {}
        assertEquals(UpdateConsent(), store.load())
        val pending = java.io.File(dir, "update-consent-v1.pending")
        assertTrue(pending.mkdir())
        assertTrue(runCatching { store.load() }.isFailure)
        assertTrue(pending.delete())
        val file = java.io.File(dir, "update-consent-v1.bin")
        java.nio.file.Files.createSymbolicLink(file.toPath(), java.io.File(dir, "missing").toPath())
        assertTrue(runCatching { store.load() }.isFailure)
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        assertTrue(runCatching { store.load() }.isFailure)
    }
    @Test fun actualUpdaterLedgerClaimsFailClosed() {
        val dir = temp.newFolder()
        val store = UpdateConsentStore(dir) {}
        val claim = { com.magicpro97.za002launcher.resource.updaterClaim(dir) }
        val c = com.magicpro97.za002launcher.resource.PersistedGrantClaim.Absent
        assertEquals(c, claim())
        val uri = "content://fixture/tree"
        val on = UpdateConsent(true, 1, false, uri, true)
        assertTrue(store.save(on))
        assertEquals(com.magicpro97.za002launcher.resource.PersistedGrantClaim.Reserved(uri), claim())
        assertTrue(store.save(UpdateConsent(ledgerUnknown = true)))
        assertEquals(com.magicpro97.za002launcher.resource.PersistedGrantClaim.Unknown, claim())
        java.io.File(dir, "update-consent-v1.pending").writeText("interrupted")
        assertEquals(com.magicpro97.za002launcher.resource.PersistedGrantClaim.Unknown, claim())
    }

    @Test fun corruptOffNeverOverwritesUnexpectedPendingOrLinkedPaths() {
        val dir = temp.newFolder()
        val outside = temp.newFile().apply { writeText("unrelated") }
        val store = UpdateConsentStore(dir) {}
        val unknownOff = UpdateConsent(ledgerUnknown = true)
        val pending = java.io.File(dir, "update-consent-v1.pending")
        val ledger = java.io.File(dir, "update-consent-v1.bin")
        java.nio.file.Files.createSymbolicLink(pending.toPath(), outside.toPath())
        assertFalse(store.save(unknownOff))
        assertEquals("unrelated", outside.readText())
        assertTrue(java.nio.file.Files.isSymbolicLink(pending.toPath()))
        assertTrue(pending.delete())
        pending.writeText("unfinished")
        assertFalse(store.save(unknownOff))
        assertEquals("unfinished", pending.readText())
        assertTrue(pending.delete())
        java.nio.file.Files.createSymbolicLink(ledger.toPath(), outside.toPath())
        assertFalse(store.save(unknownOff))
        assertEquals("unrelated", outside.readText())
        assertTrue(java.nio.file.Files.isSymbolicLink(ledger.toPath()))
        assertTrue(ledger.delete())
        assertTrue(ledger.mkdir())
        assertFalse(store.save(unknownOff))
        assertTrue(ledger.isDirectory)
        val linkDirectory = java.io.File(temp.root, "linked-updater")
        java.nio.file.Files.createSymbolicLink(linkDirectory.toPath(), dir.toPath())
        assertFalse(UpdateConsentStore(linkDirectory) {}.save(unknownOff))
        assertTrue(ledger.isDirectory)
    }
    @Test fun corruptRegularLedgerCanOnlyBecomeDurableUnknownOff() {
        val dir = temp.newFolder()
        java.io.File(dir, "update-consent-v1.bin").writeText("invalid ledger")
        val store = UpdateConsentStore(dir) {}
        assertTrue(runCatching { store.load() }.isFailure)
        assertTrue(store.save(UpdateConsent(ledgerUnknown = true)))
        assertTrue(store.load().ledgerUnknown)
        assertFalse(store.load().usable)
    }

    @Test fun publisherBindingSurvivesRebootAndLegacyProbeCannotAuthorizeDownload() {
        val dir = temp.newFolder()
        val store = UpdateConsentStore(dir) {}
        val on = UpdateConsent(true, 1, false, "content://fixture/tree", true)
        val publisher = "a".repeat(64)
        assertTrue(store.save(on.copy(authorizedPublisher = publisher)))
        assertTrue(store.load().publisherAuthorized(publisher))
        assertFalse(store.load().publisherAuthorized("b".repeat(64)))
        assertFalse(store.load().publisherAuthorized(null))
        assertTrue(store.save(on))
        val ledger = java.io.File(dir, "update-consent-v1.bin")
        val v4 = ledger.readBytes().dropLast(2).toByteArray() // v5 appends empty UTF publisher
        java.nio.ByteBuffer.wrap(v4).putInt(4)
        ledger.writeBytes(v4)
        assertTrue(store.load().usable)
        assertFalse(store.load().publisherAuthorized(publisher))
        assertTrue(store.save(on.copy(authorizedPublisher = publisher, guard = true)))
        assertFalse(store.load().publisherAuthorized(publisher))
    }

}
