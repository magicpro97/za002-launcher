package com.magicpro97.za002launcher.work

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import com.magicpro97.za002launcher.data.LOG_RETENTION_MS
import java.io.File

internal const val MIB = 1024L * 1024
internal const val STALE_PENDING_MEDIA_MS = 60L * 60 * 1000

internal enum class StorageQuota(val bytes: Long) {
    LOGS(64 * MIB),
    DIAGNOSTIC_SYNC(2 * MIB),
    ADDRESS(8 * MIB),
    RECORDS(1024 * MIB),
    SCREENSHOTS(256 * MIB),
    BUGS(10 * MIB),
}

internal data class QuotaEntry<T>(val key: T, val bytes: Long, val modifiedAt: Long)

internal data class QuotaResult(
    val allowed: Boolean,
    val removed: Int,
    val bytes: Long,
    val deleteErrors: Int = 0,
)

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
    if (reserve > bytes) {
        return QuotaResult(allowed = false, removed = 0, bytes = used, deleteErrors = 0)
    }
    var count = entries.size
    var removed = 0
    var deleteErrors = 0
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
        } else {
            deleteErrors++
        }
    }
    // A failed deletion must not admit another entry merely because byte usage is low.
    return QuotaResult(used <= bytes - reserve && count <= maxEntries, removed, used, deleteErrors)
}

internal fun StorageQuota.pruneFiles(
    dir: File,
    now: Long = System.currentTimeMillis(),
    reserve: Long = 0,
    protected: File? = null,
    maxEntries: Int = Int.MAX_VALUE,
): QuotaResult = synchronized(this) {
    prune(
        dir.listFiles()?.filter { it.isFile }?.map { QuotaEntry(it, it.length(), it.lastModified()) }.orEmpty(),
        now, reserve, protected, maxEntries, File::delete,
    )
}

// Repeat the selection at deletion time. An ID alone does not describe the current row.
internal class OwnedMedia(relativePath: String, owner: String, pending: Boolean) {
    private val path = relativePath.trimEnd('/')
    val where = "${MediaColumns.RELATIVE_PATH} IN (?, ?) AND owner_package_name = ? AND " +
        "${MediaColumns.IS_PENDING} = ${if (pending) 1 else 0}"
    val args = arrayOf(path, "$path/", owner)

    fun delete(resolver: ContentResolver, uri: Uri, name: String? = null): Boolean = runCatching {
        if (name == null) resolver.delete(uri, where, args) == 1
        else resolver.delete(uri, "$where AND ${MediaColumns.DISPLAY_NAME} = ?", args + name) == 1
    }.getOrDefault(false)
}

internal fun StorageQuota.pruneMedia(
    resolver: ContentResolver,
    collection: Uri,
    relativePath: String,
    owner: String,
    reserve: Long = 0,
    activeUri: Uri? = null,
): QuotaResult = synchronized(this) {
    val entries = mutableListOf<QuotaEntry<Uri>>()
    val pending = OwnedMedia(relativePath, owner, pending = true)
    val published = OwnedMedia(relativePath, owner, pending = false)
    val count = resolver.query(
        collection, arrayOf(MediaColumns._ID, MediaColumns.SIZE, MediaColumns.DATE_MODIFIED),
        published.where, published.args, null,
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
    // Include owned pending rows in the byte budget without evicting active captures.
    val pendingBytes = runCatching {
        var total = 0L
        resolver.query(
            MediaStore.setIncludePending(collection),
            arrayOf(MediaColumns._ID, MediaColumns.SIZE),
            pending.where, pending.args, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                val size = cursor.getLong(1).takeIf { it > 0 }
                    ?: resolver.openFileDescriptor(uri, "r")?.use { it.statSize }?.takeIf { it >= 0 }
                    ?: 0L
                total += size
            }
        }
        total
    }.getOrDefault(0L)
    prune(
        entries, System.currentTimeMillis(), reserve + pendingBytes,
        entries.firstOrNull { it.key.lastPathSegment == activeUri?.lastPathSegment }?.key,
    ) { uri ->
        published.delete(resolver, uri)
    }
}

/** Removes orphaned app-owned IS_PENDING=1 rows older than [staleAgeMs], never touching [activeUri]. */
internal fun StorageQuota.pruneStalePendingMedia(
    resolver: ContentResolver,
    collection: Uri,
    relativePath: String,
    owner: String,
    activeUri: Uri? = null,
    nowMs: Long = System.currentTimeMillis(),
    staleAgeMs: Long = STALE_PENDING_MEDIA_MS,
): Int = synchronized(this) {
    val pending = OwnedMedia(relativePath, owner, pending = true)
    var removed = 0
    try {
        resolver.query(
            MediaStore.setIncludePending(collection),
            arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DATE_MODIFIED),
            pending.where, pending.args, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                if (uri.lastPathSegment == activeUri?.lastPathSegment) continue
                val name = cursor.getString(1).orEmpty()
                if (!name.startsWith("ZA002_")) continue
                val modifiedMs = cursor.getLong(2) * 1000L
                if (nowMs - modifiedMs >= staleAgeMs) {
                    if (pending.delete(resolver, uri, name)) {
                        removed++
                    }
                }
            }
        }
    } catch (_: Throwable) {
    }
    removed
}
