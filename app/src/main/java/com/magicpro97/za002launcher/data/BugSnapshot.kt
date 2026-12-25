package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.di.applicationLog
import com.magicpro97.za002launcher.work.QuotaEntry
import com.magicpro97.za002launcher.work.StorageQuota
import com.magicpro97.za002launcher.work.prune
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

internal const val BUGS_RELATIVE = "Download/za002-launcher/bugs"
private val bundleName = Regex("[0-9]{8}-[0-9]{6}")
private val bundleFiles = setOf("state.txt", "probe.txt", "logcat.txt", "meta.txt")

/** Where bundles live. [label] is the path the SSH `ls` and `cat` commands accept. */
internal interface BundleStore {
    val label: String
    /** Bundle name to size and time, only for bundles this app wrote. */
    fun bundles(): List<QuotaEntry<String>>
    /** Writes the whole bundle or leaves nothing behind. */
    fun write(name: String, files: Map<String, ByteArray>)
    fun delete(name: String): Boolean
}

/**
 * Scoped storage refuses java.io writes to /sdcard on the car, so bundles go through MediaStore like
 * LogMirror and TripLog. SSH reads them back through MediaFolder.
 */
internal class MediaBundles(context: Context, private val path: String = BUGS_RELATIVE) : BundleStore {
    override val label = "download/bugs"
    private val resolver = context.contentResolver
    private val owner = context.packageName
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private class Row(val bundle: String, val uri: Uri, val bytes: Long, val modifiedAt: Long)

    private fun rows(): List<Row> = buildList {
        checkNotNull(resolver.query(
            collection, arrayOf(MediaColumns._ID, MediaColumns.RELATIVE_PATH, MediaColumns.DATE_MODIFIED),
            "${MediaColumns.RELATIVE_PATH} LIKE ? AND owner_package_name = ?", arrayOf("$path/%", owner), null,
        )).use { rows ->
            while (rows.moveToNext()) {
                val bundle = rows.getString(1).removePrefix(path).trim('/')
                if (!bundleName.matches(bundle)) continue
                val uri = ContentUris.withAppendedId(collection, rows.getLong(0))
                // SIZE can stay zero on Android 10.
                val bytes = runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: 0L
                add(Row(bundle, uri, bytes, rows.getLong(2) * 1000L))
            }
        }
    }

    override fun bundles() = rows().groupBy { it.bundle }.map { (name, files) ->
        QuotaEntry(name, files.sumOf { it.bytes }, files.maxOf { it.modifiedAt })
    }

    override fun write(name: String, files: Map<String, ByteArray>) {
        val written = ArrayList<Uri>()
        try {
            for ((file, bytes) in files) {
                val uri = checkNotNull(resolver.insert(collection, ContentValues().apply {
                    put(MediaColumns.DISPLAY_NAME, file)
                    put(MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaColumns.RELATIVE_PATH, "$path/$name/")
                }))
                written += uri
                checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            }
        } catch (failure: Exception) {
            written.forEach { runCatching { resolver.delete(it, null, null) } }
            throw failure
        }
    }

    override fun delete(name: String) =
        rows().filter { it.bundle == name }.count { resolver.delete(it.uri, "owner_package_name = ?", arrayOf(owner)) == 1 } > 0
}

/** Private fallback, listed over SSH as the `bugs` root. */
internal class FileBundles(private val root: File, override val label: String = "bugs") : BundleStore {
    override fun bundles() = root.listFiles().orEmpty().filter {
        bundleName.matches(it.name) && it.isDirectory && !Files.isSymbolicLink(it.toPath())
    }.map { dir -> QuotaEntry(dir.name, dir.listFiles().orEmpty().sumOf { it.length() }, dir.lastModified()) }

    override fun write(name: String, files: Map<String, ByteArray>) {
        check(root.mkdirs() || root.isDirectory)
        check(!Files.isSymbolicLink(root.toPath()))
        val dir = root.resolve(name)
        check(dir.mkdir())
        try {
            for ((file, bytes) in files) dir.resolve(file).writeBytes(bytes)
        } catch (failure: Exception) {
            delete(name)
            throw failure
        }
    }

    override fun delete(name: String): Boolean {
        val dir = root.resolve(name)
        // Never recurse into unrelated content.
        bundleFiles.forEach { dir.resolve(it).delete() }
        return dir.delete()
    }
}

@Singleton
internal class BugSnapshot @Inject constructor() {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)
    private val LOGCAT_LIMIT = 512 * 1024

    /** Returns the bundle folder as an SSH path, for example `download/bugs/20261225-101500`. */
    fun write(ctx: Context, state: List<String>, reason: String): String {
        val log = ctx.applicationLog()
        val logs = runCatching { logcat() }.getOrNull()
        return writeBundle(MediaBundles(ctx), FileBundles(File(ctx.filesDir, "bugs")), state, reason, log.currentFile, logs) {
            log.writeProbe("snapshot shared storage failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    @Synchronized
    internal fun writeBundle(
        shared: BundleStore, private: BundleStore, state: List<String>, reason: String,
        probe: File?, logs: ByteArray?, now: LocalDateTime = LocalDateTime.now(), onFallback: (Throwable) -> Unit = {},
    ): String {
        val summary = (state + "reason=$reason").joinToString("\n", postfix = "\n").toByteArray()
        require(summary.size <= 1024 * 1024)
        val tail = runCatching {
            RandomAccessFile(requireNotNull(probe), "r").use { input ->
                val length = input.length()
                val bytes = ByteArray(minOf(length, 65536L).toInt())
                input.seek(length - bytes.size)
                input.readFully(bytes)
                bytes
            }
        }.getOrElse { "probe unavailable\n".toByteArray() }
        val files = mapOf(
            "state.txt" to summary,
            "probe.txt" to tail,
            "logcat.txt" to if (logs == null || logs.isEmpty()) "logcat unavailable\n".toByteArray()
                else logs.copyOfRange(maxOf(0, logs.size - LOGCAT_LIMIT), logs.size),
            "meta.txt" to "time=$now\nversionCode=${BuildConfig.VERSION_CODE}\n".toByteArray(),
        )

        fun save(store: BundleStore): String {
            val older = store.bundles()
            // Take a fresh second even for simultaneous SSH and button requests.
            var time = now
            while (older.any { it.key == time.format(stamp) }) time = time.plusSeconds(1)
            val name = time.format(stamp)
            store.write(name, files)
            // Prune last, so a failed write never costs an older bundle.
            StorageQuota.BUGS.prune(
                older, now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                files.values.sumOf { it.size.toLong() }, null, maxEntries = 9, delete = store::delete,
            )
            return "${store.label}/$name"
        }
        return runCatching { save(shared) }.getOrElse { failure ->
            onFallback(failure)
            save(private)
        }
    }

    private fun logcat(): ByteArray {
        val pid = Process.myPid()
        val child = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "2000", "--pid=$pid"))
        try {
            // Drain stdout to EOF while retaining only the most recent bytes.
            val ring = ByteArray(LOGCAT_LIMIT)
            var offset = 0
            var full = false
            child.inputStream.use { input ->
                while (true) {
                    val n = input.read(ring, offset, ring.size - offset)
                    if (n < 0) break
                    offset += n
                    if (offset == ring.size) {
                        full = true
                        offset = 0
                    }
                }
            }
            check(child.waitFor() == 0)
            return if (full) ring.copyOfRange(offset, ring.size) + ring.copyOf(offset) else ring.copyOf(offset)
        } finally {
            child.destroy()
        }
    }
}
