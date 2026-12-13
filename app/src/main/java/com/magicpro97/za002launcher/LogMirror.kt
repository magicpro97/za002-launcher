package com.magicpro97.za002launcher

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/** Where the mirrored chunks land, under the unit's own Downloads folder. */
internal const val LOG_MIRROR_RELATIVE = "Download/za002-launcher/logs/"

/**
 * Copies each day's log chunk into MediaStore Downloads
 * (`Download/za002-launcher/logs/<chunk>.log`) with append mode `wa`, so the owner opens the Files
 * app - or pulls it over ssh - and reads the log without adb.
 *
 * Only the bytes appended since the last copy are written, tracked per chunk, and a re-created
 * mirror after a restart resumes at the document's own size instead of appending the whole day
 * again. API 29+ owns its own Downloads insert; no permission is asked for.
 */
internal class LogMirror(private val context: Context) {

    private var chunk: String? = null
    private var uri: Uri? = null
    private var offset = 0L

    /** Append what [file] gained since the last call. Returns null, or the failure reason. */
    fun mirror(name: String, file: File): String? {
        if (chunk != name) {
            chunk = name
            uri = null
            offset = 0L
        }
        val length = file.length()
        if (length <= offset) return null
        return runCatching {
            val target = uri ?: open(name, length)?.also { uri = it } ?: return "no Downloads entry for $name"
            if (length <= offset) return null
            context.contentResolver.openOutputStream(target, "wa")?.use { out ->
                file.inputStream().use { input ->
                    var remaining = offset
                    while (remaining > 0L) {
                        val skipped = input.skip(remaining)
                        if (skipped <= 0L) {
                            if (input.read() < 0) break
                            remaining--
                        } else {
                            remaining -= skipped
                        }
                    }
                    input.copyTo(out)
                }
            } ?: return "openOutputStream returned null"
            offset = length
            null
        }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
    }

    /**
     * The existing document with this chunk name in [LOG_MIRROR_RELATIVE], or a fresh one. An
     * existing document's size becomes the resume point, capped at [length] so a document that is
     * longer than the private file (a stale copy) does not skip new lines.
     */
    private fun open(name: String, length: Long): Uri? {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val resolver = context.contentResolver
        resolver.query(
            collection,
            arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.SIZE),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(name, LOG_MIRROR_RELATIVE),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val existing = ContentUris.withAppendedId(collection, cursor.getLong(0))
                // MediaStore.Downloads.SIZE can stay stale (0) after mode="wa" appends on API 29;
                // query the underlying file descriptor length so restarts never duplicate the log.
                val fdLen = runCatching {
                    resolver.openAssetFileDescriptor(existing, "r")?.use { it.length }
                }.getOrNull()?.takeIf { it >= 0L }
                val actualSize = maxOf(cursor.getLong(1), fdLen ?: 0L)
                offset = minOf(actualSize, length)
                return existing
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.RELATIVE_PATH, LOG_MIRROR_RELATIVE)
        }
        return resolver.insert(collection, values)
    }
}
