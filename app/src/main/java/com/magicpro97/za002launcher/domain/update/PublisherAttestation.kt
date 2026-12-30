package com.magicpro97.za002launcher.domain.update

import java.io.File
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.KeyFactory
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

// DER id-ecPublicKey + prime256v1 OIDs, canonical uncompressed point BIT STRING.
// No PEM, private PKCS#8, arbitrary algorithm/curve, whitespace or alternative encoding.
private val p256SpkiPrefix = byteArrayOf(0x30,0x59,0x30,0x13,0x06,0x07,0x2a,0x86.toByte(),
    0x48,0xce.toByte(),0x3d,0x02,0x01,0x06,0x08,0x2a,0x86.toByte(),0x48,0xce.toByte(),0x3d,
    0x03,0x01,0x07,0x03,0x42,0x00,0x04)

internal fun parsePublisherPublicKey(encoded: String): PublicKey? {
    if (!Regex("[A-Za-z0-9+/]{122}==").matches(encoded)) return null
    return try {
        val der = Base64.getDecoder().decode(encoded)
        if (der.size != 91 || !der.copyOfRange(0, p256SpkiPrefix.size).contentEquals(p256SpkiPrefix) ||
            Base64.getEncoder().encodeToString(der) != encoded) return null
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der)) as? ECPublicKey ?: return null
        if (!key.encoded.contentEquals(der)) return null
        val curve = key.params.curve
        val field = curve.field as? ECFieldFp ?: return null
        val x = key.w.affineX ?: return null
        val y = key.w.affineY ?: return null
        val prime = field.p
        if (x.signum() < 0 || y.signum() < 0 || x >= prime || y >= prime ||
            y.multiply(y).mod(prime) != x.multiply(x).multiply(x).add(curve.a.multiply(x)).add(curve.b).mod(prime)) return null
        key
    } catch (_: Exception) { null }
}

internal fun updatePathAttributes(file: File): BasicFileAttributes? = try {
    Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
} catch (_: NoSuchFileException) { null }

internal fun sameUpdateFile(a: BasicFileAttributes, b: BasicFileAttributes?, afterRename: Boolean = false): Boolean =
    b != null && a.isRegularFile && b.isRegularFile && a.size() == b.size() &&
        a.fileKey() == b.fileKey() && a.lastModifiedTime() == b.lastModifiedTime() &&
        (afterRename || a.creationTime() == b.creationTime())

internal fun knownUpdateDirectory(directory: File?): Boolean =
    directory != null && updatePathAttributes(directory)?.isDirectory == true

/** Independent publisher attestation verifier. Not an APK signature-scheme verifier on this device.
 * The authorized publisher signed a canonical apksigner-api29 assertion binding these exact bytes.
 * Actual platform metadata is a separate required corroboration; outer owner checks installed identity.
 */
internal class PublisherAttestationVerifier(private val trustedKey: PublicKey?,
    private val nowSeconds: () -> Long,
    private val corroborateArchive: (File, VerifiedUpdateManifest) -> Boolean,
) : FullUpdatePackageVerifier {
    override fun verify(file: File, manifest: VerifiedUpdateManifest, allowed: () -> Boolean): Boolean {
        if (!allowed() || trustedKey == null || manifest.signedMetadata.length > UPDATE_METADATA_MAX_BYTES ||
            manifest.signatureBase64.length > 344) return false
        return try {
            val signature = Base64.getDecoder().decode(manifest.signatureBase64)
            val metadata = manifest.signedMetadata.toByteArray(Charsets.US_ASCII)
            val verified = authenticateUpdateManifest(metadata, signature, trustedKey, nowSeconds())
            if (verified != manifest || !allowed() || !knownUpdateDirectory(file.parentFile) ||
                !knownUpdateDirectory(file.parentFile?.parentFile)) return false
            val before = updatePathAttributes(file) ?: return false
            if (!before.isRegularFile || before.size() != manifest.bytes) return false
            // Corroborate before hashing, then detect path/identity changes at the read boundary.
            if (!corroborateArchive(file, manifest) || !allowed() || !sameUpdateFile(before, updatePathAttributes(file))) return false
            FileChannel.open(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
                if (channel.size() != manifest.bytes || !sameUpdateFile(before, updatePathAttributes(file))) return false
                val exact = copyVerifiedUpdate(Channels.newInputStream(channel), object : java.io.OutputStream() {
                    override fun write(b: Int) {}
                    override fun write(b: ByteArray, off: Int, len: Int) {}
                }, manifest.bytes, manifest.sha256, allowed, {})
                exact && channel.size() == manifest.bytes && sameUpdateFile(before, updatePathAttributes(file)) &&
                    knownUpdateDirectory(file.parentFile) && knownUpdateDirectory(file.parentFile?.parentFile) &&
                    updateManifestFresh(manifest, nowSeconds()) && allowed()
            }
        } catch (_: Exception) { false }
    }
}
