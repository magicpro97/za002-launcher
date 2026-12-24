package com.magicpro97.za002launcher.data.carmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.magicpro97.za002launcher.domain.carmodel.ImportedModel
import com.magicpro97.za002launcher.domain.carmodel.importedFileName
import com.magicpro97.za002launcher.domain.carmodel.inSampleSizeFor
import com.magicpro97.za002launcher.domain.carmodel.modelSizeOk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal class ModelFiles(private val context: Context, private val ioDispatcher: CoroutineDispatcher) {
    suspend fun decode(file: File): Bitmap? = withContext(ioDispatcher) {
        if (!file.exists()) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = inSampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        BitmapFactory.decodeFile(file.path, opts)
    }

    fun dir(): File = File(context.filesDir, "models")
    private fun ensureModelsDir(): File = dir().apply { mkdirs() }

    fun copyIn(uri: Uri): ImportedModel {
        val name = queryName(uri) ?: "model"
        val id = UUID.randomUUID().toString()
        val target = File(ensureModelsDir(), importedFileName(id))
        var total = 0L
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Không mở được ảnh")
            input.use { ins ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (!modelSizeOk(total)) error("Ảnh quá lớn (tối đa 8 MB)")
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!modelSizeOk(total)) error("Ảnh quá lớn (tối đa 8 MB)")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Tệp không phải ảnh")
            return ImportedModel(id, name)
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
    }

    private fun queryName(uri: Uri): String? {
        val proj = arrayOf(OpenableColumns.DISPLAY_NAME)
        context.contentResolver.query(uri, proj, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }
}
