package com.magicpro97.za002launcher.domain.update

import java.io.InputStream

internal const val UPDATE_DIRECTORY_MAX_ROWS = 128

internal const val UPDATE_DOCUMENT_ID_MAX_BYTES = 4096
internal const val UPDATE_PROBE_MARKER_NAME = "za002-read-probe-v1.txt"
private val UPDATE_PROBE_MARKER_BYTES = "ZA002_READ_PROBE_V1\n".toByteArray(Charsets.US_ASCII)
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
        UPDATE_MANIFEST_NAME, UPDATE_PROBE_MARKER_NAME -> row.mimeType == "text/plain" || row.mimeType == "application/octet-stream"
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
private fun validDirectoryName(name: String, capabilityOnly: Boolean): Boolean =
    validUpdateObjectName(name) || (capabilityOnly && name == UPDATE_PROBE_MARKER_NAME)

internal class UpdateDirectoryCollector(private val capabilityOnly: Boolean = false) {
    private var count = 0
    private var failure: UpdateDirectorySnapshot? = null
    private val rows = ArrayList<UpdateDirectoryRow>()
    fun add(name: String?, readCandidate: () -> UpdateDirectoryRow): Boolean {
        if (failure != null) return false
        if (++count > UPDATE_DIRECTORY_MAX_ROWS) {
            failure = UpdateDirectorySnapshot.Unavailable
            return false
        }
        if (name == null || !validDirectoryName(name, capabilityOnly)) return true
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

internal enum class UpdateSourceCapability { NOT_CHECKED, LISTING_AVAILABLE, CONTENT_READ_CONFIRMED, CONTENT_UNVERIFIED, INCOMPLETE, UNAVAILABLE }

/** Fixed categorical diagnostic only. Source listing capability never implies trusted bytes/READY. */
internal data class UpdateCapabilityObservation(val sdk: Int, val pickerAvailable: Boolean,
    val installerPermission: Boolean, val installerComponent: Boolean, val networkAvailable: Boolean,
    val source: UpdateSourceCapability) {
    private fun capability(value: Boolean) = if (value) "AVAILABLE" else "UNAVAILABLE"
    fun marker(): String = "updaterCapability sdk=$sdk picker=${capability(pickerAvailable)}" +
        " installerPermission=${capability(installerPermission)} installerComponent=${capability(installerComponent)}" +
        " network=${capability(networkAvailable)} source=${source.name}"
}

/** One complete bounded listing per check; no requery or loading-triggered retry. */
internal class SnapshotUpdateSource(
    readDirectory: () -> UpdateDirectorySnapshot,
    private val openDocument: (String) -> InputStream?,
    private val allowed: () -> Boolean,
    private val capabilityOnly: Boolean = false,
) : UpdateSource {
    private val snapshot: UpdateDirectorySnapshot by lazy(LazyThreadSafetyMode.NONE) {
        try { if (allowed()) readDirectory() else UpdateDirectorySnapshot.Unavailable }
        catch (_: Exception) { UpdateDirectorySnapshot.Unavailable }
    }
    private val documents: Map<String, String>? by lazy(LazyThreadSafetyMode.NONE) {
        when (val observed = snapshot) {
            UpdateDirectorySnapshot.Loading, UpdateDirectorySnapshot.Unavailable -> null
            is UpdateDirectorySnapshot.Complete -> index(observed.rows)
        }
    }

    private val probeOutcome: UpdateSourceCapability by lazy(LazyThreadSafetyMode.NONE) {
        when (snapshot) {
            UpdateDirectorySnapshot.Loading -> UpdateSourceCapability.INCOMPLETE
            UpdateDirectorySnapshot.Unavailable -> UpdateSourceCapability.UNAVAILABLE
            is UpdateDirectorySnapshot.Complete -> {
                val index = documents
                if (index == null || !allowed()) UpdateSourceCapability.UNAVAILABLE
                else {
                    val marker = if (capabilityOnly) index[UPDATE_PROBE_MARKER_NAME] else null
                    when {
                        marker == null -> UpdateSourceCapability.LISTING_AVAILABLE
                        markerMatches(marker) -> UpdateSourceCapability.CONTENT_READ_CONFIRMED
                        else -> UpdateSourceCapability.CONTENT_UNVERIFIED
                    }
                }
            }
        }
    }

    /** One optional inert marker only, exact 20 ASCII bytes + EOF (at most 21 bytes read). */
    private fun markerMatches(id: String): Boolean = try {
        if (!allowed()) false else openDocument(id)?.use { input ->
            UPDATE_PROBE_MARKER_BYTES.all { expected ->
                allowed() && input.read() == (expected.toInt() and 0xff)
            } && allowed() && input.read() == -1 && allowed()
        } == true
    } catch (_: Exception) { false }

    /** Never requery or retry marker; never treats listing/read success as trusted READY. */
    fun probe(): UpdateSourceCapability =
        if (allowed()) probeOutcome.takeIf { allowed() } ?: UpdateSourceCapability.UNAVAILABLE
        else UpdateSourceCapability.UNAVAILABLE

    private fun index(rows: List<UpdateDirectoryRow>): Map<String, String>? {
        if (rows.size > UPDATE_DIRECTORY_MAX_ROWS) return null
        val result = LinkedHashMap<String, String>()
        for (row in rows) {
            if (!allowed()) return null
            val name = row.name ?: continue
            if (!validDirectoryName(name, capabilityOnly)) continue
            if (!validCandidateMetadata(row, name)) return null
            val id = row.documentId ?: return null
            if (id in result.values || result.put(name, id) != null) return null
        }
        return result
    }

    override fun open(name: String): InputStream? {
        if (capabilityOnly || !allowed() || !validUpdateObjectName(name)) return null
        val id = documents?.get(name) ?: return null
        return if (allowed()) openDocument(id) else null
    }
}
