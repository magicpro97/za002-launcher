package com.magicpro97.za002launcher.domain.update

import java.security.PublicKey
import java.security.Signature

internal const val UPDATE_METADATA_MAX_BYTES = 32 * 1024
internal const val UPDATE_APK_MAX_BYTES = 128L * 1024 * 1024

/** Values from an independently signed stable release record. Never an arbitrary URL or PR artifact. */
internal data class VerifiedUpdateManifest internal constructor(
    val versionCode: Long, val releaseSequence: Long, val versionName: String,
    val bytes: Long, val sha256: String, val signerSha256: String, val revision: String,
    val sourceTree: String, val ciRun: Long, val expiresAt: Long, val objectName: String,
    val signedMetadata: String, val signatureBase64: String,
)

/** Canonical ASCII, fixed field order, detached signature over exact bytes. Unknown trust means unavailable. */
internal fun verifyUpdateManifest(
    bytes: ByteArray, signature: ByteArray, trustedKey: PublicKey?,
    installedVersion: Long, acceptedReleaseSequence: Long, installedSignerSha256: String?,
    nowEpochSeconds: Long,
): VerifiedUpdateManifest? {
    if (installedVersion < 1 || acceptedReleaseSequence < 0 || installedSignerSha256 == null) return null
    return authenticateUpdateManifest(bytes, signature, trustedKey, nowEpochSeconds)?.takeIf {
        it.versionCode > installedVersion && it.releaseSequence > acceptedReleaseSequence &&
            it.signerSha256 == installedSignerSha256
    }
}

/** Publisher signature and canonical manifest only; installed identity and replay are a separate gate. */
internal fun authenticateUpdateManifest(bytes: ByteArray, signature: ByteArray, trustedKey: PublicKey?,
    nowEpochSeconds: Long): VerifiedUpdateManifest? {
    if (trustedKey == null || parsePublisherPublicKey(java.util.Base64.getEncoder().encodeToString(trustedKey.encoded ?: return null)) == null || nowEpochSeconds < 1 ||
        bytes.size !in 1..UPDATE_METADATA_MAX_BYTES || signature.size !in 1..256 ||
        bytes.any { it.toInt() !in 32..126 && it != 10.toByte() }) return null
    val validSignature = try {
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(trustedKey); update(bytes); verify(signature)
        }
    } catch (_: Exception) { false }
    if (!validSignature) return null
    val keys = listOf("schema", "channel", "package", "versionCode", "releaseSequence", "versionName",
        "minSdk", "targetSdk", "abi", "size", "sha256", "signerSha256", "revision", "sourceTree", "ciRun", "apkVerification", "expiresAt", "object")
    val lines = String(bytes, Charsets.US_ASCII).split('\n')
    if (lines.size != keys.size + 1 || lines.last().isNotEmpty()) return null
    val values = LinkedHashMap<String, String>()
    keys.forEachIndexed { index, key ->
        val prefix = "$key="
        val line = lines[index]
        if (!line.startsWith(prefix)) return null
        values[key] = line.removePrefix(prefix)
    }
    fun field(key: String) = values.getValue(key)
    fun number(key: String): Long? = field(key).takeIf { Regex("[1-9][0-9]{0,18}").matches(it) }?.toLongOrNull()
    fun hex(key: String, length: Int) = field(key).takeIf { Regex("[a-f0-9]{$length}").matches(it) }
    if (field("schema") != "1" || field("channel") != "stable" ||
        field("package") != "com.magicpro97.za002launcher" || field("minSdk") != "29" ||
        field("targetSdk") != "31" || field("abi") != "arm64-v8a" ||
        field("apkVerification") != "apksigner-api29") return null
    val version = number("versionCode")?.takeIf { it <= Int.MAX_VALUE } ?: return null
    val sequence = number("releaseSequence") ?: return null
    val name = field("versionName").takeIf { Regex("[0-9]{1,5}(?:\\.[0-9]{1,5}){1,3}").matches(it) } ?: return null
    val size = number("size")?.takeIf { it <= UPDATE_APK_MAX_BYTES } ?: return null
    val hash = hex("sha256", 64) ?: return null
    val signer = hex("signerSha256", 64) ?: return null
    val revision = hex("revision", 40) ?: return null
    val tree = hex("sourceTree", 40) ?: return null
    val run = number("ciRun") ?: return null
    val expiry = number("expiresAt")?.takeIf { it > nowEpochSeconds && it - nowEpochSeconds <= 30L * 24 * 3600 } ?: return null
    val objectName = field("object").takeIf { it == "za002-update-$hash.apk" } ?: return null
    return VerifiedUpdateManifest(version, sequence, name, size, hash, signer, revision, tree, run, expiry, objectName,
        String(bytes, Charsets.US_ASCII), java.util.Base64.getEncoder().encodeToString(signature))
}

internal fun updateManifestFresh(manifest: VerifiedUpdateManifest, nowEpochSeconds: Long): Boolean =
    nowEpochSeconds > 0 && manifest.expiresAt > nowEpochSeconds &&
        manifest.expiresAt - nowEpochSeconds <= 30L * 24 * 3600
