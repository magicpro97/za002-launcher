package com.magicpro97.za002launcher.domain.logsync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LogSyncAdmissionTest {
    private val ready = LogSyncEligibility(true, true, true, true, true, true, true, true)

    @Test fun anyDeniedOrUnknownPrerequisitePreventsActualWriterCall() = runTest {
        val cases = listOf(ready.copy(optedIn = false), ready.copy(realFreshPark = false),
            ready.copy(stableNormalResources = false), ready.copy(validatedUnmetered = false),
            ready.copy(diskAvailable = false), ready.copy(currentOwnedGrant = false),
            ready.copy(sameDestinationGeneration = false), ready.copy(essentialWorkClear = false))
        var writer = 0
        val chunk = DiagnosticChunk("a".repeat(64), "{}", 1, "b".repeat(64))
        for (notReady in cases) assertEquals(TransferOutcome.NOT_ELIGIBLE,
            exportDiagnosticChunk(chunk, false, { notReady.permitted }, { true }, { _, _ -> writer++; null }))
        assertEquals(0, writer)
    }

    @Test fun grantCannotBorrowAndOffReleasesOnlyOwnedModes() {
        assertTrue(canAcquireDiagnosticGrant(0, 3, true))
        assertFalse(canAcquireDiagnosticGrant(1, 3, true))
        assertFalse(canAcquireDiagnosticGrant(3, 3, true))
        assertFalse(canAcquireDiagnosticGrant(0, 1, true))
        assertFalse(canAcquireDiagnosticGrant(0, 3, false))
        assertEquals(0, diagnosticModesToRelease(3, 0))
        assertEquals(1, diagnosticModesToRelease(3, 1))
        assertEquals(2, diagnosticModesToRelease(2, 3))
        assertEquals(3, diagnosticModesToRelease(3, 3))
    }

    @Test fun doubleOffFailureCannotRestoreAutomaticWriterAfterProcessDeath() = runTest {
        // Fake durable store + OS grant: interactive settings first save the guard.
        var durableEnabled = true
        var durableGuard = false
        var osGrant = true
        fun enterSettings(): Boolean { durableGuard = true; return true }
        fun saveOff(): Boolean = false.also { if (it) durableEnabled = false }
        fun revokeGrant(): Boolean = false.also { if (it) osGrant = false }
        assertTrue(enterSettings())
        assertFalse(saveOff())
        assertFalse(revokeGrant())
        val restart = restoreDiagnosticSession(persistedEnabled = durableEnabled, persistedPaused = false,
            knownOwnedGrant = osGrant, ambiguousAttempt = false, mutationGuard = durableGuard)
        assertFalse(restart.autoStart)
        assertTrue(restart.paused)
        assertTrue(restart.canExplicitlyResume)
        var writes = 0
        val chunk = DiagnosticChunk("a".repeat(64), "{}", 1, "b".repeat(64))
        assertEquals(TransferOutcome.NOT_ELIGIBLE, exportDiagnosticChunk(chunk, false,
            { restart.autoStart }, { true }, { _, _ -> writes++; null }))
        assertEquals(0, writes)
        assertFalse(restoreDiagnosticSession(false, false, true, false, false).canExplicitlyResume)
        // Ordinary process restart without an unfinished settings mutation can auto-start.
        assertTrue(restoreDiagnosticSession(true, false, true, false, false).autoStart)
    }

    @Test fun resumeIsOnlyForInterruptedConsentWithVerifiedPreviousOwnedGrant() {
        assertTrue(restoreDiagnosticSession(true, true, true, false, true).canExplicitlyResume)
        assertFalse(restoreDiagnosticSession(true, true, true, true, false).canExplicitlyResume)
        assertFalse(restoreDiagnosticSession(true, true, false, false, true).canExplicitlyResume)
        assertFalse(restoreDiagnosticSession(false, true, true, false, true).canExplicitlyResume)
        assertFalse(restoreDiagnosticSession(true, false, true, false, false).canExplicitlyResume)
    }

    @Test fun onlyDurablyAdmittedMatchingBatchConsumesPacing() {
        assertNull(admittedDiagnosticBatchNextAt(1000, null, true)) // lease contention, no admission
        assertNull(admittedDiagnosticBatchNextAt(1000, 999, true)) // stale durable attempt
        assertNull(admittedDiagnosticBatchNextAt(1000, 1000, false)) // changed generation
        assertEquals(901000L, admittedDiagnosticBatchNextAt(1000, 1000, true))
    }

    @Test fun intervalSurvivesRestartAndFailsClosedAfterMonotonicClockReset() {
        assertEquals(1000L, nextDiagnosticBatchAt(1000, null))
        assertEquals(901000L, nextDiagnosticBatchAt(2000, 1000))
        assertEquals(900500L, nextDiagnosticBatchAt(500, 1000))
    }
}
