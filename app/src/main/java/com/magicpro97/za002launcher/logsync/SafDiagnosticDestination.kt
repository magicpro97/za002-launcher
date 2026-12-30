package com.magicpro97.za002launcher.logsync

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.magicpro97.za002launcher.domain.logsync.DiagnosticChunk
import com.magicpro97.za002launcher.domain.logsync.DiagnosticReceipt
import com.magicpro97.za002launcher.domain.logsync.diagnosticPackageBytes
import com.magicpro97.za002launcher.domain.logsync.canAcquireDiagnosticGrant
import com.magicpro97.za002launcher.domain.logsync.diagnosticModesToRelease
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** Public SAF only. All methods are called on the existing IO owner. No dummy/probe writes. */
internal enum class PersistGrantStatus { ACQUIRED, UNAVAILABLE, OWNED_PARTIAL }
internal data class PersistGrant(val status: PersistGrantStatus, val ownedModes: Int = 0)
internal val DIAGNOSTIC_GRANT_MODES = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

internal class SafDiagnosticDestination(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    fun persist(uri: Uri, returnedFlags: Int, authorizedNow: () -> Boolean): PersistGrant {
        val required = DIAGNOSTIC_GRANT_MODES
        if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri) ||
            returnedFlags and required != required ||
            returnedFlags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0) return PersistGrant(PersistGrantStatus.UNAVAILABLE)
        // Do not acquire/revoke a grant already owned by another app feature.
        val existing = try { resolver.persistedUriPermissions.any { it.uri == uri } }
        catch (_: RuntimeException) { return PersistGrant(PersistGrantStatus.UNAVAILABLE) }
        if (!canAcquireDiagnosticGrant(if (existing) required else 0, returnedFlags,
                returnedFlags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) || !authorizedNow()) return PersistGrant(PersistGrantStatus.UNAVAILABLE)
        try { resolver.takePersistableUriPermission(uri, required) }
        catch (_: SecurityException) { /* Check whether the attempt nevertheless left a grant. */ }
        catch (_: RuntimeException) { /* Check whether the attempt nevertheless left a grant. */ }
        if (hasGrant(uri)) return PersistGrant(PersistGrantStatus.ACQUIRED, required)
        val modes = heldModes(uri) ?: required
        return if (releaseOwned(uri, modes, authorizedNow)) PersistGrant(PersistGrantStatus.UNAVAILABLE)
            else PersistGrant(PersistGrantStatus.OWNED_PARTIAL, modes)
    }

    fun hasGrant(uri: Uri): Boolean = try {
        uri.scheme == "content" && DocumentsContract.isTreeUri(uri) &&
            resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }
    } catch (_: RuntimeException) { false }

    fun heldModes(uri: Uri): Int? = try {
        val held = resolver.persistedUriPermissions.firstOrNull { it.uri == uri }
        (if (held?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (held?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    } catch (_: RuntimeException) { null }

    fun releaseOwned(uri: Uri, ownedModes: Int, authorizedNow: () -> Boolean): Boolean {
        return try {
            val held = heldModes(uri) ?: return false
            val flags = diagnosticModesToRelease(held, ownedModes)
            if (flags != 0) {
                if (!authorizedNow()) return false
                resolver.releasePersistableUriPermission(uri, flags)
            }
            val remaining = heldModes(uri) ?: return false
            remaining and ownedModes == 0
        } catch (_: SecurityException) { false }
        catch (_: RuntimeException) { false }
    }

    private fun root(uri: Uri) = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))

    fun writable(uri: Uri, signal: CancellationSignal? = null): Boolean {
        if (!hasGrant(uri)) return false
        return try {
            resolver.query(root(uri), arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_FLAGS), null, null, null, signal)?.use {
                it.moveToFirst() && it.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR &&
                    it.getInt(1) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE != 0
            } == true
        } catch (_: SecurityException) { false }
        catch (_: RuntimeException) { false }
    }

    /** Refuse large/unreadable/ambiguous folder listings, never overwrite or delete existing files. */
    private fun nameAvailable(tree: Uri, name: String, signal: CancellationSignal, guard: () -> Boolean): Boolean {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null, signal)?.use {
            var count = 0
            while (it.moveToNext()) {
                if (++count > 256 || !guard() || it.getString(0) == name) return@use false
            }
            true
        } == true
    }

    suspend fun writeNew(tree: Uri, chunk: DiagnosticChunk, versionCode: Int, versionName: String, sourceRevision: String, signal: CancellationSignal, guard: () -> Boolean): DiagnosticReceipt? {
        val jobContext = currentCoroutineContext()
        val name = "za002-diagnostic-v1-${chunk.id}.jsonl"
        val bytes = diagnosticPackageBytes(chunk, versionCode, versionName, sourceRevision) ?: return null
        val expectedPackageHash = MessageDigest.getInstance("SHA-256").digest(bytes)
        if (bytes.isEmpty() || bytes.size > 256 * 1024 || !guard() || !writable(tree, signal)) return null
        if (!guard() || !nameAvailable(tree, name, signal, { jobContext.isActive }) || !hasGrant(tree) || !guard()) return null
        val newDoc = DocumentsContract.createDocument(resolver, root(tree), "application/x-ndjson", name) ?: return null
        // A provider may alter names or implement caching. Never write to a renamed/colliding document.
        if (!hasGrant(tree) || !guard()) return null
        val actualName = resolver.query(newDoc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null, signal)?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (actualName != name || !hasGrant(tree) || !guard()) return null
        val output = resolver.openFileDescriptor(newDoc, "w", signal)?.let { ParcelFileDescriptor.AutoCloseOutputStream(it) } ?: return null
        output.use {
            var offset = 0
            while (offset < bytes.size) {
                if (!hasGrant(tree) || !guard()) return null
                val size = minOf(16 * 1024, bytes.size - offset)
                it.write(bytes, offset, size)
                offset += size
            }
        }
        if (!hasGrant(tree) || !guard()) return null
        // Readback verifies provider-accepted bytes, never independent cloud arrival.
        val digest = MessageDigest.getInstance("SHA-256")
        val scratch = ByteArray(16 * 1024)
        val input = resolver.openFileDescriptor(newDoc, "r", signal)?.let { ParcelFileDescriptor.AutoCloseInputStream(it) } ?: return null
        var total = 0
        input.use {
            while (true) {
                if (!hasGrant(tree) || !guard()) return null
                val n = it.read(scratch, 0, minOf(scratch.size, bytes.size - total + 1))
                if (n < 0) break
                if (n == 0 || total + n > bytes.size) return null
                digest.update(scratch, 0, n)
                total += n
            }
        }
        return if (total == bytes.size && digest.digest().contentEquals(expectedPackageHash) && guard())
            DiagnosticReceipt(chunk.id, chunk.payloadSha256) else null
    }
}
