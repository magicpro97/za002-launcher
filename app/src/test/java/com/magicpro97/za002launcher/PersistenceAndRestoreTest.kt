package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.Home
import android.content.ComponentCallbacks2
import android.content.Intent
import com.magicpro97.za002launcher.data.BUBBLE_SIZE_DP
import com.magicpro97.za002launcher.data.DEFAULT_BUBBLE_X
import com.magicpro97.za002launcher.data.DEFAULT_BUBBLE_Y
import com.magicpro97.za002launcher.data.PANE_RESTORE_CRASH_WINDOW_MS
import com.magicpro97.za002launcher.data.shouldAttemptPaneRestore
import com.magicpro97.za002launcher.work.pruneAddressCacheDir
import com.magicpro97.za002launcher.work.pruneExpiredLogs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PersistenceAndRestoreTest {

    @Test
    fun paneRestoreCrashLoopGuardBlocksUnconfirmedCrashWithinWindow() {
        val t0 = 1_700_000_000_000L
        // First ever restore: allowed.
        assertTrue(shouldAttemptPaneRestore(lastAttemptMs = 0L, lastSuccessMs = 0L, nowMs = t0))
        // Prior restore succeeded: allowed.
        assertTrue(shouldAttemptPaneRestore(lastAttemptMs = t0, lastSuccessMs = t0 + 3_000L, nowMs = t0 + 5_000L))
        // Prior restore started 5 s ago and never confirmed success (crashed!): blocked.
        assertFalse(shouldAttemptPaneRestore(lastAttemptMs = t0, lastSuccessMs = 0L, nowMs = t0 + 5_000L))
        // Prior restore crashed right before the 15 s boundary: still blocked.
        assertFalse(
            shouldAttemptPaneRestore(
                lastAttemptMs = t0,
                lastSuccessMs = t0 - 1_000L,
                nowMs = t0 + PANE_RESTORE_CRASH_WINDOW_MS - 1L,
            ),
        )
        // Once past the 15 s window, restore is allowed again.
        assertTrue(
            shouldAttemptPaneRestore(
                lastAttemptMs = t0,
                lastSuccessMs = 0L,
                nowMs = t0 + PANE_RESTORE_CRASH_WINDOW_MS,
            ),
        )
        // RTC clock jump backwards after cold power-off must not permanently lock out restore.
        assertTrue(shouldAttemptPaneRestore(lastAttemptMs = t0, lastSuccessMs = 0L, nowMs = t0 - 60_000L))
    }

    @Test
    fun bootRestoreActionAllowlistMatchesBootAndUpgradeOnly() {
        assertTrue(isBootRestoreAction(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(isBootRestoreAction(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertTrue(isBootRestoreAction(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(isBootRestoreAction(Intent.ACTION_SCREEN_ON))
        assertFalse(isBootRestoreAction(null))
    }

    @Test
    fun trimMemoryThresholdCoversRunningLowAndUiHidden() {
        @Suppress("DEPRECATION")
        assertTrue(shouldTrimExpendableCaches(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(shouldTrimExpendableCaches(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(shouldTrimExpendableCaches(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        @Suppress("DEPRECATION")
        assertFalse(shouldTrimExpendableCaches(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
    }

    @Test
    fun housekeepingPrunesExpiredLogsAndBoundedAddressCache() {
        val root = Files.createTempDirectory("housekeeping").toFile()
        try {
            val now = 1_700_000_000_000L
            val day = 24L * 60 * 60 * 1000L
            val logs = File(root, "logs").apply { mkdirs() }
            val oldLog = File(logs, "app-20260101.log").apply {
                writeText("old")
                setLastModified(now - 31 * day)
            }
            val freshLog = File(logs, "app-20261213.log").apply {
                writeText("fresh")
                setLastModified(now - 2 * day)
            }
            assertEquals(1, pruneExpiredLogs(logs, nowMs = now))
            assertFalse(oldLog.exists())
            assertTrue(freshLog.exists())

            val cache = File(root, "address-cache").apply { mkdirs() }
            val expiredCache = File(cache, "expired.txt").apply {
                writeText("old")
                setLastModified(now - 35 * day)
            }
            val recent = (1..5).map { idx ->
                File(cache, "cell_$idx.txt").apply {
                    writeText("addr $idx")
                    setLastModified(now - (10 - idx) * 1_000L)
                }
            }
            // Limit to 3 newest files: 1 expired + 2 oldest recent files removed = 3 removed.
            val removed = pruneAddressCacheDir(cache, maxFiles = 3, maxAgeMs = 30 * day, nowMs = now)
            assertEquals(3, removed)
            assertFalse(expiredCache.exists())
            assertFalse(recent[0].exists())
            assertFalse(recent[1].exists())
            assertTrue(recent[2].exists())
            assertTrue(recent[3].exists())
            assertTrue(recent[4].exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun default360BubbleDoesNotCollideWithRightRailGridOrVolume() {
        val bubbleRight = DEFAULT_BUBBLE_X + BUBBLE_SIZE_DP
        val bubbleBottom = DEFAULT_BUBBLE_Y + BUBBLE_SIZE_DP
        assertTrue(DEFAULT_BUBBLE_X >= 0f && bubbleRight <= Home.W.toFloat())
        assertTrue(DEFAULT_BUBBLE_Y >= 0f && bubbleBottom <= Home.H.toFloat())
        // Right Rail Grid button lives around y = 44..108, Volume rocker ends at y = 634.
        assertTrue("bubble must sit below right-rail Grid button", DEFAULT_BUBBLE_Y > 120f)
        assertTrue("bubble must sit below right-rail Volume rocker (y=434..634)", DEFAULT_BUBBLE_Y > 634f)
    }
}
