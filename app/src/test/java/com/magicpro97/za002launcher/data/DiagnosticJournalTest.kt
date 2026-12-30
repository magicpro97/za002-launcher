package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.logsync.*
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

    @Test(timeout = 10_000)
    fun queueRejectionReleasesTypedSlotAndRecoveryKeepsCaptureBoundary() {
        val rawDirectory = temp.newFolder("async-logs")
        val executor = BoundedLogExecutor(capacity = 2, urgentReserve = 1)
        val log = AppLog(rawDirectory, executor, null)
        val marker = DiagnosticMarker.ResourceSample(111, 222, false, DiagnosticTier.NORMAL)
        val provenance = DiagnosticProvenance(242, "0.2.0", "b".repeat(40))
        val capture = DiagnosticCapture("a".repeat(32), provenance)
        val next = DiagnosticCapture("c".repeat(32), provenance)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val drained = CountDownLatch(1)
        val typedDir = File(rawDirectory.parentFile, "diagnostic-sync-records")
        try {
            log.setDiagnosticCapture(capture)
            assertTrue(executor.submit(Instant.EPOCH, "block", false, { _, _, _ ->
                started.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
            }))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(executor.submit(Instant.EPOCH, "queued", false, { _, _, _ -> drained.countDown() }))
            assertFalse(log.tryWriteOptionalDiagnostic(marker, capture))
            log.writeDiagnostic(marker) // rejected; must not strand the typed slot
            assertFalse(typedDir.exists())
            resume.countDown()
            assertTrue(drained.await(5, TimeUnit.SECONDS))
            log.setDiagnosticCapture(next)
            assertTrue(log.tryWriteOptionalDiagnostic(marker, next))
        } finally {
            resume.countDown()
            executor.close()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
        val file = typedDir.listFiles()!!.single()
        assertTrue(file.name.startsWith("diagnostic-${"c".repeat(32)}-"))
        assertTrue(isSanitizedDiagnosticRecord(file.readLines().single(), requireProvenance = true))
    }

    @Test(timeout = 10_000)
    fun queuedTypedEventIsNotExportedAfterCaptureChanges() {
        val rawDirectory = temp.newFolder("async-capture-boundary")
        val executor = BoundedLogExecutor(capacity = 4, urgentReserve = 1)
        val log = AppLog(rawDirectory, executor, null)
        val marker = DiagnosticMarker.ResourceSample(111, 222, false, DiagnosticTier.NORMAL)
        val provenance = DiagnosticProvenance(242, "0.2.0", "b".repeat(40))
        val capture = DiagnosticCapture("a".repeat(32), provenance)
        val next = DiagnosticCapture("c".repeat(32), provenance)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val drained = CountDownLatch(1)
        val typedDir = File(rawDirectory.parentFile, "diagnostic-sync-records")
        try {
            log.setDiagnosticCapture(capture)
            assertTrue(executor.submit(Instant.EPOCH, "block", false, { _, _, _ ->
                started.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
            }))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(log.tryWriteOptionalDiagnostic(marker, capture))
            assertFalse(log.tryWriteOptionalDiagnostic(marker, capture)) // one slot
            log.setDiagnosticCapture(next)
            assertTrue(executor.submit(Instant.EPOCH, "drain", false, { _, _, _ -> drained.countDown() }))
            resume.countDown()
            assertTrue(drained.await(5, TimeUnit.SECONDS))
            assertFalse(typedDir.exists()) // old generation never entered the journal
            assertTrue(log.tryWriteOptionalDiagnostic(marker, next))
        } finally {
            resume.countDown()
            executor.close()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
        val file = typedDir.listFiles()!!.single()
        assertTrue(file.name.startsWith("diagnostic-${"c".repeat(32)}-"))
        assertEquals(1, file.readLines().size)
    }
}
