package com.magicpro97.za002launcher.domain.update

import org.junit.Assert.*
import org.junit.Test

class UpdateAdmissionTest {
    private val eligible = UpdateEligibility(true, true, true, true, true, true, true, true, true)
    @Test fun noPluginOrInstallAdmissionWithoutEveryPositivePrerequisite() {
        assertTrue(eligible.permitted)
        for (blocked in listOf(eligible.copy(consented = false), eligible.copy(durableGuardClear = false),
            eligible.copy(trustedSource = false), eligible.copy(parked = false), eligible.copy(internet = false),
            eligible.copy(stableResources = false), eligible.copy(diskRunway = false),
            eligible.copy(essentialWorkClear = false), eligible.copy(laneIdle = false)))
            assertFalse(blocked.permitted)
    }
    @Test fun capabilityAdmissionDoesNotAuthorizeTrustedUpdate() {
        val unconfigured = eligible.copy(trustedSource = false)
        assertTrue(unconfigured.probePermitted)
        assertFalse(unconfigured.permitted)
        for (blocked in listOf(unconfigured.copy(consented = false), unconfigured.copy(durableGuardClear = false),
            unconfigured.copy(parked = false), unconfigured.copy(internet = false), unconfigured.copy(stableResources = false),
            unconfigured.copy(diskRunway = false), unconfigured.copy(essentialWorkClear = false),
            unconfigured.copy(laneIdle = false))) assertFalse(blocked.probePermitted)
    }
    @Test fun dailyAdmissionNoBurstAfterRestartOrClockReset() {
        assertTrue(updateCheckDue(1, null))
        assertFalse(updateCheckDue(1, 2))
        assertFalse(updateCheckDue(2 + UPDATE_CHECK_INTERVAL_MS - 1, 2))
        assertTrue(updateCheckDue(2 + UPDATE_CHECK_INTERVAL_MS, 2))
        assertFalse(updateCheckDue(-1, null))
    }
    @Test fun confirmedRebootUsesCredibleWallIntervalNotOldElapsedUptime() {
        val wall = 1_800_000_000_000L
        val prior = UpdateConsent(lastCheckMs = 36_000_000L, lastCheckWallMs = wall, lastBootCount = 4)
        assertFalse(updateCheckDue(prior, 1000, wall + 1000, 5))
        assertTrue(updateCheckDue(prior, 1000, wall + UPDATE_CHECK_INTERVAL_MS, 5))
        assertFalse(updateCheckDue(prior, 1000, wall + UPDATE_CHECK_INTERVAL_MS, 4))
        assertFalse(updateCheckDue(prior, 1000, wall + UPDATE_CHECK_INTERVAL_MS, null))
        assertFalse(updateCheckDue(prior, 1000, 0, 5))
    }

    @Test fun rightHeaderNeverMovesExistingTargets() {
        assertTrue(updateHeaderFits(464, 1282, 1362, false))
        assertFalse(updateHeaderFits(464, 1283, 1362, false))
        assertFalse(updateHeaderFits(464, 1282, 1361, false))
        assertFalse(updateHeaderFits(464, 1282, 1362, true))
        assertFalse(updateHeaderFits(463, 1282, 1362, false))
    }
}
