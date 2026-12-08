package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

/** Guards the 15-minute log chunk name, the 30-day prune rule and one written line. */
class AppLogTest {

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    @Test
    fun chunkNameFollowsTheQuarterHour() {
        // 10:29:59 still belongs to the 10:15 chunk; 10:30 starts a new file.
        assertEquals(
            "app-20261208-1015.log",
            logChunkName(Instant.parse("2026-12-08T03:29:59Z"), zone),
        )
        assertEquals(
            "app-20261208-1030.log",
            logChunkName(Instant.parse("2026-12-08T03:30:00Z"), zone),
        )
        // Top of the hour and the last slot both land on 00/45.
        assertEquals(
            "app-20261208-1100.log",
            logChunkName(Instant.parse("2026-12-08T04:00:00Z"), zone),
        )
        assertEquals(
            "app-20261208-1045.log",
            logChunkName(Instant.parse("2026-12-08T03:59:59Z"), zone),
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
            val old = File(dir, "app-20260101-0000.log").apply {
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
    fun probeLinesAreTaggedAndMirroredOncePerWindow() {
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
            // Both lines land in the chunk; the mirror runs once and only 10 s later again.
            assertEquals(1, mirrored.size)
            assertTrue(mirrored[0], mirrored[0].startsWith(written.name))
        } finally {
            dir.deleteRecursively()
        }
    }
}
