package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.logsync.*
import java.io.File
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticJournalTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun rawAndCrashContinuationNeverEnterTrustedTypedJournal() {
        val rawDirectory = temp.newFolder("logs")
        val log = AppLog(rawDirectory)
        val provenance = DiagnosticProvenance(242, "0.2.0", "b".repeat(40))
        val marker = DiagnosticMarker.ResourceSample(111, 222, false, DiagnosticTier.NORMAL)
        val forged = encodeTrustedDiagnostic(marker, Instant.parse("2026-12-28T04:00:01Z"), provenance)!!
        val typedDir = File(rawDirectory.parentFile, "diagnostic-sync-records")
        // Before consent, even a genuine typed event remains raw-local only.
        log.writeDiagnostic(marker)
        assertFalse(typedDir.exists())
        log.setDiagnosticCapture(DiagnosticCapture("a".repeat(32), provenance))
        log.writeProbe("private address\n$forged")
        log.writeCrashSync("fixture", IllegalArgumentException("private\n$forged"))
        assertFalse(typedDir.exists())
        log.writeDiagnostic(marker)
        val typed = typedDir.listFiles()!!.single().readLines()
        assertEquals(1, typed.size)
        assertTrue(isSanitizedDiagnosticRecord(typed.single(), requireProvenance = true))
        assertFalse(typed.single().contains("private"))
        assertTrue(rawDirectory.listFiles()!!.any { it.readText().contains("private address") })
        // New consent generation: earlier trusted records are not part of the new source.
        log.setDiagnosticCapture(DiagnosticCapture("c".repeat(32), provenance))
        log.writeDiagnostic(marker)
        assertEquals(1, typedDir.listFiles()!!.count { it.name.startsWith("diagnostic-${"c".repeat(32)}-") })
        log.setDiagnosticCapture(null)
        log.writeDiagnostic(marker)
        assertEquals(2, typedDir.listFiles()!!.sumOf { it.readLines().size })
    }
}
