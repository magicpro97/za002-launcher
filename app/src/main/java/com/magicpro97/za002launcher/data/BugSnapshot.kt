package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.di.applicationLog
import android.content.Context
import android.os.Process
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class BugSnapshot @Inject constructor() {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)
    private val bundleName = Regex("[0-9]{8}-[0-9]{6}")
    private val files = setOf("state.txt", "probe.txt", "logcat.txt", "meta.txt")
    private val LOGCAT_LIMIT = 512 * 1024

    fun write(ctx: Context, state: List<String>, reason: String): File {
        val probe = ctx.applicationLog().currentFile
        val logs = runCatching { logcat() }.getOrNull()
        return writeBundle(File("/sdcard/Download/za002-launcher/bugs"), File(ctx.filesDir, "bugs"),
            state, reason, probe, logs)
    }

    @Synchronized
    internal fun writeBundle(
        external: File, internalDir: File, state: List<String>, reason: String,
        probe: File?, logs: ByteArray?, now: LocalDateTime = LocalDateTime.now(),
    ): File {
        val summary = (state + "reason=$reason").joinToString("\n", postfix = "\n").toByteArray()
        // Even with both logs at their caps and metadata, stay well below 10 MB.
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

        fun save(root: File): File {
            check(root.mkdirs() || root.isDirectory)
            check(!Files.isSymbolicLink(root.toPath()))
            // Reserve a fresh second even for simultaneous SSH and button requests.
            var time = now
            while (root.resolve(time.format(stamp)).exists()) time = time.plusSeconds(1)
            val dir = root.resolve(time.format(stamp))
            check(dir.mkdir())
            try {
                dir.resolve("state.txt").writeBytes(summary)
                dir.resolve("probe.txt").writeBytes(tail)
                dir.resolve("logcat.txt").outputStream().use { out ->
                    if (logs == null || logs.isEmpty()) out.write("logcat unavailable\n".toByteArray())
                    else out.write(logs, maxOf(0, logs.size - LOGCAT_LIMIT), minOf(logs.size, LOGCAT_LIMIT))
                }
                dir.resolve("meta.txt").writeText("time=$now\nversionCode=${BuildConfig.VERSION_CODE}\n")
            } catch (e: Exception) {
                removeBundle(dir)
                throw e
            }
            val older = root.listFiles().orEmpty().filter {
                it != dir && bundleName.matches(it.name) && it.isDirectory && !Files.isSymbolicLink(it.toPath())
            }.sortedBy { it.lastModified() }
            older.dropLast(9).forEach(::removeBundle)
            return dir
        }
        return runCatching { save(external) }.getOrElse { save(internalDir) }
    }

    private fun removeBundle(dir: File) {
        // Never recurse into unrelated content on shared storage.
        files.forEach { dir.resolve(it).delete() }
        dir.delete()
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
