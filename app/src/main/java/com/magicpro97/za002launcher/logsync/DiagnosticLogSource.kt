package com.magicpro97.za002launcher.logsync

import android.system.Os
import android.system.OsConstants
import com.magicpro97.za002launcher.domain.logsync.*
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One bounded metadata snapshot; no quota or AppLog lock while reading or transferring. */
internal class DiagnosticLogSource(private val dir: File) {

    suspend fun plan(stored: SyncStored, currentFileName: String?, versionCode: Int, versionName: String, sourceRevision: String): SyncStored {
        val generation = stored.destinationGeneration ?: return stored
        if (stored.pending != null || !dir.isDirectory) return stored
        val files = mutableListOf<File>()
        Files.newDirectoryStream(dir.toPath()).use { paths ->
            var entries = 0
            for (path in paths) {
                currentCoroutineContext().ensureActive()
                check(++entries <= 256)
                if (matchesDiagnosticCaptureName(path.fileName.toString(), generation)) {
                    check(files.size < 128)
                    files += path.toFile()
                }
            }
        }
        val identities = mutableListOf<LogIdentity>()
        val segments = mutableListOf<LocalLogSegment>()
        for (file in files) {
            currentCoroutineContext().ensureActive()
            val stat = Os.lstat(file.absolutePath)
            check(OsConstants.S_ISREG(stat.st_mode))
            if (stat.st_size == 0L) continue
            val prior = stored.identities.firstOrNull { it.id.name == file.name }
            val candidate = prior?.takeIf { it.device == stat.st_dev && it.inode == stat.st_ino &&
                stat.st_size >= it.lastLength && it.anchorBytes in 1..256 }
            val anchorSize = candidate?.anchorBytes ?: minOf(stat.st_size, 256).toInt()
            val anchor = ByteArray(anchorSize)
            RandomAccessFile(file, "r").use { it.readFully(anchor) }
            val afterwards = Os.lstat(file.absolutePath)
            check(stat.st_dev == afterwards.st_dev && stat.st_ino == afterwards.st_ino && afterwards.st_size >= stat.st_size)
            val anchorHash = MessageDigest.getInstance("SHA-256").digest(anchor)
                .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
            val stable = candidate?.takeIf { it.anchorHash == anchorHash }
            val id = stable?.id ?: LocalLogSegmentId(file.name, UUID.randomUUID().toString().replace("-", ""))
            identities += LogIdentity(id, stat.st_dev, stat.st_ino, anchorSize, anchorHash, stat.st_size)
            segments += LocalLogSegment(id, stat.st_size, sealed = false)
        }
        val latest = segments.maxWithOrNull(compareBy({ it.id.day }, { it.id.part }))?.id
        val snapshot = segments.map { it.copy(sealed = it.id != latest && it.id.name != currentFileName) }
        val selection = selectLogSegment(stored.cursor, snapshot) ?: return stored.copy(identities = identities)
        val file = File(dir, selection.segment.id.name)
        val expected = identities.first { it.id == selection.segment.id }
        val before = Os.lstat(file.absolutePath)
        check(before.st_dev == expected.device && before.st_ino == expected.inode &&
            before.st_size >= selection.segment.length)
        val plan = java.io.FileInputStream(file).use { input ->
            input.channel.position(selection.cursor.offset)
            planDiagnosticChunk(selection.segment, selection.cursor, input)
        }
        val after = Os.lstat(file.absolutePath)
        check(after.st_dev == expected.device && after.st_ino == expected.inode && after.st_size >= selection.segment.length)
        val gaps = if (selection.gap && stored.gaps < Int.MAX_VALUE) stored.gaps + 1 else stored.gaps
        return if (plan.chunk == null) stored.copy(cursor = plan.next, identities = identities, gaps = gaps)
        else stored.copy(cursor = selection.cursor, identities = identities, pending = SyncPending(plan, generation, versionCode, versionName, sourceRevision), gaps = gaps)
    }
}
