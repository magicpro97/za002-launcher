package com.magicpro97.za002launcher.logsync

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.DiagnosticCapture
import com.magicpro97.za002launcher.data.network.*
import com.magicpro97.za002launcher.domain.logsync.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class NetworkAvailabilityBridgeTest {
    @get:Rule val temp = TemporaryFolder()
    private val provenance = DiagnosticProvenance(430, "0.2.0", "a".repeat(40))
    private val marker = NetworkObserverEvidence(AvailabilityReason.ACCESS, AuditFlag.NO, ObserverEvidence.NOT_ATTEMPTED,
        AvailabilityReason.SUBSCRIPTION, AuditFlag.UNKNOWN, ObserverEvidence.UNAVAILABLE).toDiagnosticMarker()

    @Test fun exactSchemasRejectPrivateFieldsAndPreserveUnknown() {
        val at = Instant.parse("2026-12-28T04:00:00Z")
        for (m in listOf(marker, HeaderAvailability.PARK_REQUIRED.toDiagnosticMarker(NetworkCommandState(wifi=AuditState.ON), false))) {
            val record = requireNotNull(encodeTrustedDiagnostic(m, at, provenance))
            assertTrue(isSanitizedDiagnosticRecord(record, requireProvenance = true))
            assertNull(sanitizeDiagnosticLine("$at tag=carprobe ${m.probeText()} uri=content://private"))
            assertFalse(isSanitizedDiagnosticRecord(record.dropLast(1) + ",\"id\":\"private\"}", true))
        }
    }

    @Test fun captureBoundaryAndBudgetAreFailClosed() {
        val raw = temp.newFolder("logs")
        val typed = File(raw.parentFile, "diagnostic-sync-records")
        val log = AppLog(raw)
        val reporter = NetworkAvailabilityReporter(log)
        val owner = Any()
        reporter.newForeground(owner)
        reporter.report(owner, marker)
        assertFalse(typed.exists())
        val capture = DiagnosticCapture("b".repeat(32), provenance)
        log.setDiagnosticCapture(capture)
        assertFalse(log.tryWriteOptionalDiagnostic(marker, null))
        reporter.newForeground(owner)
        reporter.report(owner, marker)
        repeat(20) { reporter.report(owner, marker) }
        assertEquals(1, typed.listFiles()!!.single().readLines().size)
        for (i in 0..20) {
            val layout = if (i % 2 == 0) HeaderAvailability.GEOMETRY else HeaderAvailability.PARK_REQUIRED
            reporter.report(owner, layout.toDiagnosticMarker(NetworkCommandState(wifi=AuditState.ON), i % 2 == 0))
        }
        assertEquals(8, typed.listFiles()!!.single().readLines().size)
        log.setDiagnosticCapture(null)
        assertFalse(log.tryWriteOptionalDiagnostic(marker, capture))
        assertEquals(8, typed.listFiles()!!.single().readLines().size)
    }

    @Test fun lateOldForegroundCannotConsumeNewBudget() {
        val raw = temp.newFolder("foreground")
        val typed = File(raw.parentFile, "diagnostic-sync-records")
        val log = AppLog(raw)
        log.setDiagnosticCapture(DiagnosticCapture("c".repeat(32), provenance))
        val reporter = NetworkAvailabilityReporter(log)
        val old = Any()
        val current = Any()
        reporter.newForeground(old)
        reporter.newForeground(current)
        repeat(20) { reporter.report(old, marker) { true } }
        reporter.report(current, marker) { false }
        assertFalse(typed.exists())
        reporter.report(current, marker) { true }
        assertEquals(1, typed.listFiles()!!.single().readLines().size)
        reporter.stopForeground(current)
        reporter.report(current, marker) { true }
        assertEquals(1, typed.listFiles()!!.single().readLines().size)
    }
}
