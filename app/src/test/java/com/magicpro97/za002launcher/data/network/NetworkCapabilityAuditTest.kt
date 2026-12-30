package com.magicpro97.za002launcher.data.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class NetworkCapabilityAuditTest {
    private val wifi = WifiAudit(
        hardware = AuditFlag.YES, readPermission = AuditFlag.YES, changePermission = AuditFlag.YES,
        systemApp = AuditFlag.NO, ownerRole = AuditFlag.YES, restrictionClear = AuditFlag.YES,
        state = AuditState.OFF,
    )
    private val mobile = MobileAudit(
        hardware = AuditFlag.YES, activeSubscription = AuditFlag.YES, defaultSubscriptionStable = AuditFlag.YES,
        modifyPermission = AuditFlag.NO, carrierPrivilege = AuditFlag.YES, state = AuditState.ON,
    )

    @Test fun candidateRequiresEveryWifiPrerequisiteAndAQualifyingExistingRole() {
        assertTrue(wifi.candidate)
        assertTrue(wifi.copy(systemApp = AuditFlag.YES, ownerRole = AuditFlag.NO).candidate)
        assertFalse(wifi.copy(systemApp = AuditFlag.NO, ownerRole = AuditFlag.NO).candidate)
        assertFalse(wifi.copy(systemApp = AuditFlag.NO, ownerRole = AuditFlag.UNKNOWN).candidate)
        assertFalse(wifi.copy(hardware = AuditFlag.NO).candidate)
        assertFalse(wifi.copy(readPermission = AuditFlag.NO).candidate)
        assertFalse(wifi.copy(changePermission = AuditFlag.NO).candidate)
        assertFalse(wifi.copy(restrictionClear = AuditFlag.UNKNOWN).candidate)
        assertFalse(wifi.copy(restrictionClear = AuditFlag.NO).candidate)
        assertFalse(wifi.copy(state = AuditState.UNKNOWN).candidate)
        assertFalse(wifi.copy(state = AuditState.DENIED).candidate)
    }

    @Test fun mobileNeedsActiveDataSubscriptionAndExistingWriteAuthorization() {
        assertTrue(mobile.candidate)
        assertTrue(mobile.copy(modifyPermission = AuditFlag.YES, carrierPrivilege = AuditFlag.NO).candidate)
        assertFalse(mobile.copy(modifyPermission = AuditFlag.NO, carrierPrivilege = AuditFlag.NO).candidate)
        assertFalse(mobile.copy(modifyPermission = AuditFlag.NO, carrierPrivilege = AuditFlag.DENIED).candidate)
        assertFalse(mobile.copy(hardware = AuditFlag.NO).candidate)
        assertFalse(mobile.copy(activeSubscription = AuditFlag.UNKNOWN).candidate)
        assertFalse(mobile.copy(activeSubscription = AuditFlag.NO).candidate)
        assertFalse(mobile.copy(state = AuditState.UNKNOWN).candidate)
        assertFalse(mobile.copy(defaultSubscriptionStable = AuditFlag.NO).candidate)
        assertFalse(mobile.copy(defaultSubscriptionStable = AuditFlag.UNKNOWN).candidate)
    }

    @Test fun documentedAlternativeWriteAuthorityCannotReplaceActiveSubscriptionProof() {
        for (authorization in listOf(
            mobile.copy(modifyPermission = AuditFlag.YES, carrierPrivilege = AuditFlag.NO),
            mobile.copy(modifyPermission = AuditFlag.NO, carrierPrivilege = AuditFlag.YES),
        )) {
            assertTrue(authorization.candidate)
            assertFalse(authorization.copy(activeSubscription = AuditFlag.UNKNOWN).candidate)
            assertFalse(authorization.copy(activeSubscription = AuditFlag.DENIED).candidate)
            assertFalse(authorization.copy(defaultSubscriptionStable = AuditFlag.NO).candidate)
        }
    }

    @Test fun auditDistinguishesPossiblePlatformPathFromUnavailableAuthorizationAndUnknown() {
        assertEquals(AuditEligibility.CANDIDATE, wifi.eligibility)
        val readOnly = wifi.copy(changePermission = AuditFlag.NO)
        assertEquals(AuditFlag.YES, readOnly.existingRole)
        assertEquals(AuditEligibility.UNAVAILABLE, readOnly.eligibility)
        assertEquals(AuditEligibility.UNKNOWN, wifi.copy(state = AuditState.UNKNOWN).eligibility)
        assertEquals(AuditEligibility.UNAVAILABLE, wifi.copy(state = AuditState.DENIED).eligibility)
        assertEquals(AuditEligibility.CANDIDATE, mobile.eligibility)
        assertEquals(AuditEligibility.UNKNOWN, mobile.copy(defaultSubscriptionStable = AuditFlag.UNKNOWN).eligibility)
        assertEquals(AuditEligibility.UNAVAILABLE, mobile.copy(defaultSubscriptionStable = AuditFlag.NO).eligibility)
        assertEquals(AuditEligibility.UNAVAILABLE, mobile.copy(activeSubscription = AuditFlag.DENIED).eligibility)
        assertEquals(AuditFlag.UNKNOWN, mobile.copy(modifyPermission = AuditFlag.NO, carrierPrivilege = AuditFlag.UNKNOWN).existingAuthorization)
    }

    @Test fun platformDenialAndFailureAreNotInventedOnOffValues() {
        assertEquals(AuditFlag.DENIED, readFlag { throw SecurityException("sensitive id") })
        assertEquals(AuditFlag.UNKNOWN, readFlag { throw IllegalStateException("sensitive id") })
        assertEquals(AuditState.DENIED, readState { throw SecurityException("sensitive id") })
        assertEquals(AuditState.UNKNOWN, readState { throw UnsupportedOperationException() })
        assertEquals(AuditState.OFF, readState { false })
        assertEquals(AuditState.ON, readState { true })
        assertEquals(AuditState.UNKNOWN, readState { null })
    }

    @Test fun cancelledDuringReadStopsSubsequentReadsAndLogging() = runTest {
        // Separate job: cancelling the runner must not cancel the enclosing test.
        for (cancelAt in 0..2) {
            val runnerScope = CoroutineScope(coroutineContext + Job())
            val reads = mutableListOf<Int>()
            val messages = mutableListOf<String>()
            fun record(index: Int) {
                reads += index
                if (index == cancelAt) runnerScope.cancel()
            }
            val runner = NetworkCapabilityAuditRunner(
                scope = runnerScope,
                wifi = { record(0); wifi },
                mobile = { record(1); mobile },
                airplane = { record(2); AuditState.ON },
                log = { messages += it.logLine() },
            )
            runner.start()
            runCurrent()
            runner.start()
            runCurrent()
            assertEquals((0..cancelAt).toList(), reads)
            assertTrue(messages.isEmpty())
        }
    }

    @Test fun auditIsOneShotIndependentAndOnlyLogsFixedValues() = runTest {
        var wifiReads = 0
        var mobileReads = 0
        var airplaneReads = 0
        val messages = mutableListOf<String>()
        val runner = NetworkCapabilityAuditRunner(
            scope = this,
            wifi = { wifiReads++; throw SecurityException("private identifier") },
            mobile = { mobileReads++; mobile },
            airplane = { airplaneReads++; AuditState.ON },
            log = { messages += it.logLine() },
        )
        repeat(5) { runner.start() }
        runCurrent()
        runner.start()
        runCurrent()
        assertEquals(1, wifiReads)
        assertEquals(1, mobileReads)
        assertEquals(1, airplaneReads)
        assertEquals(1, messages.size)
        val line = messages.single()
        assertTrue(line.contains("wifiCandidate=false"))
        assertTrue(line.contains("mobileCandidate=true"))
        assertTrue(line.contains("mobileEligibility=CANDIDATE"))
        assertTrue(line.contains("airplaneEligibility=UNAVAILABLE"))
        assertTrue(line.contains("airplaneCandidate=false"))
        assertTrue(line.contains("airplaneState=ON"))
        assertFalse(line.contains("private identifier"))
    }
}
