package com.magicpro97.za002launcher.logsync

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.BuildConfig
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Fake-signals emulator only, app-private temporary files; no provider/vehicle interaction. */
@RunWith(AndroidJUnit4::class)
class DiagnosticDurabilityPlatformTest {
    @Test fun publicDirectorySyncRejectsRegularFileDescriptor() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val directory = java.nio.file.Files.createTempDirectory(cache.toPath(), "diagnostic-sync-test-").toFile()
        try {
            val regular = File(directory, "not-directory").apply { writeText("test only") }
            assertTrue(runCatching { syncDiagnosticDirectory(regular) }.isFailure)
            // Actual platform/filesystem directory fsync is required, not silently bypassed.
            syncDiagnosticDirectory(directory)
            val ledger = DurableDiagnosticState(directory)
            assertTrue(ledger.write("initial".toByteArray()))
            assertTrue(ledger.write("replacement".toByteArray()))
            assertTrue(ledger.read()?.contentEquals("replacement".toByteArray()) == true)
            val pending = File(directory, "diagnostic-sync-v1.json.pending").apply { writeText("interrupted") }
            assertTrue(!ledger.write("never-truncate".toByteArray()))
            assertTrue(pending.readText() == "interrupted")
        } finally {
            directory.deleteRecursively()
        }
    }
}
