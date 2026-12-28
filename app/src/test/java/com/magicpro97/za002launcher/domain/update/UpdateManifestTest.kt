package com.magicpro97.za002launcher.domain.update

import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature

class UpdateManifestTest {
    private val fixture = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val digest = "a".repeat(64)
    private val signer = "b".repeat(64)
    private fun body(version: Long = 402, sequence: Long = 12, expiry: Long = 2000, objectName: String = "za002-update-$digest.apk") =
        ("schema=1\nchannel=stable\npackage=com.magicpro97.za002launcher\nversionCode=$version\nreleaseSequence=$sequence\n" +
            "versionName=0.2.1\nminSdk=29\ntargetSdk=31\nabi=arm64-v8a\nsize=1024\nsha256=$digest\n" +
            "signerSha256=$signer\nrevision=${"c".repeat(40)}\nsourceTree=${"d".repeat(40)}\nciRun=12345\napkVerification=apksigner-api29\n" +
            "expiresAt=$expiry\nobject=$objectName\n").toByteArray(Charsets.US_ASCII)
    private fun sign(bytes: ByteArray) = Signature.getInstance("SHA256withECDSA").run {
        initSign(fixture.private); update(bytes); sign()
    }
    private fun verify(bytes: ByteArray, sig: ByteArray = sign(bytes), installed: Long = 401, sequence: Long = 11,
        installedSigner: String = signer) = verifyUpdateManifest(bytes, sig, fixture.public, installed, sequence, installedSigner, 1000)

    @Test fun onlySignedStrictlyMonotonicStableManifestIsAccepted() {
        val bytes = body()
        assertEquals(402L, verify(bytes)?.versionCode)
        assertNull(verify(bytes, installed = 402))
        assertNull(verify(bytes, sequence = 12))
        assertNull(verify(bytes, installedSigner = "e".repeat(64)))
        assertNull(verify(body(expiry = 999)))
        assertNull(verify(body(objectName = "https://other.invalid/file.apk")))
        assertNull(verify(body().decodeToString().replace("channel=stable", "channel=test").toByteArray()))
        assertNull(verify(bytes + "extra=x\n".toByteArray()))
        assertNull(verify(bytes, sig = sign(body(version = 403))))
        assertNull(verifyUpdateManifest(bytes, sign(bytes), null, 401, 11, signer, 1000))
    }
}
