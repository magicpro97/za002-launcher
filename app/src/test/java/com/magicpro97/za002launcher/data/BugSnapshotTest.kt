package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.work.MIB
import java.io.File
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

    private fun store(root: File, label: String = "download/bugs") = FileBundles(root, label)
    private fun save(shared: File, private: File = tmp.newFolder(), probe: File? = null, logs: ByteArray? = null) =
        bugSnapshot.writeBundle(store(shared), store(private, "bugs"), state, "ssh", probe, logs, now)

    @Test fun boundedBundleWithTimestampAndTail() {
        val probe = tmp.newFile()
        probe.writeBytes(ByteArray(70000) + "latest".toByteArray())
        val root = tmp.newFolder()
        assertEquals("download/bugs/20261222-010203", save(root, probe = probe, logs = ByteArray(600000) + "last".toByteArray()))
        val dir = root.resolve("20261222-010203")
        assertEquals(setOf("state.txt", "probe.txt", "logcat.txt", "meta.txt"), dir.list()!!.toSet())
        assertEquals("gear=P\nssh=Off\nreason=ssh\n", dir.resolve("state.txt").readText())
        assertEquals(65536L, dir.resolve("probe.txt").length())
        assertTrue(dir.resolve("probe.txt").readText().endsWith("latest"))
        assertEquals(524288L, dir.resolve("logcat.txt").length())
        assertTrue(dir.resolve("logcat.txt").readText().endsWith("last"))
        assertTrue(dir.resolve("meta.txt").readText().contains("versionCode=${BuildConfig.VERSION_CODE}"))
    }

    @Test fun fallbackNamesTheRootSshCanRead() {
        val privateDir = tmp.newFolder()
        var why: Throwable? = null
        val path = bugSnapshot.writeBundle(store(tmp.newFile()), store(privateDir, "bugs"), state, "x", null, null, now) { why = it }
        assertEquals("bugs/20261222-010203", path)
        assertNotNull(why)
        val dir = privateDir.resolve("20261222-010203")
        assertEquals("logcat unavailable\n", dir.resolve("logcat.txt").readText())
        assertTrue(dir.resolve("probe.txt").isFile)
    }

    @Test fun sameSecondAndPruneByModificationTime() {
        val root = tmp.newFolder()
        val other = root.resolve("other").apply { mkdir() }
        val bundles = List(10) { root.resolve(save(root).substringAfterLast('/')) }
        assertEquals(10, bundles.distinct().size)
        assertTrue(bundles[4].setLastModified(1000000L))
        assertTrue(root.resolve(save(root).substringAfterLast('/')).isDirectory)
        assertFalse(bundles[4].exists())
        assertTrue(other.exists())
        assertEquals(10, root.listFiles()!!.count { it != other })
    }

    @Test fun totalStaysUnderTenMegabytes() {
        val root = tmp.newFolder()
        for (i in 1..3) root.resolve("20261220-00000$i").apply { mkdir() }.let { dir ->
            dir.resolve("logcat.txt").writeBytes(ByteArray((4 * MIB).toInt()))
            assertTrue(dir.setLastModified(1_797_000_000_000L + i * 1_000))
        }
        save(root)
        assertFalse(root.resolve("20261220-000001").exists())
        assertTrue(root.walk().filter { it.isFile }.sumOf { it.length() } <= 10 * MIB)
    }
}
