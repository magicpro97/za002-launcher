package com.magicpro97.za002launcher.data.network

import org.junit.Assert.*
import org.junit.Test

class NetworkCommandStateTest {
    private val wifiIdentity = NetworkBindingIdentity()
    private val mobileIdentity = NetworkBindingIdentity()

    @Test fun explicitAdmissionRequiresCurrentCapabilityAndRealPark() {
        val initial = NetworkCommandState(wifi = AuditState.ON, mobile = AuditState.UNKNOWN, wifiIdentity = wifiIdentity)
        assertNull(initial.admit(NetworkControlId.WIFI, false))
        assertNull(initial.admit(NetworkControlId.MOBILE, true))
        val pending = initial.admit(NetworkControlId.WIFI, true)!!
        assertEquals(AuditState.OFF, pending.pending?.target)
        assertEquals(AuditState.ON, pending.wifi)
        assertNull(pending.admit(NetworkControlId.WIFI, true))
    }

    @Test fun onlyConfirmedObservationCompletesPendingAndNoOptimisticState() {
        val pending = NetworkCommandState(wifi = AuditState.ON, wifiIdentity = wifiIdentity).admit(NetworkControlId.WIFI, true)!!
        assertEquals(pending, pending.observe(NetworkCommandState(AuditState.ON, wifiIdentity = wifiIdentity)))
        val confirmed = pending.observe(NetworkCommandState(AuditState.OFF, wifiIdentity = wifiIdentity))
        assertNull(confirmed.pending)
        assertEquals(AuditState.OFF, confirmed.wifi)
    }

    @Test fun observationOfNewBindingCannotConfirmOldIntent() {
        val pending = NetworkCommandState(mobile = AuditState.ON, mobileIdentity = mobileIdentity)
            .admit(NetworkControlId.MOBILE, true)!!
        val replacement = NetworkBindingIdentity()
        val next = pending.observe(NetworkCommandState(mobile = AuditState.OFF, mobileIdentity = replacement))
        assertNull(next.pending)
        assertSame(replacement, next.mobileIdentity)
        assertNull(NetworkCommandState(mobile = AuditState.ON).admit(NetworkControlId.MOBILE, true))
    }

    @Test fun deniedOrTimeoutHidesOnlyAffectedControlAndClearsPending() {
        val pending = NetworkCommandState(AuditState.ON, AuditState.ON, wifiIdentity = wifiIdentity, mobileIdentity = mobileIdentity).admit(NetworkControlId.WIFI, true)!!
        val denied = pending.observe(NetworkCommandState(AuditState.DENIED, AuditState.ON, wifiIdentity = wifiIdentity, mobileIdentity = mobileIdentity))
        assertNull(denied.pending)
        assertEquals(AuditState.DENIED, denied.wifi)
        assertEquals(AuditState.ON, denied.mobile)
        val timedOut = pending.fail()
        assertNull(timedOut.pending)
        assertEquals(AuditState.UNKNOWN, timedOut.wifi)
        assertEquals(AuditState.ON, timedOut.mobile)
    }
}
