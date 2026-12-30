package com.magicpro97.za002launcher.domain.update

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.PublicKey

internal const val UPDATE_MANIFEST_NAME = "za002-stable-manifest-v1.txt"
internal const val UPDATE_SIGNATURE_NAME = "za002-stable-manifest-v1.sig"

internal fun interface UpdateSource { fun open(name: String): InputStream? }

/** Independent whole-APK evidence boundary. Archive metadata alone does not satisfy it. */
internal fun interface FullUpdatePackageVerifier {
    fun verify(file: File, manifest: VerifiedUpdateManifest): Boolean
}
internal val unavailableUpdateVerifier = FullUpdatePackageVerifier { _, _ -> false }

/** One updater-owned staging directory; never touches installed APK, user files or remote source. */
internal class UpdateStage(private val directory: File, private val syncDirectory: (File) -> Unit) {
    private val partial = File(directory, "partial.apk")
    private val ready = File(directory, "ready.apk")

    fun clear(): Boolean {
        partial.delete()
        ready.delete()
        return !partial.exists() && !ready.exists()
    }

    fun readyFile(): File? = ready.takeIf { it.isFile && !Files.isSymbolicLink(it.toPath()) }

    fun stage(
        source: UpdateSource, manifest: VerifiedUpdateManifest, allowed: () -> Boolean,
        verify: FullUpdatePackageVerifier, progress: (Int) -> Unit,
        nowSeconds: () -> Long,
    ): UpdateTransferResult {
        if (!allowed()) return UpdateTransferResult.TRANSIENT
        if (!directory.isDirectory) {
            if (!directory.mkdirs()) return UpdateTransferResult.TRANSIENT
            try { directory.parentFile?.let(syncDirectory) } catch (_: Exception) { return UpdateTransferResult.TRANSIENT }
        }
        if (!clear()) return UpdateTransferResult.TRANSIENT
        var verified = false
        try {
            val stream = source.open(manifest.objectName) ?: return UpdateTransferResult.TRANSIENT
            val result = stream.use { input ->
                partial.outputStream().use { output ->
                    val outcome = copyUpdateResult(input, output, manifest.bytes, manifest.sha256, allowed, progress)
                    if (outcome == UpdateTransferResult.VERIFIED) { output.flush(); output.fd.sync() }
                    outcome
                }
            }
            if (result != UpdateTransferResult.VERIFIED) return result
            if (!updateManifestFresh(manifest, nowSeconds())) return UpdateTransferResult.REJECTED
            if (!allowed()) return UpdateTransferResult.TRANSIENT
            if (!verify.verify(partial, manifest)) return UpdateTransferResult.REJECTED
            if (!updateManifestFresh(manifest, nowSeconds())) return UpdateTransferResult.REJECTED
            if (!allowed()) return UpdateTransferResult.TRANSIENT
            Files.move(partial.toPath(), ready.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(directory)
            if (!updateManifestFresh(manifest, nowSeconds()) || ready.length() != manifest.bytes) return UpdateTransferResult.REJECTED
            if (!allowed()) return UpdateTransferResult.TRANSIENT
            verified = true
            return UpdateTransferResult.VERIFIED
        } catch (_: java.io.IOException) {
            return UpdateTransferResult.TRANSIENT
        } catch (_: Exception) {
            return if (!allowed()) UpdateTransferResult.TRANSIENT else UpdateTransferResult.REJECTED
        } finally {
            partial.delete()
            if (!verified) ready.delete()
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
): VerifiedUpdateManifest? {
    if (trust == null || installedSigner == null || !allowed() || !persistCheckAdmission() || !allowed()) return null
    var completed = false
    try {
        val metadata = readUpdateObject(source, UPDATE_MANIFEST_NAME, UPDATE_METADATA_MAX_BYTES, allowed) ?: return null
        val signature = readUpdateObject(source, UPDATE_SIGNATURE_NAME, 256, allowed) ?: return null
        val manifest = verifyUpdateManifest(metadata, signature, trust, installedVersion, lastReleaseSequence,
            installedSigner, nowSeconds) ?: return null
        if (!allowed() || !admitCandidate(manifest)) return null
        val outcome = if (!allowed()) UpdateTransferResult.TRANSIENT
            else stage.stage(source, manifest, allowed, verifier, progress, now)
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

/** Re-read exact staged bytes with bounded buffer before any install admission. */
internal fun verifyReadyUpdateBytes(file: File, manifest: VerifiedUpdateManifest, allowed: () -> Boolean): Boolean {
    if (!allowed() || !file.isFile || file.length() != manifest.bytes || Files.isSymbolicLink(file.toPath())) return false
    return try {
        file.inputStream().use { input ->
            copyVerifiedUpdate(input, object : java.io.OutputStream() { override fun write(b: Int) {}
                override fun write(b: ByteArray, off: Int, len: Int) {} }, manifest.bytes, manifest.sha256, allowed, {})
        }
    } catch (_: Exception) { false }
}
