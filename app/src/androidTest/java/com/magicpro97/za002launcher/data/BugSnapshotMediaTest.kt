package com.magicpro97.za002launcher.data

import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.MediaFolder
import com.magicpro97.za002launcher.domain.SshDiagnostics
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Reads bundles back exactly as `ls download/bugs` and `cat` over SSH do. */
@RunWith(AndroidJUnit4::class)
class BugSnapshotMediaTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val downloads = MediaFolder(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/za002-launcher")

    private fun ssh(command: String): String {
        val out = ByteArrayOutputStream()
        SshDiagnostics(emptyMap(), mapOf("download" to downloads), { emptyList() }, { error("unused") }) {}
            .execute(command, out)
        return out.toString()
    }

    @Test fun sshReadsBackASnapshotAndOnlyTenRemain() {
        val before = ssh("ls download/bugs").lines().filter { it.isNotEmpty() }.toSet()
        repeat(11) { BugSnapshot().write(context, listOf("gear=R", "run=$it"), "test") }
        val bundles = ssh("ls download/bugs").lines().filter { it.isNotEmpty() }
        assertTrue("nothing readable over SSH", bundles.isNotEmpty())
        assertTrue(bundles.last() !in before)
        assertEquals(10, bundles.size)
        assertEquals("logcat.txt\nmeta.txt\nprobe.txt\nstate.txt\n", ssh("ls download/bugs/${bundles.last()}"))
        assertEquals("gear=R\nrun=10\nreason=test\n", ssh("cat download/bugs/${bundles.last()}/state.txt"))
    }
}
