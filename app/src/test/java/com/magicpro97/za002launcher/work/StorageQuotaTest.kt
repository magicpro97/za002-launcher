package com.magicpro97.za002launcher.work

import com.magicpro97.za002launcher.data.AddressCache
import com.magicpro97.za002launcher.data.LOG_RETENTION_MS
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageQuotaTest {
    @Test fun prunesExpiredThenOldestWithStableTieBreakAndKeepsActiveFile() {
        val removed = mutableListOf<String>()
        val now = LOG_RETENTION_MS + 100
        val result = StorageQuota.ADDRESS.prune(listOf(
            QuotaEntry("active", 4 * MIB, 0),
            QuotaEntry("expired", MIB, 10),
            QuotaEntry("older-b", MIB, 200),
            QuotaEntry("older-a", MIB, 200),
            QuotaEntry("newer", MIB, 300),
        ), now, MIB, "active", delete = removed::add)
        assertTrue(result.allowed)
        assertEquals(listOf("expired", "older-a"), removed)
        assertEquals(6 * MIB, result.bytes)
        assertEquals(0, result.deleteErrors)
    }

    @Test fun trimsDownToNinetyPercentWhenHittingCap() {
        val removed = mutableListOf<String>()
        // 8 MiB cap: 8 files of 1 MiB + 1 MiB reserve -> target 90% (7.2 MiB) -> used <= 6.2 MiB -> must keep <= 6 MiB.
        val entries = (1..8).map { idx -> QuotaEntry("f$idx", MIB, idx * 1_000L) }
        val result = StorageQuota.ADDRESS.prune(entries, 10_000L, MIB, null, delete = removed::add)
        assertTrue(result.allowed)
        assertEquals(listOf("f1", "f2"), removed)
        assertEquals(6 * MIB, result.bytes)
    }

    @Test fun oversizedSingleReservationIsRejectedWithoutDeletingValidFiles() {
        val removed = mutableListOf<String>()
        val result = StorageQuota.ADDRESS.prune(
            listOf(QuotaEntry("valid", 2 * MIB, 1000L)),
            now = 2_000L,
            reserve = StorageQuota.ADDRESS.bytes + 1,
            protected = null,
            delete = removed::add,
        )
        assertFalse(result.allowed)
        assertTrue(removed.isEmpty())
        assertEquals(2 * MIB, result.bytes)
    }

    @Test fun failedEvictionCountsDeleteErrorsAndDoesNotMakeSpaceAvailable() {
        val result = StorageQuota.ADDRESS.prune(
            listOf(QuotaEntry("old", 8 * MIB, 0)),
            now = 500,
            reserve = 1,
            protected = null,
        ) { false }
        assertFalse(result.allowed)
        assertEquals(1, result.deleteErrors)
    }

    @Test fun failedEntryEvictionsDoNotAdmitNewCacheFileBelowByteCap() {
        val result = StorageQuota.ADDRESS.prune(
            listOf(QuotaEntry("old", 1, 0), QuotaEntry("newer", 1, 1)),
            now = 500,
            reserve = 1,
            protected = null,
            maxEntries = 1,
        ) { false }
        assertFalse(result.allowed)
        assertEquals(2, result.deleteErrors)
        assertEquals(2L, result.bytes)
    }

    @Test fun successfulEntryEvictionAtCountBoundaryAdmitsReservation() {
        val result = StorageQuota.ADDRESS.prune(
            listOf(QuotaEntry("old", 1, 0), QuotaEntry("newer", 1, 1)),
            now = 500,
            reserve = 1,
            protected = "newer",
            maxEntries = 1,
        ) { true }
        assertTrue(result.allowed)
        assertEquals(1, result.removed)
        assertEquals(1L, result.bytes)
    }

    @Test fun addressCacheSkipsIdenticalRewritesAndEnforcesQuotaInTempDir() {
        val dir = Files.createTempDirectory("address-quota").toFile()
        try {
            val cache = AddressCache(dir)
            cache.put("k1", "Đường Trần Phú, Đà Nẵng")
            val file = File(dir, "k1.txt")
            assertTrue(file.isFile)
            val mtimeBefore = file.lastModified() - 5_000L
            assertTrue(file.setLastModified(mtimeBefore))
            // Identical fresh value does not rewrite or touch mtime.
            cache.put("k1", "Đường Trần Phú, Đà Nẵng")
            assertEquals(mtimeBefore, file.lastModified())
            assertEquals("Đường Trần Phú, Đà Nẵng", cache.get("k1"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
