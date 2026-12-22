package com.magicpro97.za002launcher.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import com.magicpro97.za002launcher.work.OwnedMedia
import com.magicpro97.za002launcher.work.QuotaEntry
import com.magicpro97.za002launcher.work.StorageQuota
import com.magicpro97.za002launcher.work.prune
import java.io.File

internal const val LOG_MIRROR_RELATIVE = "Download/za002-launcher/logs/"
private val chunkName = Regex("""app-\d{8}(-\d+)?\.log""")

/** MediaStore assigns owner_package_name. Never trust an old URI or a name alone. */
internal class LogMirror(
    context: Context,
    private val path: String = LOG_MIRROR_RELATIVE,
) {
    private val resolver = context.contentResolver
    private val logs = File(context.filesDir, "logs")
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val owned = OwnedMedia(path, context.packageName, pending = false)

    private data class Chunk(val uri: Uri, val name: String)

    // Use selection instead of projecting the hidden owner column on Android 10.
    private fun matches(uri: Uri, name: String): Boolean = resolver.query(
        uri, arrayOf(MediaColumns._ID), "${owned.where} AND ${MediaColumns.DISPLAY_NAME} = ?",
        owned.args + name, null,
    )?.use { it.count == 1 } == true

    private fun entries() = buildList {
        checkNotNull(resolver.query(
            collection, arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DATE_MODIFIED),
            owned.where, owned.args, null,
        )).use { rows ->
            while (rows.moveToNext()) {
                val name = rows.getString(1) ?: continue
                if (!chunkName.matches(name)) continue
                val uri = ContentUris.withAppendedId(collection, rows.getLong(0))
                // SIZE can remain zero after append on Android 10.
                val size = checkNotNull(resolver.openFileDescriptor(uri, "r")).use { it.statSize }
                check(size >= 0)
                add(QuotaEntry(Chunk(uri, name), size, rows.getLong(2) * 1000L))
            }
        }
    }

    private fun reserve(rows: List<QuotaEntry<Chunk>>, extra: Long, active: Chunk?): Boolean {
        val privateBytes = logs.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() }
        return StorageQuota.LOGS.prune(rows, System.currentTimeMillis(), privateBytes + extra, active) {
            owned.delete(resolver, it.uri, it.name)
        }.allowed
    }

    fun pruneExpired() = synchronized(StorageQuota.LOGS) { reserve(entries(), 0, null) }

    fun mirror(name: String, file: File): String? = synchronized(StorageQuota.LOGS) {
        runCatching {
            require(chunkName.matches(name))
            val rows = entries()
            val existing = rows.singleOrNull { it.key.name == name }
            val length = file.length()
            val offset = existing?.bytes ?: 0L
            if (length <= offset) return null
            if (existing == null) {
                val vacant = resolver.query(
                    collection, arrayOf(MediaColumns._ID),
                    "${MediaColumns.DISPLAY_NAME} = ? AND ${MediaColumns.RELATIVE_PATH} IN (?, ?)",
                    arrayOf(name, path.trimEnd('/'), path.trimEnd('/') + "/"), null,
                )?.use { it.count == 0 } == true
                check(vacant) { "Unverified Downloads entry" }
            }
            check(reserve(rows, length - offset, existing?.key)) { "Log quota exceeded" }
            val target = existing?.key?.uri ?: checkNotNull(resolver.insert(collection, ContentValues().apply {
                put(MediaColumns.DISPLAY_NAME, name)
                put(MediaColumns.RELATIVE_PATH, path)
            }))
            try {
                check(matches(target, name)) { "Unverified Downloads target" }
                checkNotNull(resolver.openOutputStream(target, "wa")).use { out ->
                    file.inputStream().use { input ->
                        input.channel.position(offset)
                        input.copyTo(out)
                    }
                }
            } catch (failure: Throwable) {
                // A hidden name collision can make MediaStore rename a new insert.
                if (existing == null) owned.delete(resolver, target)
                throw failure
            }
            null
        }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
    }
}
