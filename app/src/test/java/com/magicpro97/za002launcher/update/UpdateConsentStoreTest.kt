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

}
