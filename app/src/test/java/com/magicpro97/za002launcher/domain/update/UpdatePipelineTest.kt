package com.magicpro97.za002launcher.domain.update

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class UpdatePipelineTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val apk = byteArrayOf(1,2,3)
    private val hash = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val signer = "b".repeat(64)
    private val record = ("schema=1\nchannel=stable\npackage=com.magicpro97.za002launcher\nversionCode=402\nreleaseSequence=12\n" +
        "versionName=0.2.1\nminSdk=29\ntargetSdk=31\nabi=arm64-v8a\nsize=3\nsha256=$hash\nsignerSha256=$signer\n" +
        "revision=${"c".repeat(40)}\nsourceTree=${"d".repeat(40)}\nciRun=12345\napkVerification=apksigner-api29\nexpiresAt=2000\nobject=za002-update-$hash.apk\n").toByteArray()
    private val sig = Signature.getInstance("SHA256withECDSA").run { initSign(key.private); update(record); sign() }

    @Test fun falseDurableAdmissionOrMissingTrustMakesZeroCalls() {
        var reads = 0
        val source = UpdateSource { reads++; ByteArrayInputStream(record) }
        val stage = UpdateStage(temp.newFolder(), {})
        assertNull(runUpdateCheck(source, stage, null, 401, 11, signer, 1000, {true}, {true}, {true}, {_,_->true}, {}))
        assertNull(runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000, {true}, {false}, {true}, {_,_->true}, {}))
        assertEquals(0, reads)
    }

    @Test fun attemptedArtifactCannotReplayAfterFailureOrRestart() {
        var durable = UpdateConsent(true, 1, false, "content://fixture/tree", true)
        var apkReads = 0
        val source = UpdateSource { name -> ByteArrayInputStream(when (name) {
            UPDATE_MANIFEST_NAME -> record
            UPDATE_SIGNATURE_NAME -> sig
            "za002-update-$hash.apk" -> apk.also { apkReads++ }
            else -> error("unexpected object")
        }) }
        val stage = UpdateStage(temp.newFolder(), {})
        fun check() = runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000, {true}, {true},
            { manifest ->
                val next = admitUpdateCandidate(durable, manifest) { true }
                if (next == null) false else { durable = next; true }
            }, {_,_->false}, {})
        assertNull(check())
        assertEquals(hash, durable.lastAttemptedHash)
        assertNull(check())
        assertEquals(1, apkReads)
    }

    @Test fun attemptedHighWaterRejectsAbaAndOnlyExplicitTransientRetry() {
        val a = requireNotNull(verifyUpdateManifest(record, sig, key.public, 401, 11, signer, 1000))
        val b = a.copy(versionCode = a.versionCode + 1, releaseSequence = a.releaseSequence + 1, sha256 = "e".repeat(64))
        val on = UpdateConsent(true, 1, false, "content://fixture/tree", true)
        val first = requireNotNull(admitUpdateCandidate(on, a) { true })
        assertNull(admitUpdateCandidate(first, a) { true })
        assertNotNull(admitUpdateCandidate(first.copy(attemptRetryable = true), a) { true })
        val second = requireNotNull(admitUpdateCandidate(first, b) { true })
        assertNull(admitUpdateCandidate(second, a) { true })
    }

    @Test fun expiryDuringDownloadCannotPromoteAReadyFile() {
        val manifest = requireNotNull(verifyUpdateManifest(record, sig, key.public, 401, 11, signer, 1000))
        var now = 1000L
        val dir = temp.newFolder()
        val result = UpdateStage(dir, {}).stage(UpdateSource { ByteArrayInputStream(apk) },
            manifest, {true}, {_,_->true}, { now = 2001 }, { now })
        assertEquals(UpdateTransferResult.REJECTED, result)
        assertFalse(File(dir, "ready.apk").exists())
    }

    @Test fun wholePipelineNeverPromotesWithoutFullVerifierAndNoAutomaticInstall() {
        val source = UpdateSource { name -> ByteArrayInputStream(when (name) {
            UPDATE_MANIFEST_NAME -> record
            UPDATE_SIGNATURE_NAME -> sig
            "za002-update-$hash.apk" -> apk
            else -> error("unexpected object")
        }) }
        val dir = temp.newFolder()
        val stage = UpdateStage(dir, {})
        assertNull(runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000, {true}, {true}, {true}, {_,_->false}, {}))
        assertFalse(File(dir, "ready.apk").exists())
        val result = runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000, {true}, {true}, {true},
            { file, manifest -> file.readBytes().contentEquals(apk) && manifest.signerSha256 == signer }, {})
        assertNotNull(result)
        assertArrayEquals(apk, File(dir, "ready.apk").readBytes())
    }
    @Test fun historicalHandoffProofAllowsInstalledReadbackAfterExpiryButNotUnknownReplay() {
        val manifest = requireNotNull(verifyUpdateManifest(record, sig, key.public, 401, 11, signer, 1000))
        assertFalse(updateManifestFresh(manifest, 3000))
        val prepared = UpdateHandoff(HandoffPhase.PREPARED, 1000, 401, signer, hash)
        assertEquals(HandoffRecovery.ENDED_WITHOUT_INSTALL, classifyHandoffRecovery(prepared, manifest, 401, signer))
        val dispatching = prepared.copy(phase = HandoffPhase.DISPATCHING)
        assertEquals(HandoffRecovery.UNRESOLVED, classifyHandoffRecovery(dispatching, manifest, 401, signer))
        assertEquals(HandoffRecovery.INSTALLED_IDENTITY_MATCH, classifyHandoffRecovery(dispatching, manifest, 402, signer))
        assertEquals(HandoffRecovery.ENDED_WITHOUT_INSTALL,
            classifyHandoffRecovery(dispatching.copy(phase = HandoffPhase.RETURNED), manifest, 401, signer))
        assertEquals(HandoffRecovery.UNRESOLVED, classifyHandoffRecovery(dispatching, manifest, 402, "d".repeat(64)))
        assertEquals(HandoffRecovery.UNRESOLVED, classifyHandoffRecovery(dispatching.copy(verifiedAtSeconds = 3000), manifest, 402, signer))
    }

    @Test fun exactInstalledProofRejectsSameVersionSignerDifferentBytesAndChangedIdentity() {
        val manifest = requireNotNull(verifyUpdateManifest(record, sig, key.public, 401, 11, signer, 1000))
        val before = InstalledUpdateIdentity(402, signer, "/installed/base.apk", true)
        assertTrue(verifyInstalledCandidateBytes(manifest, before, {before}, { ByteArrayInputStream(apk) }, {true}))
        assertFalse(verifyInstalledCandidateBytes(manifest, before, {before}, { ByteArrayInputStream(byteArrayOf(9,8,7)) }, {true}))
        var reads = 0
        assertFalse(verifyInstalledCandidateBytes(manifest, before, {
            if (++reads == 1) before else before.copy(basePath = "/installed/replaced.apk")
        }, { ByteArrayInputStream(apk) }, {true}))
        assertFalse(verifyInstalledCandidateBytes(manifest, before.copy(singleBaseApk = false),
            {before}, { error("split APK must not be read") }, {true}))
    }

}
