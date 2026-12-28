package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import com.magicpro97.za002launcher.domain.logsync.DiagnosticProvenance
import com.magicpro97.za002launcher.domain.logsync.encodeTrustedDiagnostic
import com.magicpro97.za002launcher.work.StorageQuota
import com.magicpro97.za002launcher.work.pruneFiles
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.nio.file.Files

private const val SEGMENT_BYTES = 256 * 1024L
private const val MAX_FILES = 16

internal data class DiagnosticCapture(val generation: String, val producer: DiagnosticProvenance) {
    init { require(Regex("[a-f0-9]{32}").matches(generation)) }
}

/** AppLog's existing IO owner calls this only for explicitly typed trusted events. */
internal class DiagnosticJournal(private val dir: File) {
    @Volatile var currentFileName: String? = null
        private set

    fun append(capture: DiagnosticCapture, marker: DiagnosticMarker, at: Instant) {
        val record = encodeTrustedDiagnostic(marker, at, capture.producer) ?: return
        val bytes = (record + "\n").toByteArray(Charsets.US_ASCII)
        val day = DateTimeFormatter.BASIC_ISO_DATE.format(at.atZone(ZoneId.systemDefault()).toLocalDate())
        val stem = "diagnostic-${capture.generation}-$day"
        synchronized(StorageQuota.DIAGNOSTIC_SYNC) {
            dir.mkdirs()
            val files = boundedDiagnosticFiles(dir) ?: return
            val newest = files.mapNotNull {
                when {
                    it.name == "$stem.jsonl" -> 0
                    it.name.startsWith("$stem-") && it.extension == "jsonl" ->
                        it.nameWithoutExtension.removePrefix("$stem-").toIntOrNull()
                    else -> null
                }
            }.maxOrNull() ?: 0
            fun file(index: Int) = File(dir, if (index == 0) "$stem.jsonl" else "$stem-$index.jsonl")
            val current = file(newest)
            val target = if (current.length() + bytes.size > SEGMENT_BYTES) file(newest + 1) else current
            if (!StorageQuota.DIAGNOSTIC_SYNC.pruneFiles(dir, at.toEpochMilli(), bytes.size.toLong(),
                    target, maxEntries = if (target.exists()) MAX_FILES else MAX_FILES - 1).allowed) return
            if (!target.exists() && (boundedDiagnosticFiles(dir)?.size ?: MAX_FILES) >= MAX_FILES) return
            target.appendBytes(bytes)
            currentFileName = target.name
        }
    }
}

/** Unexpected private-directory entries fail closed before an unbounded directory materialization. */
private fun boundedDiagnosticFiles(dir: File): List<File>? {
    if (!dir.isDirectory) return emptyList()
    val result = ArrayList<File>(MAX_FILES)
    Files.newDirectoryStream(dir.toPath()).use { paths ->
        for (path in paths) {
            if (result.size >= MAX_FILES) return null
            result += path.toFile()
        }
    }
    return result
}

internal fun pruneDiagnosticJournal(dir: File) {
    synchronized(StorageQuota.DIAGNOSTIC_SYNC) {
        if (boundedDiagnosticFiles(dir) != null) StorageQuota.DIAGNOSTIC_SYNC.pruneFiles(dir, maxEntries = MAX_FILES)
    }
}
