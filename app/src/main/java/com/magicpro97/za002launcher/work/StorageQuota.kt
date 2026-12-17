package com.magicpro97.za002launcher.work

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore.MediaColumns
import com.magicpro97.za002launcher.LOG_RETENTION_MS
import java.io.File

internal const val MIB = 1024L * 1024

internal enum class StorageQuota(val bytes: Long) {
    LOGS(64 * MIB),
    ADDRESS(8 * MIB),
    RECORDS(1024 * MIB),
    SCREENSHOTS(256 * MIB),
}

internal data class QuotaEntry<T>(val key: T, val bytes: Long, val modifiedAt: Long)

internal data class QuotaResult(val allowed: Boolean, val removed: Int, val bytes: Long)

internal fun <T> StorageQuota.prune(
    entries: List<QuotaEntry<T>>,
    now: Long,
    reserve: Long,
    protected: T?,
    maxEntries: Int = Int.MAX_VALUE,
    delete: (T) -> Boolean,
): QuotaResult {
    require(reserve >= 0)
    var used = entries.sumOf { it.bytes.coerceAtLeast(0) }
    var count = entries.size
    var removed = 0
    val ordered = entries.filter { it.key != protected }.sortedWith(
        compareBy<QuotaEntry<T>> { it.modifiedAt }.thenBy { it.key.toString() },
    )
    val target = if (reserve > bytes - used || (used > 0 && used + reserve == bytes)) bytes * 9 / 10 else bytes
    for (entry in ordered) {
        if (now - entry.modifiedAt <= LOG_RETENTION_MS && used <= target - reserve && count <= maxEntries) break
        if (delete(entry.key)) {
            used -= entry.bytes
            count--
            removed++
        }
    }
    return QuotaResult(used <= bytes - reserve, removed, used)
}

internal fun StorageQuota.pruneFiles(
    dir: File,
    now: Long = System.currentTimeMillis(),
    reserve: Long = 0,
    protected: File? = null,
    maxEntries: Int = Int.MAX_VALUE,
): QuotaResult = synchronized(this) {
    prune(dir.listFiles()?.filter { it.isFile }?.map { QuotaEntry(it, it.length(), it.lastModified()) }.orEmpty(),
        now, reserve, protected, maxEntries, File::delete)
}

internal fun StorageQuota.pruneMedia(
    resolver: ContentResolver,
    collection: Uri,
    relativePath: String,
    owner: String,
    reserve: Long = 0,
): QuotaResult = synchronized(this) {
    val entries = mutableListOf<QuotaEntry<Uri>>()
    val ownerColumn = "owner_package_name"
    val count = resolver.query(
        collection, arrayOf(MediaColumns._ID, MediaColumns.SIZE, MediaColumns.DATE_MODIFIED),
        "${MediaColumns.RELATIVE_PATH} IN (?, ?) AND $ownerColumn = ? AND ${MediaColumns.IS_PENDING} = 0",
        arrayOf(relativePath.trimEnd('/'), relativePath.trimEnd('/') + "/", owner), null,
    )?.use { cursor ->
        while (cursor.moveToNext()) {
            val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
            val size = cursor.getLong(1).takeIf { it > 0 }
                ?: resolver.openFileDescriptor(uri, "r")?.use { it.statSize }?.takeIf { it >= 0 }
                ?: return QuotaResult(false, 0, bytes)
            entries += QuotaEntry(uri, size, cursor.getLong(2) * 1000)
        }
        cursor.count
    } ?: return QuotaResult(false, 0, bytes)
    check(count == entries.size)
    prune(entries, System.currentTimeMillis(), reserve, null) { uri ->
        runCatching { resolver.delete(uri, null, null) == 1 }.getOrDefault(false)
    }
}
