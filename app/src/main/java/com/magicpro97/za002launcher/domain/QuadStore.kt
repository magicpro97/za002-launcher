package com.magicpro97.za002launcher.domain

import java.io.File
import java.io.FileInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun DrivingSample.quadReady(now: Long) =
    gear == "P" && speedKmh == 0 && parkedConfirmed && parkGeneration > 0 &&
        quadSinceMs >= 0 && atMs - quadSinceMs >= 1000 && now - atMs in 0 until 500L

/** Only IO workers enter this lock. All instances share one private directory. */
internal class QuadStore(
    root: File,
    private val space: (File) -> Long = { it.usableSpace },
    private val clock: () -> Long = System::currentTimeMillis,
) : SshShared {
    private val dir = File(root.canonicalFile, "park-quad")
    private val pending = File(dir, ".pending")
    private companion object {
        val lock = Any()
        val namePattern = Regex("[0-9]{13}-[0-9a-f]{64}\\.zip")
        const val TTL = 86_400_000L
        const val FREE_FLOOR = 32L * 1024 * 1024
        // Includes 1,382,400 bytes of I420, 288,054 BMP, 64 KiB metadata and ZIP overhead.
        const val TEMP_BUDGET = 2L * 1024 * 1024
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun current(): List<File> {
        val now = clock()
        return dir.listFiles().orEmpty().filter { file ->
            if (!namePattern.matches(file.name)) return@filter false
            val age = now - file.name.take(13).toLong()
            if (age !in 0 until TTL) {
                file.delete()
                return@filter false
            }
            file.isFile && file.canonicalFile == file.absoluteFile && file.length() in 1..1800000L
        }.sortedBy { it.name }
    }

    private fun valid(file: File): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(16384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return file.name.endsWith("-" + digest.digest().hex() + ".zip")
    }

    fun prune() = synchronized(lock) {
        pending.delete()
        current().dropLast(3).forEach { it.delete() }
    }

    override fun files() = synchronized(lock) {
        current().takeLast(3).filter(::valid).map { it.name }
    }

    override fun open(path: String): FileInputStream = synchronized(lock) {
        val file = current().takeLast(3).single { it.name == path }
        require(valid(file) && clock() - path.take(13).toLong() in 0 until TTL)
        file.inputStream()
    }

    fun save(at: Long, metadata: String, pixels: ByteArray, bmp: ByteArray? = null, allowed: () -> Boolean): Boolean = synchronized(lock) {
        require(pixels.size in 1..1382400 && metadata.toByteArray().size <= 65536)
        require(bmp == null || bmp.size == 288054)
        check(dir.mkdirs() || dir.isDirectory)
        if (space(dir) < FREE_FLOOR + TEMP_BUDGET) return false
        if (pending.exists()) check(pending.delete())
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            ZipOutputStream(DigestOutputStream(pending.outputStream().buffered(), digest)).use { zip ->
                zip.setLevel(0)
                zip.putNextEntry(ZipEntry("frame.i420"))
                zip.write(pixels)
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("metadata.json"))
                zip.write(metadata.toByteArray())
                zip.closeEntry()
                if (bmp != null) {
                    zip.putNextEntry(ZipEntry("surround.bmp"))
                    zip.write(bmp)
                    zip.closeEntry()
                }
            }
            val target = File(dir, at.toString() + "-" + digest.digest().hex() + ".zip")
            val old = current()
            if (!namePattern.matches(target.name) || clock() - at !in 0 until TTL ||
                space(dir) < FREE_FLOOR || !allowed()) return false
            check(pending.renameTo(target))
            old.dropLast(2).forEach {
                if (!it.delete()) {
                    target.delete()
                    return false
                }
            }
            true
        } finally {
            pending.delete()
        }
    }
}
