package com.magicpro97.za002launcher.domain.update

import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import com.magicpro97.za002launcher.thermal.ThermalTier
import org.junit.Assert.*
import org.junit.Test

class UpdateReadyExpiryTest {
    @Test fun silentThermalStallExpiresReadyBeforeNextCoarseResourceSample() {
        val owner = Any()
        val epoch = Any()
        val snapshot = OptionalThermalEvidence.Snapshot(owner, ThermalTier.NORMAL, 70_000, 10_000, epoch)
        val admission = requireNotNull(snapshot.admit(10_000, 70_000, 60_000))
        val proof = ReadyUpdateProof(4, "fixture", "signature")
        val consent = UpdateConsent(true, 4, false, "content://fixture/tree", true, readyProof = proof)
        fun remaining(now: Long) = updateReadyEvidenceRemaining(admission.permits(snapshot, 10_000, now), snapshot.remainingAt(now),
            70_000, 70_000, now, 1_800_000_000_000L + now - 70_000, 1_800_100_000L,
            sameReady = consent.generation == proof.generation && consent.readyProof == proof)
        assertEquals(3_001L, remaining(70_000))
        assertEquals(1L, remaining(73_000))
        assertEquals(0L, remaining(73_001)) // no collector event or changed epoch
        assertEquals(proof, consent.readyProof) // expiry is only UI evidence, not a consent mutation
        assertTrue(consent.enabled)
    }

    @Test fun exactEpochConsentAndEveryDeadlineAreRequired() {
        val owner = Any()
        val epoch = Any()
        val snapshot = OptionalThermalEvidence.Snapshot(owner, ThermalTier.NORMAL, 70_000, 10_000, epoch, 55_001)
        val admission = requireNotNull(snapshot.admit(10_000, 70_000, 60_000))
        fun remaining(s: OptionalThermalEvidence.Snapshot = snapshot, stable: Long = 10_000,
            memory: Long = 70_000, park: Long = 70_000, expiry: Long = 1_800_100_000L,
            same: Boolean = true) = updateReadyEvidenceRemaining(admission.permits(s, stable, 70_000), s.remainingAt(70_000), memory, park,
            70_000, 1_800_000_000_000L, expiry, same)
        assertEquals(2L, remaining()) // fallback actual expiry is earlier than tick expiry
        assertEquals(0L, remaining(s = snapshot.copy(normalEpoch = Any())))
        assertEquals(0L, remaining(s = snapshot.copy(owner = Any())))
        assertEquals(0L, remaining(stable = 10_001))
        assertEquals(0L, remaining(memory = 24_999))
        assertEquals(0L, remaining(park = 65_000))
        assertEquals(0L, remaining(expiry = 1_800_000_000L))
        assertEquals(0L, remaining(same = false))
        assertEquals(1L, remaining(memory = 25_000))
    }
}
