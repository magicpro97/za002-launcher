package com.magicpro97.za002launcher.logsync

import org.junit.Assert.*
import kotlinx.coroutines.test.runTest
import com.magicpro97.za002launcher.domain.logsync.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class DurableDiagnosticStateTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun syncAndRenameFailuresDoNotConfirmDurableAttemptOrResumeOldConsent() {
        for (stage in listOf("file", "beforeRename", "rename", "afterRename")) {
            val dir = temp.newFolder()
            val initial = DurableDiagnosticState(dir, syncDirectory = {})
            val original = "ON".toByteArray()
            val guard = "OFF-guard".toByteArray()
            assertTrue(initial.write(original))
            var syncs = 0
            val fault = DurableDiagnosticState(dir,
                syncFile = { if (stage == "file") throw IOException("fault") else it.force(true) },
                replace = { from, to ->
                    if (stage == "rename") throw IOException("fault")
                    Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING)
                },
                syncDirectory = {
                    syncs++
                    if (stage == "beforeRename" && syncs == 1 || stage == "afterRename" && syncs == 2)
                        throw IOException("fault")
                })
            assertFalse(fault.write(guard))
            val restarted = runCatching { initial.read() }.getOrNull()
            assertFalse(restarted?.contentEquals(original) == true)
        }
    }

    @Test fun realDurabilityFailureCannotReachTransferWriter() = runTest {
        val dir = temp.newFolder()
        val target = DurableDiagnosticState(dir, syncFile = { throw IOException("fault") }, syncDirectory = {})
        var writerCalls = 0
        val chunk = DiagnosticChunk("a".repeat(64), "{}", 1, "b".repeat(64))
        val result = exportDiagnosticChunk(chunk, false, { true },
            { target.write("attempted".toByteArray()) },
            { _, _ -> writerCalls++; null })
        assertEquals(TransferOutcome.NOT_ELIGIBLE, result)
        assertEquals(0, writerCalls)
        assertTrue(runCatching { target.read() }.isFailure)
    }

    @Test fun onlyStrictMissingLedgerIsAbsent() {
        val dir = temp.newFolder()
        val initial = DurableDiagnosticState(dir, syncDirectory = {})
        assertNull(initial.read())
        for (blocked in listOf("diagnostic-sync-v1.json", "diagnostic-sync-v1.json.pending")) {
            val unreadable = DurableDiagnosticState(dir, syncDirectory = {}, attributes = { file ->
                if (file.name == blocked) throw java.nio.file.AccessDeniedException("fixture")
                Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS)
            })
            assertTrue(runCatching { unreadable.read() }.isFailure)
        }
        val pending = java.io.File(dir, "diagnostic-sync-v1.json.pending")
        pending.mkdir()
        assertTrue(runCatching { initial.read() }.isFailure)
        assertTrue(pending.delete())
        val state = java.io.File(dir, "diagnostic-sync-v1.json")
        state.mkdir()
        assertTrue(runCatching { initial.read() }.isFailure)
    }

    @Test fun writeDoesNotOverwriteInterruptedOrNonregularPendingOrState() {
        val dir = temp.newFolder()
        val durable = DurableDiagnosticState(dir, syncDirectory = {})
        assertTrue(durable.write("committed".toByteArray()))
        val pending = java.io.File(dir, "diagnostic-sync-v1.json.pending")
        pending.writeText("interrupted recovered bytes")
        assertFalse(durable.write("new".toByteArray()))
        assertEquals("interrupted recovered bytes", pending.readText())
        assertEquals("committed", java.io.File(dir, "diagnostic-sync-v1.json").readText())
        assertTrue(pending.delete())
        assertTrue(pending.mkdir())
        assertFalse(durable.write("new".toByteArray()))
        assertTrue(pending.isDirectory)
        assertTrue(pending.delete())
        val state = java.io.File(dir, "diagnostic-sync-v1.json")
        assertTrue(state.delete())
        assertTrue(state.mkdir())
        assertFalse(durable.write("new".toByteArray()))
        assertTrue(state.isDirectory)
        assertFalse(pending.exists())
    }

    @Test fun writeRefusesDeniedAttributeObservationWithoutCreatingPending() {
        val dir = temp.newFolder()
        for (blocked in listOf("diagnostic-sync-v1.json.pending", "diagnostic-sync-v1.json", dir.name)) {
            val durable = DurableDiagnosticState(dir, syncDirectory = {}, attributes = { file ->
                if (file.name == blocked) throw java.nio.file.AccessDeniedException("fixture")
                Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS)
            })
            assertFalse(durable.write("new".toByteArray()))
            assertFalse(java.io.File(dir, "diagnostic-sync-v1.json.pending").exists())
        }
    }

    @Test fun exclusivePendingCreationRejectsEntryAfterMissingObservation() {
        val dir = temp.newFolder()
        val pending = java.io.File(dir, "diagnostic-sync-v1.json.pending")
        val durable = DurableDiagnosticState(dir, syncDirectory = {}, attributes = { file ->
            if (file == pending) {
                file.writeText("raced")
                throw java.nio.file.NoSuchFileException("fixture")
            }
            Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java,
                java.nio.file.LinkOption.NOFOLLOW_LINKS)
        })
        assertFalse(durable.write("new".toByteArray()))
        assertEquals("raced", pending.readText())
        assertFalse(java.io.File(dir, "diagnostic-sync-v1.json").exists())
    }

    @Test fun symbolicPendingStateAndParentNeverTouchTarget() {
        val dir = temp.newFolder()
        val target = temp.newFile().apply { writeText("unrelated") }
        val pending = java.io.File(dir, "diagnostic-sync-v1.json.pending")
        try {
            Files.createSymbolicLink(pending.toPath(), target.toPath())
        } catch (unavailable: IOException) {
            org.junit.Assume.assumeNoException(unavailable)
        } catch (unavailable: UnsupportedOperationException) {
            org.junit.Assume.assumeNoException(unavailable)
        }
        val durable = DurableDiagnosticState(dir, syncDirectory = {})
        assertFalse(durable.write("new".toByteArray()))
        assertEquals("unrelated", target.readText())
        assertTrue(Files.isSymbolicLink(pending.toPath()))
        Files.delete(pending.toPath())
        val state = java.io.File(dir, "diagnostic-sync-v1.json")
        Files.createSymbolicLink(state.toPath(), target.toPath())
        assertFalse(durable.write("new".toByteArray()))
        assertEquals("unrelated", target.readText())
        assertTrue(Files.isSymbolicLink(state.toPath()))
        Files.delete(state.toPath())
        val linkDir = java.io.File(temp.root, "state-parent-link")
        Files.createSymbolicLink(linkDir.toPath(), dir.toPath())
        assertFalse(DurableDiagnosticState(linkDir, syncDirectory = {}).write("new".toByteArray()))
        assertFalse(state.exists())
        assertTrue(runCatching { DurableDiagnosticState(linkDir, syncDirectory = {}).read() }.isFailure)
        Files.delete(linkDir.toPath())
    }

    @Test fun readbackMustMatchExactBytesAndMissingMarkerMeansNoConsent() {
        val dir = temp.newFolder()
        val state = DurableDiagnosticState(dir, syncDirectory = {})
        assertNull(state.read())
        assertTrue(state.write("attempted".toByteArray()))
        assertArrayEquals("attempted".toByteArray(), state.read())
        val corrupt = DurableDiagnosticState(dir, replace = { from, to ->
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
            to.writeText("corrupt")
        }, syncDirectory = {})
        assertFalse(corrupt.write("new guard".toByteArray()))
    }
}
