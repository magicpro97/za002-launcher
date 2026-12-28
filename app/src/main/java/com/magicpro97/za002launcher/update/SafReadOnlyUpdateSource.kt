package com.magicpro97.za002launcher.update

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.magicpro97.za002launcher.domain.update.*
import java.io.InputStream

/** App-authorized selected tree only. No provider writes, credentials, network binding or arbitrary URL. */
internal class SafReadOnlyUpdateSource(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val signal: CancellationSignal,
    private val allowed: () -> Boolean,
    private val beforeOpen: () -> Boolean,
    private val capabilityOnly: Boolean = false,
) : UpdateSource {
    private fun hasReadGrant(): Boolean = try {
        tree.scheme == "content" && DocumentsContract.isTreeUri(tree) &&
            resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
    } catch (_: RuntimeException) { false }

    private val snapshot = SnapshotUpdateSource(::readDirectory, ::openDocument, allowed, capabilityOnly)

    override fun open(name: String): InputStream? = snapshot.open(name)

    fun probe(): UpdateSourceCapability = snapshot.probe()

    private fun readDirectory(): UpdateDirectorySnapshot {
        if (!allowed() || !beforeOpen() || !hasReadGrant()) return UpdateDirectorySnapshot.Unavailable
        return try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_FLAGS),
                null, null, null, signal)?.use { cursor ->
                incomplete(cursor)?.let { return it }
                val rows = UpdateDirectoryCollector(capabilityOnly)
                while (cursor.moveToNext()) {
                    if (!allowed()) return UpdateDirectorySnapshot.Unavailable
                    val name = cursor.getString(1)
                    if (!rows.add(name) {
                        UpdateDirectoryRow(name, stringColumn(cursor, 0), stringColumn(cursor, 2), documentStatus(cursor))
                    }) return rows.snapshot()
                }
                // A provider can expose incomplete cursor metadata even after iteration.
                incomplete(cursor) ?: if (allowed()) rows.snapshot() else UpdateDirectorySnapshot.Unavailable
            } ?: UpdateDirectorySnapshot.Unavailable
        } catch (_: RuntimeException) { UpdateDirectorySnapshot.Unavailable }
    }

    private fun stringColumn(cursor: Cursor, column: Int): String? =
        if (cursor.getType(column) == Cursor.FIELD_TYPE_STRING) cursor.getString(column) else null

    private fun documentStatus(cursor: Cursor): UpdateDocumentStatus = classifyUpdateDocumentFlags(
        if (cursor.getType(3) == Cursor.FIELD_TYPE_INTEGER) cursor.getLong(3) else null,
        DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT.toLong(),
        DocumentsContract.Document.FLAG_PARTIAL.toLong(),
    )

    private fun incomplete(cursor: Cursor): UpdateDirectorySnapshot? {
        val extras = cursor.extras
        // EXTRA_LOADING is optional; absent is the documented ordinary complete-result case.
        // A malformed/unknown value is not proof of completeness.
        return incompleteUpdateDirectory(
            extras.containsKey(DocumentsContract.EXTRA_LOADING),
            extras.get(DocumentsContract.EXTRA_LOADING),
            extras.containsKey(DocumentsContract.EXTRA_ERROR),
            extras.containsKey(DocumentsContract.EXTRA_INFO),
        )
    }

    private fun openDocument(id: String): InputStream? {
        if (!allowed() || !beforeOpen() || !hasReadGrant()) return null
        return try {
            val document = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            resolver.openFileDescriptor(document, "r", signal)?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }
        } catch (_: RuntimeException) { null }
        catch (_: java.io.IOException) { null }
    }
}
