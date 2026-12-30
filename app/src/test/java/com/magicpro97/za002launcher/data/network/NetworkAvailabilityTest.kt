package com.magicpro97.za002launcher.data.network

import org.junit.Assert.*
import org.junit.Test

class NetworkAvailabilityTest {
    @Test fun reasonsDistinguishExistingRolePermissionAndUnknown() {
        val wifi = WifiAudit(hardware=AuditFlag.YES, readPermission=AuditFlag.YES,
            changePermission=AuditFlag.YES, systemApp=AuditFlag.NO, ownerRole=AuditFlag.NO,
            restrictionClear=AuditFlag.YES, state=AuditState.ON)
        assertEquals(AvailabilityReason.ACCESS, wifi.availabilityReason())
        assertEquals(AvailabilityReason.HARDWARE, wifi.copy(hardware=AuditFlag.NO).availabilityReason())
        assertEquals(AvailabilityReason.STATE, wifi.copy(systemApp=AuditFlag.YES, state=AuditState.UNKNOWN).availabilityReason())
        assertEquals(AvailabilityReason.PERMISSION, wifi.copy(readPermission=AuditFlag.DENIED).availabilityReason())
        assertEquals(AvailabilityReason.CANDIDATE, wifi.copy(systemApp=AuditFlag.YES).availabilityReason())
        assertEquals(AvailabilityReason.SUBSCRIPTION, MobileAudit(hardware=AuditFlag.YES,
            activeSubscription=AuditFlag.UNKNOWN, modifyPermission=AuditFlag.YES).availabilityReason())
    }
    @Test fun actualLayoutReasonsDistinguishParkAndGeometry() {
        assertEquals(HeaderAvailability.NO_CAPABILITY, headerAvailability(false,false,false,false))
        assertEquals(HeaderAvailability.NO_CAPABILITY, headerAvailability(false,true,true,false))
        assertEquals(HeaderAvailability.PARK_REQUIRED, headerAvailability(true,false,false,false))
        assertEquals(HeaderAvailability.GEOMETRY, headerAvailability(true,true,false,false))
        assertEquals(HeaderAvailability.RESERVED_LOCKED, headerAvailability(true,false,true,true))
        assertEquals(HeaderAvailability.VISIBLE, headerAvailability(true,true,false,true))
    }

    @Test fun staleMobileObservationCannotOverwriteNewGeneration() {
        val owner = Any()
        val lane = ObserverSnapshotLane(owner)
        val a = Any()
        val b = Any()
        val candidate = RadioEvidence(AvailabilityReason.CANDIDATE, AuditFlag.YES, ObserverEvidence.REGISTERED)
        lane.replaceMobile(a, candidate)
        val observedA = lane.current
        lane.replaceMobile(b, RadioEvidence(AvailabilityReason.SUBSCRIPTION, AuditFlag.UNKNOWN, ObserverEvidence.STALE_BINDING))
        assertNull(lane.observeMobile(observedA, a, candidate))
        assertSame(b, lane.current.mobileGeneration)
        assertEquals(AvailabilityReason.SUBSCRIPTION, lane.current.mobile.reason)
        assertFalse(lane.isCurrent(observedA))
        assertTrue(lane.belongsTo(owner))
        assertFalse(lane.belongsTo(Any()))
    }
}
