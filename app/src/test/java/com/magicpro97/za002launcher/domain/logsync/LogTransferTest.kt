package com.magicpro97.za002launcher.domain.logsync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LogTransferTest {
    private val chunk = DiagnosticChunk("a".repeat(64), "{}", 1, "b".repeat(64))

    @Test fun onlyValidatedUnmeteredUnambiguousWifiQualifies() {
        val wifi = DiagnosticWifiEvidence(true, true, true, true, true, false)
        assertTrue(wifi.permitted)
        for (denied in listOf(
            wifi.copy(internet = false), wifi.copy(validated = false), wifi.copy(unmetered = false),
            wifi.copy(wifi = false, competingTransport = true), // unmetered cellular
            wifi.copy(competingTransport = true), // Wi-Fi mixed with cellular/VPN/other
            wifi.copy(notVpn = false), // VPN or ambiguous virtual default
            wifi.copy(wifi = false), // no known Wi-Fi transport
        )) assertFalse(denied.permitted)
    }

    @Test fun satelliteExtensionSupportIsNotTheSameAsPlatformApi35() {
        val wifi = DiagnosticWifiEvidence(true, true, true, true, true, false)
        // API34 U extension 12 exposes satellite: Wi-Fi plus satellite is competing.
        assertFalse(wifi.copy(competingTransport = satelliteBlocksDiagnosticWifi(true, true)).permitted)
        assertTrue(wifi.copy(competingTransport = satelliteBlocksDiagnosticWifi(true, false)).permitted)
        // API34 U extension below 12 / older platform: no supported satellite query.
        assertTrue(wifi.copy(competingTransport = satelliteBlocksDiagnosticWifi(false, null)).permitted)
        // Failure to establish extension support, or failure reading a supported flag, vetoes.
        assertFalse(wifi.copy(competingTransport = satelliteBlocksDiagnosticWifi(null, null)).permitted)
        assertFalse(wifi.copy(competingTransport = satelliteBlocksDiagnosticWifi(true, null)).permitted)
    }

    @Test fun wifiToCellularDuringAttemptCannotConfirmOrReplay() = runTest {
        val wifi = DiagnosticWifiEvidence(true, true, true, true, true, false)
        var evidence = wifi
        var attempted = false
        var writers = 0
        val receipt = DiagnosticReceipt(chunk.id, chunk.payloadSha256)
        val result = exportDiagnosticChunk(chunk, attempted, { evidence.permitted },
            { attempted = true; true }, { _, guard ->
                writers++
                assertTrue(guard())
                evidence = wifi.copy(wifi = false, competingTransport = true)
                assertFalse(guard())
                receipt // even a late matching provider response is not confirmation
            })
        assertEquals(TransferOutcome.UNCONFIRMED, result)
        assertTrue(attempted)
        evidence = wifi
        assertEquals(TransferOutcome.UNCONFIRMED, exportDiagnosticChunk(chunk, attempted,
            { evidence.permitted }, { true }, { _, _ -> writers++; receipt }))
        assertEquals(1, writers)
    }

    @Test fun deniedOrUnavailableNeverCreatesProviderDocument() = runTest {
        var calls = 0
        var attempts = 0
        val result = exportDiagnosticChunk(chunk, false, { false }, { attempts++; true },
            { _, _ -> calls++; DiagnosticReceipt(chunk.id, chunk.payloadSha256) })
        assertEquals(TransferOutcome.NOT_ELIGIBLE, result)
        assertEquals(0, calls)
        assertEquals(0, attempts)
    }

    @Test fun unsafeAfterPersistedAttemptStillNeverWrites() = runTest {
        var allowed = true
        var calls = 0
        val result = exportDiagnosticChunk(chunk, false, { allowed }, { allowed = false; true },
            { _, _ -> calls++; DiagnosticReceipt(chunk.id, chunk.payloadSha256) })
        assertEquals(TransferOutcome.UNCONFIRMED, result)
        assertEquals(0, calls)
    }

    @Test fun ambiguousPreviouslyAttemptedPackageCannotBeAutomaticallyResent() = runTest {
        var calls = 0
        val result = exportDiagnosticChunk(chunk, true, { true }, { true },
            { _, _ -> calls++; DiagnosticReceipt(chunk.id, chunk.payloadSha256) })
        assertEquals(TransferOutcome.UNCONFIRMED, result)
        assertEquals(0, calls)
    }

    @Test fun providerReceiptMustMatchExactContentAndCurrentEligibility() = runTest {
        assertEquals(TransferOutcome.PROVIDER_ACCEPTED,
            exportDiagnosticChunk(chunk, false, { true }, { true },
                { candidate, guard -> assertTrue(guard()); DiagnosticReceipt(candidate.id, candidate.payloadSha256) }))
        assertEquals(TransferOutcome.UNCONFIRMED,
            exportDiagnosticChunk(chunk, false, { true }, { true },
                { candidate, _ -> DiagnosticReceipt(candidate.id, "wrong") }))
        var allowed = true
        assertEquals(TransferOutcome.UNCONFIRMED,
            exportDiagnosticChunk(chunk, false, { allowed }, { true },
                { candidate, _ -> allowed = false; DiagnosticReceipt(candidate.id, candidate.payloadSha256) }))
    }
}
