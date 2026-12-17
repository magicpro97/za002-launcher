package com.magicpro97.za002launcher.work

import android.content.ContentValues
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageQuotaMediaTest {
    @Test fun mediaQuotaDeletesOwnedPublishedRowsOnly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val path = "Pictures/ZA002-QuotaTest-${UUID.randomUUID()}"
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        fun add(name: String, pending: Boolean) = checkNotNull(resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })).also { uri ->
            checkNotNull(resolver.openOutputStream(uri)).use { it.write(byteArrayOf(1, 2, 3, 4)) }
            if (!pending) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
        }
        val active = add("active", true)
        val published = add("completed", false)
        try {
            val result = StorageQuota.SCREENSHOTS.pruneMedia(
                resolver, collection, path, context.packageName, StorageQuota.SCREENSHOTS.bytes - 1,
            )
            assertTrue(result.allowed)
            assertEquals(1, result.removed)
            assertTrue(checkNotNull(resolver.query(active, arrayOf(MediaStore.MediaColumns._ID), null, null, null)).use {
                it.moveToFirst()
            })
        } finally {
            resolver.delete(active, null, null)
            try { resolver.delete(published, null, null) } catch (_: Throwable) {}
        }
    }
}
