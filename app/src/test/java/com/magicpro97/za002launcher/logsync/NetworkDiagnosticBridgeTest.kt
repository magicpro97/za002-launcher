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

class NetworkDiagnosticBridgeTest {
    @get:Rule val temp = TemporaryFolder()
    private val provenance = DiagnosticProvenance(401, "0.2.0", "a".repeat(40))
    private val at = Instant.parse("2026-12-28T04:00:00Z")

    @Test fun typedCapabilityPreservesCategoricalRawShapeAndPrivacy() {
        val observation = NetworkCapabilityObservation(WifiAudit(hardware = AuditFlag.DENIED),
            MobileAudit(activeSubscription = AuditFlag.UNKNOWN), AuditState.OFF)
        val marker = observation.toDiagnosticMarker()
        assertEquals(observation.logLine(), marker.probeText())
        val encoded = requireNotNull(encodeTrustedDiagnostic(marker, at, provenance))
        assertTrue(isSanitizedDiagnosticRecord(encoded, requireProvenance = true))
        assertTrue(encoded.contains("\"airplaneCandidate\":false"))
        assertFalse(encoded.contains("subscriptionId"))
    }

    @Test fun allTerminalEnumsMapWithoutRawParsingAndOnlyValidAcceptanceExports() {
        for (id in NetworkControlId.entries) for (outcome in NetworkCommandOutcome.entries) {
            val accepted = outcome == NetworkCommandOutcome.CONFIRMED
            val observation = NetworkCommandDiagnostic(id, outcome, accepted)
            val marker = observation.toDiagnosticMarker()
            assertEquals(observation.logLine(), marker.probeText())
            assertNotNull(encodeTrustedDiagnostic(marker, at, provenance))
        }
        val impossible = NetworkCommandDiagnostic(NetworkControlId.WIFI, NetworkCommandOutcome.CONFIRMED, false)
        assertNull(encodeTrustedDiagnostic(impossible.toDiagnosticMarker(), at, provenance))
    }

    @Test fun onlyActualPostConsentTypedNetworkEventEntersJournal() {
        val raw = temp.newFolder("logs")
        val typed = File(raw.parentFile, "diagnostic-sync-records")
        val log = AppLog(raw)
        val terminal = NetworkCommandDiagnostic(NetworkControlId.MOBILE, NetworkCommandOutcome.CONFIRMED, true)
        log.writeDiagnostic(terminal.toDiagnosticMarker(), terminal.logLine())
        assertFalse(typed.exists())
        log.setDiagnosticCapture(DiagnosticCapture("b".repeat(32), provenance))
        log.writeProbe("private raw\n" + terminal.logLine())
        assertFalse(typed.exists())
        log.writeDiagnostic(terminal.toDiagnosticMarker(), terminal.logLine())
        val record = typed.listFiles()!!.single().readLines().single()
        assertTrue(record.contains("\"outcome\":\"CONFIRMED\""))
        assertTrue(isSanitizedDiagnosticRecord(record, requireProvenance = true))
        assertFalse(record.contains("private"))
        assertTrue(raw.listFiles()!!.any { it.readText().contains(terminal.logLine()) })
    }
}
