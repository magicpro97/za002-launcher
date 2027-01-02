package com.magicpro97.za002launcher.update

import com.magicpro97.za002launcher.domain.update.*
import org.junit.Assert.*
import org.junit.Test

class RecoveryProofGuardTest {
    @Test fun staleHashReturnCannotProjectOrSpendRetryAfterOffOrSuccessor() {
        val proof = ReadyUpdateProof(4, "fixture", "signature")
        val handoff = UpdateHandoff(HandoffPhase.DISPATCHING, 1_800_000_000, 401, "a".repeat(64), "b".repeat(64))
        val consent = UpdateConsent(true, 4, false, "content://fixture/tree", true, readyProof = proof, handoff = handoff)
        assertTrue(recoveryProofStillCurrent(true, consent, proof, handoff, mutating = false))
        assertFalse(recoveryProofStillCurrent(false, consent, proof, handoff, mutating = false))
        assertFalse(recoveryProofStillCurrent(true, consent, proof, handoff, mutating = true))
        val off = consent.copy(enabled = false, guard = true, generation = 5, readyProof = proof.copy(generation = 5))
        assertFalse(recoveryProofStillCurrent(true, off, proof, handoff, mutating = false))
        assertFalse(recoveryProofStillCurrent(true, consent.copy(handoff = handoff.copy(phase = HandoffPhase.RETURNED)),
            proof, handoff, mutating = false))
    }
    @Test fun newThermalEpochCannotCommitInstalledProofEvenWhenNormal() {
        val owner = Any()
        val epoch = Any()
        assertTrue(sameRecoveryThermalEpoch(owner, epoch, owner, epoch))
        assertFalse(sameRecoveryThermalEpoch(owner, epoch, owner, Any()))
        assertFalse(sameRecoveryThermalEpoch(owner, epoch, Any(), epoch))
        assertFalse(sameRecoveryThermalEpoch(null, null, null, null))
    }
}
