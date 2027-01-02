package com.magicpro97.za002launcher.domain.update

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.channels.FileChannel
import java.nio.channels.Channels
import java.security.PublicKey

internal const val UPDATE_MANIFEST_NAME = "za002-stable-manifest-v1.txt"
internal const val UPDATE_SIGNATURE_NAME = "za002-stable-manifest-v1.sig"

internal fun interface UpdateSource { fun open(name: String): InputStream? }

/** Independent whole-APK evidence boundary. Archive metadata alone does not satisfy it. */
internal fun interface FullUpdatePackageVerifier {
    fun verify(file: File, manifest: VerifiedUpdateManifest, allowed: () -> Boolean): Boolean
}
internal val unavailableUpdateVerifier = FullUpdatePackageVerifier { _, _, _ -> false }

/** One updater-owned staging directory; never touches installed APK, user files or remote source. */
internal class UpdateStage(private val directory: File, private val syncDirectory: (File) -> Unit) {
    private val partial = File(directory, "partial.apk")
    private val ready = File(directory, "ready.apk")

    private fun validDirectory(): Boolean = knownUpdateDirectory(directory.parentFile) && knownUpdateDirectory(directory)

    private fun removeRegular(file: File): Boolean {
        if (!validDirectory()) return false
        val info = updatePathAttributes(file) ?: return true
        return info.isRegularFile && Files.deleteIfExists(file.toPath())
    }

    fun clear(): Boolean = try {
        if (!knownUpdateDirectory(directory.parentFile)) false
        else if (updatePathAttributes(directory) == null) true
        else if (!validDirectory() || listOf(partial, ready).any { updatePathAttributes(it)?.isRegularFile == false }) false
        else removeRegular(partial) && removeRegular(ready)
    } catch (_: Exception) { false }

    fun readyFile(): File? = try {
        ready.takeIf { validDirectory() && updatePathAttributes(it)?.isRegularFile == true }
    } catch (_: Exception) { null }

