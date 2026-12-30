package com.magicpro97.za002launcher.thermal

import org.junit.Assert.*
import org.junit.Test

class ThermalDemandEligibilityTest {
    @Test fun everyNonthermalTransferGateAndDueWorkIsRequired() {
        val due = ThermalDemandEligibility(true, true, true, true, true, true, true, true)
        assertTrue(due.wanted)
        listOf(due.copy(consent = false), due.copy(parked = false), due.copy(freshMemory = false),
            due.copy(network = false), due.copy(ownedGrant = false), due.copy(disk = false),
            due.copy(essentialClear = false), due.copy(due = false)).forEach { assertFalse(it.wanted) }
        assertTrue(due.copy(due = false, activeWork = true).wanted)
        assertTrue(due.copy(due = false, ready = true).wanted)
        assertFalse(due.copy(due = false, ready = true, ownedGrant = false).wanted)
        assertFalse(due.copy(due = false, activeWork = true, parked = false).wanted)
    }
    @Test fun localReadbackIsNotProviderAdmissionAndStillRequiresConsentAndRealPark() {
        val local = ThermalDemandEligibility(true, true, true, false, false, false, true, true,
            localReadback = true)
        assertTrue(local.wanted)
        assertFalse(local.copy(consent = false).wanted)
        assertFalse(local.copy(parked = false).wanted)
        assertFalse(local.copy(freshMemory = false).wanted)
        assertFalse(local.copy(essentialClear = false).wanted)
        assertFalse(local.copy(localReadback = false).wanted)
    }
}
