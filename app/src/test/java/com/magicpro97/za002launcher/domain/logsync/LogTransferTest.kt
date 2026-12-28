package com.magicpro97.za002launcher.domain.logsync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LogTransferTest {
    private val chunk = DiagnosticChunk("a".repeat(64), "{}", 1, "b".repeat(64))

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
