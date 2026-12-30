package com.magicpro97.za002launcher.logsync

import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.DiagnosticCapture
import com.magicpro97.za002launcher.domain.logsync.*
import com.magicpro97.za002launcher.domain.update.UpdateCapabilityObservation
import com.magicpro97.za002launcher.domain.update.UpdateSourceCapability
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest

class UpdaterDiagnosticBridgeTest {
    @get:Rule val temp = TemporaryFolder()
    private val at = Instant.parse("2026-12-28T04:00:00Z")
    private val provenance = DiagnosticProvenance(430, "0.2.0", "a".repeat(40))

    @Test fun exactTypedSchemaOnlyNoIdentifiersOrReadiness() {
        for (state in UpdateSourceCapability.entries) {
            val observation = UpdateCapabilityObservation(29, true, false, true, false, state)
            val marker = observation.toDiagnosticMarker()
            assertEquals(observation.marker(), marker.probeText())
            val record = requireNotNull(encodeTrustedDiagnostic(marker, at, provenance))
            assertTrue(isSanitizedDiagnosticRecord(record, requireProvenance = true))
            assertTrue(record.contains("\"sdk\":29"))
            assertTrue(record.contains("\"source\":\"${state.name}\""))
            assertFalse(record.contains("READY"))
            assertNull(sanitizeDiagnosticLine("$at tag=carprobe ${marker.probeText()} uri=content://private"))
            assertFalse(isSanitizedDiagnosticRecord(record.replace("\"sdk\":29", "\"sdk\":0"), true))
        }
    }

    @Test fun onlyPostConsentTypedObservationCanReachJournal() {
        val raw = temp.newFolder("logs")
        val typed = File(raw.parentFile, "diagnostic-sync-records")
        val log = AppLog(raw)
        val observation = UpdateCapabilityObservation(31, true, false, false, true, UpdateSourceCapability.CONTENT_READ_CONFIRMED)
        log.writeDiagnostic(observation.toDiagnosticMarker())
        assertFalse(typed.exists())
        log.setDiagnosticCapture(DiagnosticCapture("b".repeat(32), provenance))
        log.writeProbe("private raw\n" + observation.marker())
        assertFalse(typed.exists())
        log.writeDiagnostic(observation.toDiagnosticMarker())
        val record = typed.listFiles()!!.single().readLines().single()
        assertTrue(isSanitizedDiagnosticRecord(record, requireProvenance = true))
        assertTrue(record.contains("CONTENT_READ_CONFIRMED"))
        assertFalse(record.contains("private"))
    }

    @Test fun postConsentActualBuildMarkerSurvivesFakeExportAndReadbackReceipt() = runTest {
        val raw = temp.newFolder("roundtrip")
        val typed = File(raw.parentFile, "diagnostic-sync-records")
        val log = AppLog(raw)
        val actualBuild = DiagnosticProvenance(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, BuildConfig.SOURCE_REVISION)
        val generation = "c".repeat(32)
        val observation = UpdateCapabilityObservation(29, true, false, true, true, UpdateSourceCapability.CONTENT_READ_CONFIRMED)
        log.writeDiagnostic(observation.toDiagnosticMarker()) // pre-consent cannot backfill
        log.setDiagnosticCapture(DiagnosticCapture(generation, actualBuild))
        log.writeProbe("raw private continuation\n" + observation.marker())
        log.writeDiagnostic(observation.toDiagnosticMarker())
        val file = typed.listFiles()!!.single()
        val segment = LocalLogSegment(LocalLogSegmentId(file.name, generation), file.length(), true)
        val cursor = LogSyncCursor(segment.id)
        val plan = file.inputStream().use { planDiagnosticChunk(segment, cursor, it) }
        val chunk = requireNotNull(plan.chunk)
        assertEquals(1, chunk.records)
        var attempted = false
        var receipt: DiagnosticReceipt? = null
        val outcome = exportDiagnosticChunk(chunk, false, { true }, { attempted = true; true }) { candidate, allowed ->
            assertTrue(attempted && allowed())
            // Fake provider round trip: read back exactly the bytes the production envelope builds.
            val readback = requireNotNull(diagnosticPackageBytes(candidate, actualBuild.versionCode,
                actualBuild.versionName, actualBuild.revision)).copyOf()
            val decoded = readback.toString(Charsets.US_ASCII)
            val lines = decoded.lines()
            assertEquals(3, lines.size)
            assertTrue(lines[0].contains("\"exporterRevision\":\"${actualBuild.revision}\""))
            val observed = lines[1]
            assertTrue(isSanitizedDiagnosticRecord(observed, requireProvenance = true))
            assertTrue(observed.contains("\"producerVersionCode\":${actualBuild.versionCode}"))
            assertTrue(observed.contains("\"producerRevision\":\"${actualBuild.revision}\""))
            assertTrue(observed.contains("\"sdk\":29"))
            assertTrue(observed.contains("\"source\":\"CONTENT_READ_CONFIRMED\""))
            assertFalse(decoded.contains("private"))
            val digest = MessageDigest.getInstance("SHA-256").digest((observed + "\n").toByteArray(Charsets.US_ASCII))
                .joinToString("") { "%02x".format(it) }
            receipt = DiagnosticReceipt(candidate.id, digest)
            receipt
        }
        assertEquals(TransferOutcome.PROVIDER_ACCEPTED, outcome)
        assertEquals(plan.next, acknowledgeDestinationPlan(cursor, plan, receipt, generation, generation))
    }

}
