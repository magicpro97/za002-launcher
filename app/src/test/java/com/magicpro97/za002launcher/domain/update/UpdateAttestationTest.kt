package com.magicpro97.za002launcher.domain.update

import java.io.File
import com.magicpro97.za002launcher.BuildConfig
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateAttestationTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val apk = byteArrayOf(1, 2, 3, 4)
    private val digest = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val signer = "b".repeat(64)
    private val record = ("schema=1\nchannel=stable\npackage=com.magicpro97.za002launcher\nversionCode=402\nreleaseSequence=12\n" +
        "versionName=0.2.1\nminSdk=29\ntargetSdk=31\nabi=arm64-v8a\nsize=4\nsha256=$digest\n" +
        "signerSha256=$signer\nrevision=${"c".repeat(40)}\nsourceTree=${"d".repeat(40)}\nciRun=12345\napkVerification=apksigner-api29\n" +
        "expiresAt=2000\nobject=za002-update-$digest.apk\n").toByteArray(Charsets.US_ASCII)
    private val signature = Signature.getInstance("SHA256withECDSA").run {
        initSign(key.private); update(record); sign()
    }
    private val encoded = Base64.getEncoder().encodeToString(key.public.encoded)
    private fun manifest() = requireNotNull(verifyUpdateManifest(record, signature, key.public, 401, 11, signer, 1000))
    private fun file() = File(temp.newFolder(), "ready.apk").apply { writeBytes(apk) }

    @Test fun buildConfigCarriesTheOwnerApprovedPublicPin() {
        val parsed = requireNotNull(parsePublisherPublicKey(BuildConfig.UPDATE_PUBLISHER_PUBLIC_SPKI))
        assertEquals(91, parsed.encoded.size)
        val actual = MessageDigest.getInstance("SHA-256").digest(parsed.encoded).joinToString("") { "%02x".format(it) }
        assertEquals("1552fa100bc8dfbb00c28a76077de3eeda60318cccd8c7d754ae501faf742e1a", actual)
        assertEquals(BuildConfig.UPDATE_PUBLISHER_PUBLIC_SPKI, Base64.getEncoder().encodeToString(parsed.encoded))
    }

    @Test fun onlyCanonicalNamedP256PublicSpkiIsProvisioned() {
        assertArrayEquals(key.public.encoded, parsePublisherPublicKey(encoded)?.encoded)
        assertNull(parsePublisherPublicKey(""))
        assertNull(parsePublisherPublicKey(encoded + "\n"))
        assertNull(parsePublisherPublicKey(encoded.trimEnd('=')))
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp384r1")) }.generateKeyPair()
        assertNull(parsePublisherPublicKey(Base64.getEncoder().encodeToString(other.public.encoded)))
        assertNull(parsePublisherPublicKey(Base64.getEncoder().encodeToString(key.private.encoded)))
    }

    @Test fun verifiesExactSignedAttestationBytesAndCorroboratesPlatform() {
        val file = file()
        val m = manifest()
        val verifier = PublisherAttestationVerifier(parsePublisherPublicKey(encoded), { 1000L }) { _, _ -> true }
        assertTrue(verifier.verify(file, m, { true }))
        assertFalse(PublisherAttestationVerifier(null, { 1000L }) { _, _ -> true }.verify(file, m, { true }))
        assertFalse(PublisherAttestationVerifier(key.public, { 2000L }) { _, _ -> true }.verify(file, m, { true }))
        assertFalse(PublisherAttestationVerifier(key.public, { 1000L }) { _, _ -> false }.verify(file, m, { true }))
        assertFalse(verifier.verify(file, m.copy(ciRun = 9), { true }))
        assertFalse(verifier.verify(file, m.copy(signatureBase64 = encoded), { true }))
        assertFalse(verifier.verify(file, m, { false }))
        file.writeBytes(byteArrayOf(4, 3, 2, 1))
        assertFalse(verifier.verify(file, m, { true }))
    }

    @Test fun metadataMutationAndLinkedFileOrParentCannotVerify() {
        val file = file()
        val m = manifest()
        val mutating = PublisherAttestationVerifier(key.public, { 1000L }) { f, _ ->
            f.writeBytes(byteArrayOf(4,3,2,1)); true
        }
        assertFalse(mutating.verify(file, m, { true }))
        file.writeBytes(apk)
        val link = File(file.parentFile, "linked.apk")
        java.nio.file.Files.createSymbolicLink(link.toPath(), file.toPath())
        val verifier = PublisherAttestationVerifier(key.public, { 1000L }) { _, _ -> true }
        assertFalse(verifier.verify(link, m, { true }))
        val linkedParent = File(temp.root, "linked-parent")
        java.nio.file.Files.createSymbolicLink(linkedParent.toPath(), file.parentFile.toPath())
        assertFalse(verifier.verify(File(linkedParent, file.name), m, { true }))
        assertArrayEquals(apk, file.readBytes())
    }
    @Test fun stageRefusesAmbiguousPathsWithoutTouchingTarget() {
        val dir = temp.newFolder()
        val outside = temp.newFile().apply { writeText("unrelated") }
        val partial = File(dir, "partial.apk")
        java.nio.file.Files.createSymbolicLink(partial.toPath(), outside.toPath())
        val stage = UpdateStage(dir, {})
        var opens = 0
        val result = stage.stage(UpdateSource { opens++; apk.inputStream() }, manifest(), { true },
            { _, _, _ -> true }, {}, { 1000L })
        assertEquals(UpdateTransferResult.TRANSIENT, result)
        assertEquals(0, opens)
        assertEquals("unrelated", outside.readText())
        assertTrue(java.nio.file.Files.isSymbolicLink(partial.toPath()))
    }

    @Test fun boundedFileVerificationUsesFastGatePerChunkAndOneArchiveCheck() {
        val bytes = ByteArray(UPDATE_BUFFER_BYTES * 200) { it.toByte() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val updated = record.decodeToString().replace("size=4", "size=${bytes.size}")
            .replace(digest, hash).toByteArray(Charsets.US_ASCII)
        val signed = Signature.getInstance("SHA256withECDSA").run { initSign(key.private); update(updated); sign() }
        val manifest = requireNotNull(verifyUpdateManifest(updated, signed, key.public, 401, 11, signer, 1000))
        val file = file().apply { writeBytes(bytes) }
        var fastChecks = 0
        var archiveCalls = 0
        val verifier = PublisherAttestationVerifier(key.public, { 1000L }) { _, _ -> archiveCalls++; true }
        assertTrue(verifier.verify(file, manifest) { fastChecks++; true })
        assertTrue(fastChecks > 200)
        assertEquals(1, archiveCalls)
    }

}
