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
                syncFile = { if (stage == "file") throw IOException("fault") else it.sync() },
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
