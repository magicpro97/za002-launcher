package com.magicpro97.za002launcher.domain.update

import org.junit.Assert.*
import org.junit.Test

class UpdateConsentTest {
    @Test fun failureBeforeGuardMakesNoConsentChangeAndGuardSurvivesInterruptedOff() {
        val original = UpdateConsent(true, 1, false, "content://fixture/selected", true)
        var durable = original
        assertNull(guardedUpdateMutation(original) { false })
        assertEquals(original, durable)
        val guarded = requireNotNull(guardedUpdateMutation(original) { durable = it; true })
        assertFalse(guarded.usable)
        // Both OFF write and OS release may fail. Restart using durable guarded state never reads.
        assertFalse(durable.usable)
        assertTrue(original.usable)
    }

    @Test fun dailyCheckStampMustBeDurableBeforeProviderReadAndSharedReadNeverReleased() {
        val state = UpdateConsent(true, 1, false, "content://fixture/selected", true)
        assertNull(updateCheckAdmission(state, 10) { false })
        val admitted = requireNotNull(updateCheckAdmission(state, 10) { true })
        assertNull(updateCheckAdmission(admitted, 11) { true })
        assertTrue(shouldReleaseUpdateRead(true, true, false, true))
        assertFalse(shouldReleaseUpdateRead(true, true, true, true))
        assertFalse(shouldReleaseUpdateRead(false, true, false, true))
        assertFalse(shouldReleaseUpdateRead(true, true, false, false))
    }
    @Test fun lostParkBeforeOwnedReleaseCannotBeAcknowledgedAsOff() {
        assertEquals(ReadReleaseDecision.RELEASE, updateReadReleaseDecision(true, true, false, true, true))
        assertEquals(ReadReleaseDecision.BLOCKED, updateReadReleaseDecision(true, true, false, true, false))
        assertEquals(ReadReleaseDecision.BLOCKED, updateReadReleaseDecision(true, true, false, false, true))
        assertEquals(ReadReleaseDecision.PRESERVE, updateReadReleaseDecision(true, true, true, true, false))
        assertEquals(ReadReleaseDecision.ALREADY_ABSENT, updateReadReleaseDecision(true, false, false, true, false))
        assertFalse(UpdateConsent(enabled = true, generation = 1, source = "content://fixture", ledgerUnknown = true).usable)
    }

}
