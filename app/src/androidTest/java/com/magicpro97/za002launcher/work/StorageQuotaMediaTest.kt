package com.magicpro97.za002launcher.work

import android.content.ContentUris
import android.content.ContentValues
import android.content.ContextWrapper
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.data.LogMirror
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        val active = add("ZA002_active", true)
        val published = add("completed", false)
        try {
            val owner = context.packageName
            assertFalse(OwnedMedia(path, "other.package", true).delete(resolver, active))
            assertFalse(OwnedMedia("$path/wrong", owner, true).delete(resolver, active))
            assertFalse(OwnedMedia(path, owner, false).delete(resolver, active))
            fun prune(uri: Uri?) = StorageQuota.SCREENSHOTS.pruneStalePendingMedia(
                resolver, collection, path, owner, uri, nowMs = System.currentTimeMillis() + 10 * STALE_PENDING_MEDIA_MS,
            )
            assertEquals(0, prune(active))
            val result = StorageQuota.SCREENSHOTS.pruneMedia(
                resolver, collection, path, context.packageName, StorageQuota.SCREENSHOTS.bytes - 5,
            )
            assertTrue(result.allowed)
            assertEquals(1, result.removed)
            assertTrue(checkNotNull(resolver.query(active, arrayOf(MediaStore.MediaColumns._ID), null, null, null)).use {
                it.moveToFirst()
            })
            assertEquals(1, prune(null))
        } finally {
            OwnedMedia(path, context.packageName, true).delete(resolver, active)
            OwnedMedia(path, context.packageName, false).delete(resolver, published)
        }
    }

    @Test fun downloadsMirrorResumesOnlyOwnedChunkAndCountsPrivateBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val path = "Download/ZA002-QuotaTest-${UUID.randomUUID()}/"
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val name = "app-20261220.log"
        val dir = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
        val local = object : ContextWrapper(context) {
            override fun getFilesDir() = dir
        }
        val logs = File(dir, "logs").apply { mkdirs() }
        val file = File(logs, name)
        val filler = File(logs, "private")
        val mirror = LogMirror(local, path)
        val owned = OwnedMedia(path, context.packageName, false)
        fun content(): String {
            val id = checkNotNull(resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
                owned.where, owned.args, null)).use {
                assertEquals(1, it.count)
                it.moveToFirst()
                it.getLong(0)
            }
            return checkNotNull(resolver.openInputStream(ContentUris.withAppendedId(collection, id)))
                .bufferedReader().use { it.readText() }
        }
        try {
            file.writeText("one")
            assertNull(mirror.mirror(name, file))
            file.appendText("two")
            val wrong = object : ContextWrapper(local) {
                override fun getPackageName() = "other.package"
            }
            assertNotNull(LogMirror(wrong, path).mirror(name, file))
            assertEquals("one", content())
            assertNull(LogMirror(local, path).mirror(name, file))
            assertEquals("onetwo", content())
            java.io.RandomAccessFile(filler, "rw").use { it.setLength(StorageQuota.LOGS.bytes - 10) }
            file.appendText("x")
            assertNotNull(mirror.mirror(name, file))
            assertEquals("onetwo", content())
            assertTrue(mirror.pruneExpired())
        } finally {
            resolver.delete(collection, owned.where, owned.args)
            dir.deleteRecursively()
        }
    }
}
