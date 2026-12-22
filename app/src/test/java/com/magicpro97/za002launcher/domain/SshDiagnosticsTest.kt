package com.magicpro97.za002launcher.domain

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SshDiagnosticsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun approvedKeyAndState() {
        assertEquals("SHA256:jmO9lf6FD45hSeHDvI6wdS/wYUFvg8uXa9L2reDnHX4", sshFingerprint(HERMES))
        assertTrue(runCatching { sshFingerprint("ssh-ed25519 AAAA") }.isFailure)
        assertFalse(sshEnabled(true, null))
        assertFalse(sshEnabled(true, "unknown"))
        assertFalse(sshEnabled(false, HERMES))
        assertTrue(sshEnabled(true, HERMES))
    }

    @Test fun onlyVirtualRootsAndExplicitCapture() {
        val logs = tmp.newFolder("logs")
        logs.resolve("test").writeText("hello")
        tmp.newFile("secret")
        var count = 0
        val state = listOf("versionCode=195", "gear=unavailable", "ssh=On")
        val diag = SshDiagnostics(mapOf("logs" to logs), { state }, {
            assertEquals(state, it)
            logs
        }) { count++ }
        fun run(cmd: String) = ByteArrayOutputStream().also { diag.execute(cmd, it) }.toString()
        assertEquals("test\n", run("ls logs"))
        assertEquals("versionCode=195\ngear=unavailable\nssh=On\n", run("state"))
        assertEquals("${logs.absolutePath}\n", run("snapshot"))
        assertTrue(runCatching { run("snapshot now") }.isFailure)
        assertTrue(runCatching { run("state; id") }.isFailure)
        assertEquals("hello", run("cat logs/test"))
        assertEquals("hello\n", run("tail logs/test"))
        for (cmd in listOf("cat logs/../secret", "ls /", "id", "ls logs; screenshot", "screenshot now")) {
            assertTrue(cmd, runCatching { run(cmd) }.isFailure)
        }
        assertEquals("screenshot requested\n", run("screenshot"))
        assertEquals(1, count)
    }

    @Test fun snapshotReadsFreshStateAfterStateCommand() {
        var gear = "P"
        val file = tmp.newFile("snapshot")
        val diag = SshDiagnostics(emptyMap(), { listOf("gear=$gear") }, {
            file.apply { writeText(it.single()) }
        }) { fail("unexpected screenshot") }
        val out = ByteArrayOutputStream()
        diag.execute("state", out)
        gear = "R"
        diag.execute("snapshot", out)
        assertEquals("gear=P\n${file.absolutePath}\n", out.toString())
        assertEquals("gear=R", file.readText())
    }
}
