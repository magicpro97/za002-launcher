package com.magicpro97.za002launcher

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/** Where the mirrored chunks land, under the phone/unit's own Downloads folder. */
internal const val LOG_MIRROR_RELATIVE = "Download/za002-log/"

/**
 * Copies each 15-minute log chunk into MediaStore Downloads (`Download/za002-log/<chunk>.log`)
 * with append mode `wa`, so the owner opens the Files app and reads the log without adb.
 *
 * Only the bytes appended since the last copy are written, tracked per chunk, and a re-created
 * mirror after a restart reuses the document with the same name instead of piling up copies.
 * API 29+ owns its own Downloads insert; no permission is asked for.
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
            val target = uri ?: open(name)?.also { uri = it } ?: return "no Downloads entry for $name"
            context.contentResolver.openOutputStream(target, "wa")?.use { out ->
                file.inputStream().use { input ->
                    input.skip(offset)
                    input.copyTo(out)
                }
            } ?: return "openOutputStream returned null"
            offset = length
            null
        }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
    }

    /** The existing document with this chunk name, or a fresh one in [LOG_MIRROR_RELATIVE]. */
    private fun open(name: String): Uri? {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val resolver = context.contentResolver
        resolver.query(
            collection,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=?",
            arrayOf(name),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) return ContentUris.withAppendedId(collection, cursor.getLong(0))
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.RELATIVE_PATH, LOG_MIRROR_RELATIVE)
        }
        return resolver.insert(collection, values)
    }
}
