package com.magicpro97.za002launcher.update

import com.magicpro97.za002launcher.domain.update.UpdateConsent
import com.magicpro97.za002launcher.domain.update.UpdateHomeState
import com.magicpro97.za002launcher.domain.update.UpdateSourceCapability
import org.junit.Assert.*
import org.junit.Test

class UpdaterSetupUiTest {
    private val selected = UpdateConsent(enabled = true, generation = 1, source = "content://fixture/tree/mock", ownedRead = true)

    @Test fun unconfiguredConsentIsImmediatelyPausedNotAutomaticUpdateOn() {
        // Same setup projection is used immediately after selection and on process startup.
        val state = updaterSetupUi(selected, pickerAvailable = true, trustConfigured = false)
        assertEquals(UpdaterStatus.PAUSED, state.status)
        assertFalse(state.enabled)
        assertFalse(state.canChoose)
        assertTrue(state.recoverable)
        assertEquals(UpdateHomeState.HIDDEN, state.homeState)
        assertEquals(UpdateSourceCapability.NOT_CHECKED, state.lastSourceCapability)
        assertTrue(selected.usable)  // independent internal listing consent stays active
    }

    @Test fun listingCapabilityNeverChangesPausedTrustStateOrEnablesDownload() {
        val state = updaterPausedUi(selected, trustConfigured = false, source = UpdateSourceCapability.LISTING_AVAILABLE)
        assertEquals(UpdaterStatus.PAUSED, state.status)
        assertFalse(state.enabled)
        assertFalse(state.canChoose)
        assertTrue(state.recoverable)
        assertEquals(UpdateSourceCapability.LISTING_AVAILABLE, state.lastSourceCapability)
        assertEquals(UpdateHomeState.HIDDEN, state.homeState)
    }

    @Test fun offOrUnsupportedIsNotAnOptInAndTrustedSelectionStillWaits() {
        val off = updaterSetupUi(UpdateConsent(), pickerAvailable = true, trustConfigured = false)
        assertEquals(UpdaterStatus.OFF, off.status)
        assertTrue(off.canChoose)
        assertFalse(off.enabled)
        assertFalse(off.recoverable)
        val unavailable = updaterSetupUi(UpdateConsent(), pickerAvailable = false, trustConfigured = false)
        assertEquals(UpdaterStatus.UNAVAILABLE, unavailable.status)
        assertFalse(unavailable.canChoose)
        assertFalse(unavailable.enabled)
        val trusted = updaterSetupUi(selected, pickerAvailable = true, trustConfigured = true)
        assertEquals(UpdaterStatus.WAITING, trusted.status)
        assertTrue(trusted.enabled)
        assertFalse(trusted.canChoose)
        assertEquals(UpdateHomeState.HIDDEN, trusted.homeState)
        assertEquals(UpdaterStatus.PAUSED, updaterSetupUi(selected.copy(guard = true), true, true).status)
    }
}
