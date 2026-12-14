package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

/** Guards the day chunk name, the 30-day prune rule and one written, mirrored line. */
class AppLogTest {

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    @Test
    fun chunkNameFollowsTheDay() {
        // Any hour of the same local day lands in one file; midnight starts the next one.
        assertEquals(
            "app-20261208.log",
            logChunkName(Instant.parse("2026-12-08T03:29:59Z"), zone),
        )
        assertEquals(
            "app-20261208.log",
            logChunkName(Instant.parse("2026-12-08T16:59:59Z"), zone),
        )
        assertEquals(
            "app-20261209.log",
            logChunkName(Instant.parse("2026-12-08T17:00:00Z"), zone),
        )
        // 23:59:59 local is still that day, not the next UTC date.
        assertEquals(
            "app-20261208.log",
            logChunkName(Instant.parse("2026-12-08T16:59:00Z"), zone),
        )
    }

    @Test
    fun onlyFilesPastThirtyDaysArePruned() {
        val day = 24L * 60 * 60 * 1000
        assertFalse("a day-old chunk stays", logExpired(1 * day))
        assertFalse("exactly 30 days old stays", logExpired(30 * day))
        assertTrue("a minute past 30 days goes", logExpired(30 * day + 60_000))
        assertFalse("a fresh file stays", logExpired(0))
    }

    @Test
    fun writeAppendsOneShortLineAndPrunesTheOldChunk() {
        val dir = Files.createTempDirectory("applog").toFile()
        try {
            val day = 24L * 60 * 60 * 1000
            val old = File(dir, "app-20260101.log").apply {
                writeText("stale\n")
                setLastModified(System.currentTimeMillis() - 31 * day)
            }
            AppLog(dir).write("WARN", "goong", "401", 12, 16.049887, 108.200123, "401 unauthorized")
            val written = dir.listFiles()!!.first { it.name != old.name && it.length() > 0 }
            val line = written.readLines().single()
            // One line, the fields in order, coordinates at 3 decimals, no URL and no key.
            assertTrue(
                line,
                line.contains(
                    " WARN provider=goong status=401 latencyMs=12 lat=16.050 lon=108.200" +
                        " result=401 unauthorized",
                ),
            )
            assertEquals(1, written.readLines().size)
            assertFalse("a 31-day-old chunk is pruned", old.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun probeLinesAreTaggedAndMirroredOnEveryLine() {
        val dir = Files.createTempDirectory("probelog").toFile()
        try {
            val mirrored = mutableListOf<String>()
            val log = AppLog(dir) { name, file -> mirrored += "$name:${file.length()}"; null }
            log.writeProbe("settings ns=system key=car_door_reminder value=1")
            log.writeProbe("frame kind=byte len=1 sinceMs=-1 data=00")
            val written = dir.listFiles()!!.single { it.length() > 0 }
            val lines = written.readLines()
            assertTrue(lines[0], lines[0].contains(" tag=carprobe settings ns=system key=car_door_reminder value=1"))
            assertTrue(lines[1], lines[1].contains(" tag=carprobe frame kind=byte len=1 sinceMs=-1 data=00"))
            // Every line is mirrored as it is written: a killed process loses no unmirrored tail.
            assertEquals(2, mirrored.size)
            assertTrue(mirrored[1], mirrored[1].startsWith(written.name))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aFailedMirrorIsNotWrittenBackIntoTheLog() {
        val dir = Files.createTempDirectory("mirrorfail").toFile()
        try {
            var calls = 0
            val log = AppLog(dir) { _, _ -> calls++; "SecurityException: no Downloads entry" }
            log.writeProbe("a")
            log.writeProbe("b")
            // The reason is logcat-only: appending it here would recurse forever.
            assertEquals(listOf("a", "b"), dir.listFiles()!!.single().readLines().map { it.substringAfter("tag=carprobe ") })
            assertEquals(2, calls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeCrashSyncFlushesStackTraceAndMirrors() {
        val dir = Files.createTempDirectory("crashlog").toFile()
        try {
            var mirrored = 0
            val log = AppLog(dir) { _, _ -> mirrored++; null }
            log.writeCrashSync("main", IllegalStateException("boom"))
            val text = dir.listFiles()!!.single().readText()
            assertTrue(text, text.contains("FATAL thread=main java.lang.IllegalStateException: boom"))
            assertTrue(text, text.contains("AppLogTest"))
            assertEquals(1, mirrored)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun urgentMirrorAllowlistOnlyFlushesCriticalLinesImmediately() {
        assertTrue(isUrgentMirrorLine("FATAL thread=main boom"))
        assertTrue(isUrgentMirrorLine("tag=carprobe cap started"))
        assertTrue(isUrgentMirrorLine("tag=carprobe cam open id=0"))
        assertTrue(isUrgentMirrorLine("tag=carprobe usb can first frame spd=0"))
        assertTrue(isUrgentMirrorLine("tag=carprobe boot action=android.intent.action.BOOT_COMPLETED"))
        assertTrue(isUrgentMirrorLine("tag=carprobe restore pane launching pkg=vn.vietmap.live"))

        assertFalse(isUrgentMirrorLine("tag=carprobe detect frames=10 avgMs=45"))
        assertFalse(isUrgentMirrorLine("tag=carprobe home default=true"))
        assertFalse(isUrgentMirrorLine("tag=carprobe settings ns=system key=foo value=1"))
    }
}
