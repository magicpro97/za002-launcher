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
        val diag = SshDiagnostics(mapOf("logs" to logs), emptyMap(), { state }, {
            assertEquals(state, it)
            "download/bugs/20261225-010203"
        }) { count++ }
        fun run(cmd: String) = ByteArrayOutputStream().also { diag.execute(cmd, it) }.toString()
        assertEquals("test\n", run("ls logs"))
        assertEquals("versionCode=195\ngear=unavailable\nssh=On\n", run("state"))
        assertEquals("download/bugs/20261225-010203\n", run("snapshot"))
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

    @Test fun sharedFoldersListAndReadOnlyWhatTheAppPublished() {
        val dir = tmp.newFolder("shared")
        dir.resolve("a.png").writeBytes(byteArrayOf(-119, 80, 78, 71))
        dir.resolve("logs").mkdir()
        dir.resolve("logs/app.log").writeText((1..12).joinToString("\n", postfix = "\n"))
        dir.resolve("foreign.png").writeText("not ours")
        fun folder(vararg names: String) = object : SshShared {
            override fun files() = names.toList()
            override fun open(path: String) = dir.resolve(path).inputStream()
        }
        val diag = SshDiagnostics(
            mapOf("logs" to tmp.root.resolve("missing")),
            mapOf("pictures" to folder("a.png", "logs/app.log"), "download" to folder()),
            { emptyList() }, { "" },
        ) {}
        fun run(cmd: String) = ByteArrayOutputStream().also { diag.execute(cmd, it) }
        assertEquals("logs\npictures\ndownload\n", run("ls").toString())
        assertEquals("a.png\nlogs\n", run("ls pictures").toString())
        assertEquals("app.log\n", run("ls pictures/logs/").toString())
        assertEquals("a folder that does not exist yet is empty", "", run("ls download").toString())
        assertEquals("", run("ls logs").toString())
        assertArrayEquals(dir.resolve("a.png").readBytes(), run("cat pictures/a.png").toByteArray())
        assertEquals((3..12).joinToString("\n", postfix = "\n"), run("tail pictures/logs/app.log").toString())
        for (cmd in listOf("cat pictures/foreign.png", "cat pictures/../shared/a.png", "cat pictures", "ls pictures/a.png", "ls other")) {
            assertTrue(cmd, runCatching { run(cmd) }.isFailure)
        }
    }

    @Test fun snapshotReadsFreshStateAfterStateCommand() {
        var gear = "P"
        val file = tmp.newFile("snapshot")
        val diag = SshDiagnostics(emptyMap(), emptyMap(), { listOf("gear=$gear") }, {
            file.apply { writeText(it.single()) }.absolutePath
        }) { fail("unexpected screenshot") }
        val out = ByteArrayOutputStream()
        diag.execute("state", out)
        gear = "R"
        diag.execute("snapshot", out)
        assertEquals("gear=P\n${file.absolutePath}\n", out.toString())
        assertEquals("gear=R", file.readText())
    }
}
