package com.magicpro97.za002launcher.work

import com.magicpro97.za002launcher.LOG_RETENTION_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageQuotaTest {
    @Test fun prunesExpiredThenOldestAndKeepsActiveFile() {
        val removed = mutableListOf<String>()
        val now = LOG_RETENTION_MS + 100
        val result = StorageQuota.ADDRESS.prune(listOf(
            QuotaEntry("active", 4 * MIB, 0),
            QuotaEntry("expired", MIB, 10),
            QuotaEntry("older", 2 * MIB, 200),
            QuotaEntry("newer", MIB, 300),
        ), now, MIB, "active", delete = removed::add)
        assertTrue(result.allowed)
        assertEquals(listOf("expired", "older"), removed)
        assertEquals(5 * MIB, result.bytes)
    }

    @Test fun failedEvictionDoesNotMakeSpaceAvailable() {
        val result = StorageQuota.ADDRESS.prune(listOf(QuotaEntry("old", 8 * MIB, 0)),
            500, 1, null) { false }
        assertFalse(result.allowed)
    }
}
