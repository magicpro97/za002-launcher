package com.magicpro97.za002launcher.domain.update

import java.io.InputStream
import java.io.OutputStream

/** Actual PackageManager snapshot; base path is local-only, never exported/logged. */
internal data class InstalledUpdateIdentity(
    val versionCode: Long,
    val signerSha256: String,
    val basePath: String,
    val singleBaseApk: Boolean,
)

/** Identity equality alone is never exact content proof. Read only the actual installed single base. */
internal fun verifyInstalledCandidateBytes(
    candidate: VerifiedUpdateManifest,
    before: InstalledUpdateIdentity,
    installedNow: () -> InstalledUpdateIdentity?,
    openBase: (String) -> InputStream?,
    allowed: () -> Boolean,
): Boolean {
    if (!allowed() || !before.singleBaseApk || before.basePath.isBlank() ||
        before.versionCode != candidate.versionCode || before.signerSha256 != candidate.signerSha256 ||
        candidate.bytes !in 1..UPDATE_APK_MAX_BYTES) return false
    return try {
        if (installedNow() != before || !allowed()) return false
        val stream = openBase(before.basePath) ?: return false
        val matches = stream.use { input ->
            copyVerifiedUpdate(input, object : OutputStream() {
                override fun write(b: Int) {}
                override fun write(b: ByteArray, off: Int, len: Int) {}
            }, candidate.bytes, candidate.sha256, allowed, {})
        }
        matches && allowed() && installedNow() == before && allowed()
    } catch (_: Exception) { false }
}