    fun stage(
        source: UpdateSource, manifest: VerifiedUpdateManifest, allowed: () -> Boolean,
        verify: FullUpdatePackageVerifier, progress: (Int) -> Unit,
        nowSeconds: () -> Long,
        onReadInterrupted: () -> Unit = {},
    ): UpdateTransferResult {
        if (!allowed()) {
            onReadInterrupted()
            return UpdateTransferResult.TRANSIENT
        }
        try {
            if (!knownUpdateDirectory(directory.parentFile)) return UpdateTransferResult.TRANSIENT
            if (updatePathAttributes(directory) == null) {
                Files.createDirectory(directory.toPath())
                directory.parentFile?.let(syncDirectory)
            }
            if (!validDirectory() || !clear()) return UpdateTransferResult.TRANSIENT
        } catch (_: Exception) { return UpdateTransferResult.TRANSIENT }
        var verified = false
        try {
            val stream = source.open(manifest.objectName) ?: run {
                onReadInterrupted()
                return UpdateTransferResult.TRANSIENT
            }
            val result = stream.use { input ->
                FileChannel.open(partial.toPath(), StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
                    val output = Channels.newOutputStream(channel)
                    val outcome = copyUpdateResult(input, output, manifest.bytes, manifest.sha256, allowed, progress, onReadInterrupted)
                    if (outcome == UpdateTransferResult.VERIFIED) { output.flush(); channel.force(true) }
                    outcome
                }
            }
            if (result != UpdateTransferResult.VERIFIED) return result
            if (!updateManifestFresh(manifest, nowSeconds())) return UpdateTransferResult.REJECTED
            if (!allowed()) return UpdateTransferResult.TRANSIENT
            val before = updatePathAttributes(partial) ?: return UpdateTransferResult.REJECTED
            if (!before.isRegularFile || before.size() != manifest.bytes || !validDirectory()) return UpdateTransferResult.REJECTED
            if (!verify.verify(partial, manifest, allowed))
                return if (allowed()) UpdateTransferResult.REJECTED else UpdateTransferResult.TRANSIENT
            if (!sameUpdateFile(before, updatePathAttributes(partial)) || !validDirectory() ||
                updatePathAttributes(ready) != null) return UpdateTransferResult.REJECTED
            if (!updateManifestFresh(manifest, nowSeconds())) return UpdateTransferResult.REJECTED
            if (!allowed()) return UpdateTransferResult.TRANSIENT
            Files.move(partial.toPath(), ready.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(directory)
            if (!updateManifestFresh(manifest, nowSeconds()) || !sameUpdateFile(before, updatePathAttributes(ready), afterRename = true) || !validDirectory()) return UpdateTransferResult.REJECTED
            if (!allowed()) return UpdateTransferResult.TRANSIENT
            verified = true
            return UpdateTransferResult.VERIFIED
        } catch (_: java.io.IOException) {
            return UpdateTransferResult.TRANSIENT
        } catch (_: Exception) {
            return if (!allowed()) UpdateTransferResult.TRANSIENT else UpdateTransferResult.REJECTED
        } finally {
            runCatching { removeRegular(partial) }
            if (!verified) runCatching { removeRegular(ready) }
        }
    }

}

/** Synchronous, owner must call from single bounded IO lane. Durable admission before opening source. */
internal fun runUpdateCheck(
    source: UpdateSource, stage: UpdateStage, trust: PublicKey?, installedVersion: Long,
    lastReleaseSequence: Long, installedSigner: String?, nowSeconds: Long, allowed: () -> Boolean,
    persistCheckAdmission: () -> Boolean, admitCandidate: (VerifiedUpdateManifest) -> Boolean,
    verifier: FullUpdatePackageVerifier, progress: (Int) -> Unit,
    now: () -> Long = { nowSeconds },
    onAttemptFinished: (VerifiedUpdateManifest, UpdateTransferResult) -> Unit = { _, _ -> },
    onReadInterrupted: () -> Unit = {},
): VerifiedUpdateManifest? {
    if (trust == null || installedSigner == null) return null
    if (!allowed()) {
        onReadInterrupted()
        return null
    }
    if (!persistCheckAdmission()) return null
    fun metadataObject(name: String, limit: Int): ByteArray? {
        val bytes = try { readUpdateObject(source, name, limit, allowed) } catch (_: Exception) { null }
        if (bytes == null) onReadInterrupted()
        return bytes
    }
    var completed = false
    try {
        val metadata = metadataObject(UPDATE_MANIFEST_NAME, UPDATE_METADATA_MAX_BYTES) ?: return null
        val signature = metadataObject(UPDATE_SIGNATURE_NAME, 256) ?: return null
        val manifest = verifyUpdateManifest(metadata, signature, trust, installedVersion, lastReleaseSequence,
            installedSigner, nowSeconds) ?: return null
        if (!allowed() || !admitCandidate(manifest)) {
            if (!allowed()) onReadInterrupted()
            return null
        }
        val outcome = stage.stage(source, manifest, allowed, verifier, progress, now, onReadInterrupted)
        onAttemptFinished(manifest, outcome)
        if (outcome != UpdateTransferResult.VERIFIED || !allowed() || !updateManifestFresh(manifest, now())) return null
        completed = true
        return manifest
    } catch (_: Exception) {
        return null
    } finally {
        if (!completed) stage.clear()
    }
}

private fun readUpdateObject(source: UpdateSource, name: String, limit: Int, allowed: () -> Boolean): ByteArray? {
    if (!allowed()) return null
    val input = source.open(name) ?: return null
    return input.use {
        val result = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(minOf(UPDATE_BUFFER_BYTES, limit + 1))
        while (true) {
            if (!allowed()) return null
            val count = input.read(buffer, 0, minOf(buffer.size, limit - result.size() + 1))
            if (count == -1) return result.toByteArray().takeIf { allowed() }
            if (count <= 0 || result.size() + count > limit) return null
            result.write(buffer, 0, count)
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }
}
