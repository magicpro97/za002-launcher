package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.BuildConfig
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BugSnapshotTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = LocalDateTime.of(2026, 12, 22, 1, 2, 3)
    private val state = listOf("gear=P", "ssh=Off")
    private val bugSnapshot = BugSnapshot()

    @Test fun boundedBundleWithTimestampAndTail() {
        val probe = tmp.newFile()
        probe.writeBytes(ByteArray(70000) + "latest".toByteArray())
        val logs = ByteArray(600000) + "last".toByteArray()
        val dir = bugSnapshot.writeBundle(tmp.newFolder(), tmp.newFolder(), state, "ssh", probe, logs, now)
        assertEquals("20261222-010203", dir.name)
        assertEquals(setOf("state.txt", "probe.txt", "logcat.txt", "meta.txt"), dir.list()!!.toSet())
        assertEquals("gear=P\nssh=Off\nreason=ssh\n", dir.resolve("state.txt").readText())
        assertEquals(65536L, dir.resolve("probe.txt").length())
        assertTrue(dir.resolve("probe.txt").readText().endsWith("latest"))
        assertEquals(524288L, dir.resolve("logcat.txt").length())
        assertTrue(dir.resolve("logcat.txt").readText().endsWith("last"))
        assertTrue(dir.resolve("meta.txt").readText().contains("versionCode=${BuildConfig.VERSION_CODE}"))
    }

    @Test fun fallbackAndUnavailableLogs() {
        val privateDir = tmp.newFolder()
        val dir = bugSnapshot.writeBundle(tmp.newFile(), privateDir, state, "activity_center", null, null, now)
        assertEquals(privateDir, dir.parentFile)
        assertEquals("logcat unavailable\n", dir.resolve("logcat.txt").readText())
        assertTrue(dir.resolve("probe.txt").isFile)
    }

    @Test fun sameSecondAndPruneByModificationTime() {
        val root = tmp.newFolder()
        val fallback = tmp.newFolder()
        val other = root.resolve("other").apply { mkdir() }
        fun save() = bugSnapshot.writeBundle(root, fallback, state, "ssh", null, null, now)
        val bundles = List(10) { save() }
        assertEquals(10, bundles.distinct().size)
        assertTrue(bundles[4].setLastModified(1000000L))
        assertTrue(save().isDirectory)
        assertFalse(bundles[4].exists())
        assertTrue(other.exists())
        assertEquals(10, root.listFiles()!!.count { it != other })
    }
}
