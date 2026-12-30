package com.magicpro97.za002launcher.thermal
import org.junit.Assert.*
import org.junit.Test

class OptionalThermalEvidenceTest {
    @Test fun unknownOrStaleOrOldOwnerNeverAdmits() {
        val evidence = OptionalThermalEvidence()
        assertFalse(evidence.normalAt(1))
        val a = evidence.begin()
        a.publish(ThermalTier.NORMAL, 100)
        assertTrue(evidence.normalAt(100))
        assertFalse(evidence.normalAt(99))
        assertFalse(evidence.normalAt(100 + OPTIONAL_THERMAL_MAX_AGE_MS + 1))
        val resumed = 100 + OPTIONAL_THERMAL_MAX_AGE_MS + 1
        a.publish(ThermalTier.NORMAL, resumed)
        assertEquals(resumed, requireNotNull(evidence.changes.value.normalSince))
        val b = evidence.begin()
        assertFalse(evidence.normalAt(101))
        a.publish(ThermalTier.NORMAL, 102)
        a.close()
        assertFalse(evidence.normalAt(102))
        b.publish(ThermalTier.REDUCED, 102)
        assertFalse(evidence.normalAt(102))
        b.publish(ThermalTier.NORMAL, 103)
        assertTrue(evidence.normalAt(103))
        b.close()
        b.publish(ThermalTier.NORMAL, 104)
        assertFalse(evidence.normalAt(104))
    }
    @Test fun launchAdmissionCannotBorrowReplacementOrNewStabilityWindow() {
        val evidence = OptionalThermalEvidence()
        val a = evidence.begin()
        a.publish(ThermalTier.NORMAL, 1_000)
        for (at in 2_000L..61_000L step 1_000) a.publish(ThermalTier.NORMAL, at)
        val admitted = requireNotNull(evidence.changes.value.admit(1_000, 61_000, 60_000))
        assertTrue(admitted.permits(evidence.changes.value, 1_000, 61_000))
        assertTrue(evidence.changes.value.matchesHal(1))
        assertFalse(evidence.changes.value.matchesHal(0))
        // A queued worker executes after the owner is replaced at the same clock tick.
        val b = evidence.begin()
        b.publish(ThermalTier.NORMAL, 61_000)
        assertFalse(admitted.permits(evidence.changes.value, 1_000, 61_000))
        assertNull(evidence.changes.value.admit(1_000, 61_000, 60_000))
        assertNull(evidence.changes.value.admit(61_000, 61_000, 60_000))
        for (at in 62_000L..121_000L step 1_000) b.publish(ThermalTier.NORMAL, at)
        val later = requireNotNull(evidence.changes.value.admit(61_000, 121_000, 60_000))
        assertTrue(later.permits(evidence.changes.value, 61_000, 121_000))
        assertFalse(later.permits(evidence.changes.value, 0, 121_000))
        assertFalse(later.permits(evidence.changes.value, 61_001, 121_000))
        // Unknown -> normal at equal monotonic clock must still revoke old admission.
        b.publish(null, 121_000)
        b.publish(ThermalTier.NORMAL, 121_000)
        assertFalse(later.permits(evidence.changes.value, 61_000, 121_000))
    }

    @Test fun observedMismatchInvalidatesStableWindowEvenIfCachedSourceNeverChanges() {
        val evidence = OptionalThermalEvidence()
        val owner = evidence.begin()
        owner.publish(ThermalTier.NORMAL, 1_000)
        for (at in 2_000L..61_000L step 1_000) owner.publish(ThermalTier.NORMAL, at)
        val snapshot = evidence.changes.value
        var stableSince = 1_000L
        val admitted = requireNotNull(snapshot.admit(stableSince, 61_000, 60_000))
        assertTrue(snapshot.corroborateForExport(1) { stableSince = 0 })
        assertEquals(1_000L, stableSince)
        assertFalse(snapshot.corroborateForExport(0) { stableSince = 0 })
        assertEquals(0L, stableSince)
        // The direct status recovers before the listener delivers any transition.
        assertTrue(snapshot.corroborateForExport(1) { stableSince = 0 })
        assertFalse(admitted.permits(snapshot, stableSince, 61_000))
        assertNull(snapshot.admit(stableSince, 61_000, 60_000))
        stableSince = 61_000
        assertNull(snapshot.admit(stableSince, 61_000, 60_000))
        assertFalse(snapshot.corroborateForExport(null) { stableSince = 0 })
        assertEquals(0L, stableSince)
    }

    @Test fun fallbackDeadlineIsAbsoluteNotRefreshedByTick() {
        val evidence = OptionalThermalEvidence()
        val owner = evidence.begin()
        owner.publish(ThermalTier.NORMAL, 14_900, 0)
        assertTrue(evidence.normalAt(15_000))
        assertTrue(evidence.changes.value.matchesHal(0))
        assertFalse(evidence.changes.value.matchesHal(1))
        assertFalse(evidence.normalAt(15_001))
        assertEquals(101L, evidence.changes.value.remainingAt(14_900))
        owner.publish(ThermalTier.NORMAL, 15_001, 0)
        assertFalse(evidence.normalAt(15_001))
    }

    @Test fun absentHalAndFailedFallbackAreUnknown() {
        assertFalse(optionalThermalKnown(false, 0, null, 500))
        assertFalse(optionalThermalKnown(true, 0, null, 500))
        assertTrue(optionalThermalKnown(true, 1, null, 500))
        assertFalse(optionalThermalKnown(true, -1, null, 500))
        assertTrue(optionalThermalKnown(false, 0, 450, 500))
        assertFalse(optionalThermalKnown(false, 0, 501, 500))
        assertFalse(optionalThermalKnown(false, 0, 450, 450 + OPTIONAL_FALLBACK_MAX_AGE_MS + 1))
    }
}
