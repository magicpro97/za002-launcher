package com.magicpro97.za002launcher.work

import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.di.applicationLog
import android.content.Context
import android.util.Log
import android.provider.MediaStore
import com.magicpro97.za002launcher.activitycenter.RECORD_RELATIVE_DIR
import com.magicpro97.za002launcher.activitycenter.SCREENSHOT_RELATIVE_DIR
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.magicpro97.za002launcher.data.ADDRESS_CACHE_MAX_FILES
import com.magicpro97.za002launcher.data.LogMirror
import com.magicpro97.za002launcher.data.LOG_RETENTION_MS
import com.magicpro97.za002launcher.data.logExpired
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

internal const val HOUSEKEEPING_WORK_NAME = "za002_daily_housekeeping"
private const val HOUSEKEEPING_TAG = "Za002Housekeeping"

/**
 * Deletes log chunks under [logsDir] older than [LOG_RETENTION_MS] (30 days).
 * Pure filesystem helper so unit tests verify retention rules without Android.
 */
internal fun pruneExpiredLogs(logsDir: File, nowMs: Long = System.currentTimeMillis()): Int {
    val files = logsDir.listFiles() ?: return 0
    var removed = 0
    for (file in files) {
        if (file.isFile && logExpired(nowMs - file.lastModified())) {
            if (file.delete()) removed++
        }
    }
    return removed
}

/**
 * Prunes stale (> [maxAgeMs]) and excess (> [maxFiles], evicting oldest first) files under
 * [cacheDir] so reverse-geocoding cache never grows unbounded over 8–10 h/day driving.
 */
internal fun pruneAddressCacheDir(
    cacheDir: File,
    maxFiles: Int = ADDRESS_CACHE_MAX_FILES,
    maxAgeMs: Long = LOG_RETENTION_MS,
    nowMs: Long = System.currentTimeMillis(),
): Int {
    val files = cacheDir.listFiles()?.filter { it.isFile } ?: return 0
    var removed = 0
    val remaining = ArrayList<File>(files.size)
    for (file in files) {
        if (nowMs - file.lastModified() > maxAgeMs) {
            if (file.delete()) removed++
        } else {
            remaining += file
        }
    }
    if (remaining.size > maxFiles) {
        remaining.sortBy { it.lastModified() }
        val excess = remaining.size - maxFiles
        for (i in 0 until excess) {
            if (remaining[i].delete()) removed++
        }
    }
    return removed
}

/**
 * Schedules the reboot-surviving daily housekeeping worker with [ExistingPeriodicWorkPolicy.KEEP]
 * so repeated boots or cold starts never reset the 24 h cadence.
 */
internal fun Context.scheduleDailyHousekeeping() {
    runCatching {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(false) // Head unit runs on 12V ACC power, not phone battery.
            .build()
        val request = PeriodicWorkRequestBuilder<HousekeepingWorker>(24L, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            HOUSEKEEPING_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }.onFailure { err ->
        Log.w(HOUSEKEEPING_TAG, "schedule failed: ${err.javaClass.simpleName}: ${err.message}")
    }
}

/**
 * Deferrable, reboot-surviving daily housekeeping worker (logs > 30 days + stale/excess
 * `address-cache` files). Real-time automotive pipelines (USB-CAN 19200 baud, GPS speed,
 * MediaSession, Camera2 ADAS) stay strictly outside WorkManager.
 */
class HousekeepingWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val logsDir = File(applicationContext.filesDir, "logs")
        val cacheDir = File(applicationContext.filesDir, "address-cache")
        runCatching { com.magicpro97.za002launcher.domain.QuadStore(applicationContext.noBackupFilesDir).prune() }
        val logs = StorageQuota.LOGS.pruneFiles(logsDir)
        runCatching { com.magicpro97.za002launcher.data.pruneDiagnosticJournal(java.io.File(applicationContext.filesDir, "diagnostic-sync-records")) }
        runCatching { LogMirror(applicationContext).pruneExpired() }
            .onFailure { Log.w(HOUSEKEEPING_TAG, "Mirror cleanup skipped", it) }
        val cache = StorageQuota.ADDRESS.pruneFiles(cacheDir, maxEntries = ADDRESS_CACHE_MAX_FILES)
        val resolver = applicationContext.contentResolver
        val owner = applicationContext.packageName
        val records = runCatching {
            synchronized(StorageQuota.RECORDS) {
                val active = applicationContext.appEntryPoints().activeRecording().uri
                val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                StorageQuota.RECORDS.pruneStalePendingMedia(resolver, videos, RECORD_RELATIVE_DIR, owner, active)
                StorageQuota.RECORDS.pruneMedia(resolver, videos, RECORD_RELATIVE_DIR, owner, activeUri = active)
            }
        }.getOrNull()
        val screenshots = runCatching {
            StorageQuota.SCREENSHOTS.pruneStalePendingMedia(
                resolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, SCREENSHOT_RELATIVE_DIR, owner,
            )
            StorageQuota.SCREENSHOTS.pruneMedia(resolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                SCREENSHOT_RELATIVE_DIR, owner)
        }.getOrNull()
        val results = listOfNotNull(logs, cache, records, screenshots)
        if (results.any { it.removed != 0 || !it.allowed } || results.size < 4) {
            applicationContext.applicationLog().writeProbe(
                "housekeeping logs=$logs addressCache=$cache records=$records screenshots=$screenshots",
            )
        }
        Result.success()
    }
}
