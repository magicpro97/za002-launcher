package com.magicpro97.za002launcher.update

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.magicpro97.za002launcher.domain.update.UPDATE_MANIFEST_NAME
import com.magicpro97.za002launcher.domain.update.UPDATE_SIGNATURE_NAME
import com.magicpro97.za002launcher.domain.update.UpdateSource
import java.io.InputStream

/** App-authorized selected tree only. No provider writes, credentials, network binding or arbitrary URL. */
internal class SafReadOnlyUpdateSource(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val signal: CancellationSignal,
    private val allowed: () -> Boolean,
    private val beforeOpen: () -> Boolean,
) : UpdateSource {
    private fun hasReadGrant(): Boolean = try {
        tree.scheme == "content" && DocumentsContract.isTreeUri(tree) &&
            resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
    } catch (_: RuntimeException) { false }

    override fun open(name: String): InputStream? {
        if (!allowed() || !beforeOpen() || !hasReadGrant() || !validName(name)) return null
        return try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            var candidate: Uri? = null
            var count = 0
            resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
                null, null, null, signal)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (++count > 128 || !allowed()) return null
                    if (cursor.getString(1) != name) continue
                    if (candidate != null || cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) return null
                    val id = cursor.getString(0) ?: return null
                    candidate = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                }
            } ?: return null
            val document = candidate ?: return null
            if (!allowed() || !beforeOpen() || !hasReadGrant()) return null
            resolver.openFileDescriptor(document, "r", signal)?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }
        } catch (_: RuntimeException) { null }
    }

    private fun validName(name: String) = name == UPDATE_MANIFEST_NAME || name == UPDATE_SIGNATURE_NAME ||
        Regex("za002-update-[a-f0-9]{64}\\.apk").matches(name)
}
