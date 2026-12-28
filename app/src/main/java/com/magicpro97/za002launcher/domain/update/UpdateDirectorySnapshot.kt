package com.magicpro97.za002launcher.domain.update

import java.io.InputStream

internal const val UPDATE_DIRECTORY_MAX_ROWS = 128

internal const val UPDATE_DOCUMENT_ID_MAX_BYTES = 4096
internal enum class UpdateDocumentStatus { Ordinary, Partial, Unavailable }

internal fun classifyUpdateDocumentFlags(flags: Long?, virtualMask: Long, partialMask: Long): UpdateDocumentStatus = when {
    flags == null || flags !in 0L..Int.MAX_VALUE.toLong() -> UpdateDocumentStatus.Unavailable
    (flags and virtualMask) != 0L -> UpdateDocumentStatus.Unavailable
    (flags and partialMask) != 0L -> UpdateDocumentStatus.Partial
    else -> UpdateDocumentStatus.Ordinary
}

internal data class UpdateDirectoryRow(val name: String?, val documentId: String?,
    val mimeType: String?, val status: UpdateDocumentStatus)

private fun validCandidateMetadata(row: UpdateDirectoryRow, name: String): Boolean {
    val id = row.documentId ?: return false
    if (id.length > UPDATE_DOCUMENT_ID_MAX_BYTES || id.isBlank() ||
        id.toByteArray(Charsets.UTF_8).size > UPDATE_DOCUMENT_ID_MAX_BYTES) return false
    // Provider MIME is a conservative eligibility hint; signed bytes still decide authenticity.
    return row.status == UpdateDocumentStatus.Ordinary && when (name) {
        UPDATE_MANIFEST_NAME -> row.mimeType == "text/plain" || row.mimeType == "application/octet-stream"
        UPDATE_SIGNATURE_NAME -> row.mimeType == "application/octet-stream"
        else -> row.mimeType == "application/vnd.android.package-archive" || row.mimeType == "application/octet-stream"
    }
}

internal sealed interface UpdateDirectorySnapshot {
    data class Complete(val rows: List<UpdateDirectoryRow>) : UpdateDirectorySnapshot
    /** Loading is not evidence of absence or uniqueness. */
    data object Loading : UpdateDirectorySnapshot
    data object Unavailable : UpdateDirectorySnapshot
}

/** null means the provider reported no incompleteness; incomplete/error is never absence. */
internal fun incompleteUpdateDirectory(loadingPresent: Boolean, loadingValue: Any?,
    errorPresent: Boolean, infoPresent: Boolean): UpdateDirectorySnapshot? = when {
    loadingPresent && loadingValue == true -> UpdateDirectorySnapshot.Loading
    loadingPresent && loadingValue != false -> UpdateDirectorySnapshot.Unavailable
    errorPresent || infoPresent -> UpdateDirectorySnapshot.Unavailable
    else -> null
}

private val UPDATE_APK_NAME = Regex("za002-update-[a-f0-9]{64}\\.apk")
internal fun validUpdateObjectName(name: String): Boolean =
    name == UPDATE_MANIFEST_NAME || name == UPDATE_SIGNATURE_NAME ||
        (name.length == 81 && UPDATE_APK_NAME.matches(name))

/** Count all entries, but request/retain metadata only for the fixed bounded candidate names. */
internal class UpdateDirectoryCollector {
    private var count = 0
    private var failure: UpdateDirectorySnapshot? = null
    private val rows = ArrayList<UpdateDirectoryRow>()
    fun add(name: String?, readCandidate: () -> UpdateDirectoryRow): Boolean {
        if (failure != null) return false
        if (++count > UPDATE_DIRECTORY_MAX_ROWS) {
            failure = UpdateDirectorySnapshot.Unavailable
            return false
        }
        if (name == null || !validUpdateObjectName(name)) return true
        val row = readCandidate()
        failure = when {
            row.name != name -> UpdateDirectorySnapshot.Unavailable
            row.status == UpdateDocumentStatus.Partial -> UpdateDirectorySnapshot.Loading
            !validCandidateMetadata(row, name) -> UpdateDirectorySnapshot.Unavailable
            else -> null
        }
        if (failure != null) return false
        rows.add(row)
        return true
    }

    fun snapshot(): UpdateDirectorySnapshot = failure ?: UpdateDirectorySnapshot.Complete(rows)
}

/** One complete bounded listing per check; no requery or loading-triggered retry. */
internal class SnapshotUpdateSource(
    readDirectory: () -> UpdateDirectorySnapshot,
    private val openDocument: (String) -> InputStream?,
    private val allowed: () -> Boolean,
) : UpdateSource {
    private val documents: Map<String, String>? by lazy(LazyThreadSafetyMode.NONE) {
        try {
            if (!allowed()) null else when (val snapshot = readDirectory()) {
                UpdateDirectorySnapshot.Loading, UpdateDirectorySnapshot.Unavailable -> null
                is UpdateDirectorySnapshot.Complete -> index(snapshot.rows)
            }
        } catch (_: Exception) { null }
    }

    private fun index(rows: List<UpdateDirectoryRow>): Map<String, String>? {
        if (rows.size > UPDATE_DIRECTORY_MAX_ROWS) return null
        val result = LinkedHashMap<String, String>()
        for (row in rows) {
            if (!allowed()) return null
            val name = row.name ?: continue
            if (!validUpdateObjectName(name)) continue
            if (!validCandidateMetadata(row, name)) return null
            val id = row.documentId ?: return null
            if (id in result.values || result.put(name, id) != null) return null
        }
        return result
    }

    override fun open(name: String): InputStream? {
        if (!allowed() || !validUpdateObjectName(name)) return null
        val id = documents?.get(name) ?: return null
        return if (allowed()) openDocument(id) else null
    }
}
