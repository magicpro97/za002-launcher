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

    @Test fun interruptedMetadataAndApkReadsAreDistinctFromLocalDiskAndIntegrityFailures() {
        for (fault in listOf("metadata", "apk", "disk", "integrity")) {
            var interrupted = false
            val source = UpdateSource { name ->
                when (name) {
                    UPDATE_MANIFEST_NAME -> if (fault == "metadata") null else record.inputStream()
                    UPDATE_SIGNATURE_NAME -> sig.inputStream()
                    else -> when (fault) {
                        "apk" -> object : java.io.InputStream() {
                            override fun read(): Int = throw java.io.IOException("provider disconnected")
                        }
                        "integrity" -> byteArrayOf(1, 2, 4).inputStream()
                        else -> apk.inputStream()
                    }
                }
            }
            val stage = UpdateStage(temp.newFolder()) { if (fault == "disk") throw java.io.IOException("fsync") }
            assertNull(runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000,
                { true }, { true }, { true }, { _, _, _ -> true }, {},
                onReadInterrupted = { interrupted = true }))
            assertEquals(fault, fault == "metadata" || fault == "apk", interrupted)
            assertNull(stage.readyFile())
        }
    }

    @Test fun oneInterruptedSignedCandidateRestartsOnlyAfterDurableRecoveryAdmission() {
        val wall = 1_800_000_000_000L
        var durable = UpdateConsent(true, 1, false, "content://fixture/tree", true, authorizedPublisher = signer)
        var opens = 0
        var apkOpens = 0
        var online = true
        var time = 10L
        val stage = UpdateStage(temp.newFolder()) {}
        val source = UpdateSource { name ->
            opens++
            assertEquals(if (opens <= 3) UpdateRecovery.AVAILABLE else UpdateRecovery.SPENT, durable.recovery)
            when (name) {
                UPDATE_MANIFEST_NAME -> record.inputStream()
                UPDATE_SIGNATURE_NAME -> sig.inputStream()
                else -> {
                    assertEquals(hash, durable.lastAttemptedHash)
                    assertFalse(durable.attemptRetryable)
                    apkOpens++
                    if (apkOpens == 1) { online = false; null } else apk.inputStream()
                }
            }
        }
        fun check(persist: Boolean) = runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000,
            { online }, {
                updateCheckAdmission(durable, time, wall + time, 1) {
                    if (persist) durable = it
                    persist
                } != null
            }, { manifest -> admitUpdateCandidate(durable, manifest) { durable = it; true } != null },
            { _, _, _ -> true }, {}, onAttemptFinished = { manifest, outcome ->
                if (outcome == UpdateTransferResult.TRANSIENT)
                    durable = durable.afterUpdateRead(!online, manifest.sha256)
            })
        assertNull(check(true))
        assertEquals(UpdateRecovery.PENDING, durable.recovery)
        assertTrue(durable.attemptRetryable)
        time += 60_000
        online = true
        assertNull(check(false))
        assertEquals(3, opens)
        assertNotNull(check(true))
        assertNull(check(true))
        assertEquals(6, opens)
        assertEquals(2, apkOpens)
        assertArrayEquals(apk, requireNotNull(stage.readyFile()).readBytes())
    }

    @Test fun falseDurableAdmissionOrMissingTrustMakesZeroCalls() {
        var reads = 0
        val source = UpdateSource { reads++; ByteArrayInputStream(record) }
        val stage = UpdateStage(temp.newFolder(), {})
        assertNull(runUpdateCheck(source, stage, null, 401, 11, signer, 1000, {true}, {true}, {true}, {_,_,_->true}, {}))
        assertNull(runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000, {true}, {false}, {true}, {_,_,_->true}, {}))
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
            }, {_,_,_->false}, {})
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
            manifest, {true}, {_,_,_->true}, { now = 2001 }, { now })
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
        assertNull(runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000, {true}, {true}, {true}, {_,_,_->false}, {}))
        assertFalse(File(dir, "ready.apk").exists())
        val result = runUpdateCheck(source, stage, key.public, 401, 11, signer, 1000, {true}, {true}, {true},
            { file, manifest, _ -> file.readBytes().contentEquals(apk) && manifest.signerSha256 == signer }, {})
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

    private fun sign(bytes: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(key.private); update(bytes); sign()
    }

    @Test fun optionalLoadingExtrasAndProviderMessagesAreFailClosed() {
        assertNull(incompleteUpdateDirectory(false, null, false, false))
        assertNull(incompleteUpdateDirectory(true, false, false, false))
        assertEquals(UpdateDirectorySnapshot.Loading, incompleteUpdateDirectory(true, true, false, false))
        assertEquals(UpdateDirectorySnapshot.Unavailable, incompleteUpdateDirectory(true, null, false, false))
        assertEquals(UpdateDirectorySnapshot.Unavailable, incompleteUpdateDirectory(true, "false", false, false))
        assertEquals(UpdateDirectorySnapshot.Unavailable, incompleteUpdateDirectory(false, null, true, false))
        assertEquals(UpdateDirectorySnapshot.Unavailable, incompleteUpdateDirectory(false, null, false, true))
    }

    @Test fun loadingOrDuplicateDirectoryNeverOpensObjectsOrRequeries() {
        val one = UpdateDirectoryRow(UPDATE_MANIFEST_NAME, "manifest", "text/plain", UpdateDocumentStatus.Ordinary)
        val duplicate = listOf(one, one.copy(documentId = "later-duplicate"))
        for (loadingFirst in listOf(true, false)) {
            var listings = 0
            var opens = 0
            val source = SnapshotUpdateSource({
                if (++listings == 1 && loadingFirst) UpdateDirectorySnapshot.Loading
                else UpdateDirectorySnapshot.Complete(duplicate)
            }, { opens++; ByteArrayInputStream(record) }, {true})
            assertNull(source.open(UPDATE_MANIFEST_NAME))
            assertNull(source.open(UPDATE_SIGNATURE_NAME))
            assertEquals(1, listings)
            assertEquals(0, opens)
        }
        // Loading with initially missing entries is the same unknown, not a zero-result snapshot.
        var listings = 0
        val missing = SnapshotUpdateSource({ listings++; UpdateDirectorySnapshot.Loading },
            { error("loading cursor must never open any object") }, {true})
        assertNull(missing.open(UPDATE_SIGNATURE_NAME))
        assertNull(missing.open(UPDATE_MANIFEST_NAME))
        assertEquals(1, listings)
    }

    @Test fun malformedCandidateMetadataNeverOpensAnything() {
        val good = UpdateDirectoryRow(UPDATE_MANIFEST_NAME, "manifest", "text/plain", UpdateDocumentStatus.Ordinary)
        for (bad in listOf(
            good.copy(documentId = "x".repeat(UPDATE_DOCUMENT_ID_MAX_BYTES + 1)),
            good.copy(documentId = "é".repeat(UPDATE_DOCUMENT_ID_MAX_BYTES)),
            good.copy(documentId = " "),
            good.copy(mimeType = ""),
            good.copy(mimeType = null),
            good.copy(mimeType = "vnd.android.document/directory"),
            good.copy(mimeType = "application/json"),
            good.copy(status = UpdateDocumentStatus.Partial),
            good.copy(status = UpdateDocumentStatus.Unavailable),
        )) {
            var scans = 0
            val source = SnapshotUpdateSource({
                scans++
                UpdateDirectorySnapshot.Complete(listOf(bad))
            }, { error("invalid metadata must not open") }, {true})
            assertNull(source.open(UPDATE_MANIFEST_NAME))
            assertNull(source.open(UPDATE_MANIFEST_NAME))
            assertEquals(1, scans)
        }
    }

    @Test fun directoryAccumulatorCountsUnrelatedRowsWithoutRetainingThem() {
        val collector = UpdateDirectoryCollector()
        repeat(UPDATE_DIRECTORY_MAX_ROWS - 1) {
            assertTrue(collector.add("unrelated-" + "x".repeat(8192)) {
                error("unrelated rows must not read ID, MIME or flags")
            })
        }
        assertTrue(collector.add(UPDATE_MANIFEST_NAME) {
            UpdateDirectoryRow(UPDATE_MANIFEST_NAME, "id", "text/plain", UpdateDocumentStatus.Ordinary)
        })
        assertEquals(1, (collector.snapshot() as UpdateDirectorySnapshot.Complete).rows.size)
        assertFalse(collector.add("extra unrelated row") { error("overflow") })
        assertEquals(UpdateDirectorySnapshot.Unavailable, collector.snapshot())
    }

    @Test fun flagsPreserveOrdinaryCapabilitiesAndRejectIncompleteEvidence() {
        val virtual = 1L shl 9
        val partial = 1L shl 13
        val writable = 1L shl 1
        assertEquals(UpdateDocumentStatus.Ordinary, classifyUpdateDocumentFlags(0, virtual, partial))
        assertEquals(UpdateDocumentStatus.Ordinary, classifyUpdateDocumentFlags(writable, virtual, partial))
        assertEquals(UpdateDocumentStatus.Partial, classifyUpdateDocumentFlags(partial or writable, virtual, partial))
        assertEquals(UpdateDocumentStatus.Unavailable, classifyUpdateDocumentFlags(virtual or partial, virtual, partial))
        assertEquals(UpdateDocumentStatus.Unavailable, classifyUpdateDocumentFlags(null, virtual, partial))
        assertEquals(UpdateDocumentStatus.Unavailable, classifyUpdateDocumentFlags(-1, virtual, partial))
        assertEquals(UpdateDocumentStatus.Unavailable, classifyUpdateDocumentFlags(Long.MAX_VALUE, virtual, partial))
    }

    @Test fun partialCandidateAndUnknownFlagsAreNotComplete() {
        val good = UpdateDirectoryRow(UPDATE_MANIFEST_NAME, "id", "text/plain", UpdateDocumentStatus.Ordinary)
        val collector = UpdateDirectoryCollector()
        assertFalse(collector.add(UPDATE_MANIFEST_NAME) { good.copy(status = UpdateDocumentStatus.Partial) })
        assertEquals(UpdateDirectorySnapshot.Loading, collector.snapshot())
        val unknown = UpdateDirectoryCollector()
        assertFalse(unknown.add(UPDATE_MANIFEST_NAME) { good.copy(status = UpdateDocumentStatus.Unavailable) })
        assertEquals(UpdateDirectorySnapshot.Unavailable, unknown.snapshot())
    }

    @Test fun capabilityOnlyProbeNeverOpensObjectsOrRequeriesEvenIfTrustAbsent() {
        val good = UpdateDirectoryRow(UPDATE_MANIFEST_NAME, "not-for-logs", "text/plain", UpdateDocumentStatus.Ordinary)
        val cases = listOf(
            UpdateDirectorySnapshot.Complete(emptyList()) to UpdateSourceCapability.LISTING_AVAILABLE,
            UpdateDirectorySnapshot.Complete(listOf(good)) to UpdateSourceCapability.LISTING_AVAILABLE,
            UpdateDirectorySnapshot.Complete(listOf(good, good.copy(documentId = "duplicate"))) to UpdateSourceCapability.UNAVAILABLE,
            UpdateDirectorySnapshot.Loading to UpdateSourceCapability.INCOMPLETE,
            UpdateDirectorySnapshot.Unavailable to UpdateSourceCapability.UNAVAILABLE,
        )
        for ((snapshot, expected) in cases) {
            var reads = 0
            val source = SnapshotUpdateSource({ reads++; snapshot },
                { error("capability probe must not open content") }, {true})
            assertEquals(expected, source.probe())
            assertEquals(expected, source.probe())
            assertEquals(1, reads)
        }
        val denied = SnapshotUpdateSource({ error("denied probe must not list") }, {error("no open")}, {false})
        assertEquals(UpdateSourceCapability.UNAVAILABLE, denied.probe())
    }

    @Test fun probeMarkerExactBytesOnlyBoundedAndNeverReopened() {
        val marker = UpdateDirectoryRow(UPDATE_PROBE_MARKER_NAME, "marker", "text/plain", UpdateDocumentStatus.Ordinary)
        val manifest = UpdateDirectoryRow(UPDATE_MANIFEST_NAME, "manifest", "text/plain", UpdateDocumentStatus.Ordinary)
        val exact = "ZA002_READ_PROBE_V1\n".toByteArray(Charsets.US_ASCII)
        for ((payload, expected) in listOf(
            exact to UpdateSourceCapability.CONTENT_READ_CONFIRMED,
            exact + byteArrayOf(0) to UpdateSourceCapability.CONTENT_UNVERIFIED,
            exact.copyOf(exact.size - 1) to UpdateSourceCapability.CONTENT_UNVERIFIED,
            ByteArray(65) to UpdateSourceCapability.CONTENT_UNVERIFIED,
        )) {
            var opens = 0
            var scans = 0
            val source = SnapshotUpdateSource({
                scans++
                UpdateDirectorySnapshot.Complete(listOf(marker, manifest))
            }, { id ->
                assertEquals("marker", id)
                opens++
                ByteArrayInputStream(payload)
            }, {true}, capabilityOnly = true)
            assertNull(source.open(UPDATE_MANIFEST_NAME))
            assertNull(source.open(UPDATE_PROBE_MARKER_NAME))
            assertEquals(expected, source.probe())
            assertEquals(expected, source.probe())
            assertEquals(1, opens)
            assertEquals(1, scans)
        }
        val duplicate = SnapshotUpdateSource({ UpdateDirectorySnapshot.Complete(listOf(marker, marker.copy(documentId = "another"))) },
            {error("duplicate must never open")}, {true}, capabilityOnly = true)
        assertEquals(UpdateSourceCapability.UNAVAILABLE, duplicate.probe())
        val normal = SnapshotUpdateSource({ UpdateDirectorySnapshot.Complete(listOf(marker, marker.copy(documentId = "another"), manifest)) },
            { id -> assertEquals("manifest", id); ByteArrayInputStream(record) }, {true})
        assertNotNull(normal.open(UPDATE_MANIFEST_NAME))
        assertNull(normal.open(UPDATE_PROBE_MARKER_NAME))
    }

    @Test fun markerCancellationOrPartialMetadataNeverConfirms() {
        val marker = UpdateDirectoryRow(UPDATE_PROBE_MARKER_NAME, "marker", "text/plain", UpdateDocumentStatus.Ordinary)
        var allowed = true
        var closed = false
        val source = SnapshotUpdateSource({ UpdateDirectorySnapshot.Complete(listOf(marker)) }, {
            object : ByteArrayInputStream("ZA002_READ_PROBE_V1\n".toByteArray()) {
                override fun read(): Int { allowed = false; return super.read() }
                override fun close() { closed = true; super.close() }
            }
        }, {allowed}, capabilityOnly = true)
        assertFalse(source.probe() == UpdateSourceCapability.CONTENT_READ_CONFIRMED)
        assertTrue(closed)
        val collector = UpdateDirectoryCollector(capabilityOnly = true)
        assertFalse(collector.add(UPDATE_PROBE_MARKER_NAME) { marker.copy(status = UpdateDocumentStatus.Partial) })
        assertEquals(UpdateDirectorySnapshot.Loading, collector.snapshot())
    }

    @Test fun capabilityDiagnosticHasOnlyCategoricalFieldsAndActualSdk() {
        val evidence = UpdateCapabilityObservation(29, true, false, true, true, UpdateSourceCapability.CONTENT_READ_CONFIRMED)
        assertEquals("updaterCapability sdk=29 picker=AVAILABLE installerPermission=UNAVAILABLE installerComponent=AVAILABLE network=AVAILABLE source=CONTENT_READ_CONFIRMED", evidence.marker())
        assertEquals("updaterCapability sdk=31 picker=UNAVAILABLE installerPermission=AVAILABLE installerComponent=UNAVAILABLE network=UNAVAILABLE source=NOT_CHECKED",
            UpdateCapabilityObservation(31, false, true, false, false, UpdateSourceCapability.NOT_CHECKED).marker())
    }

    @Test fun completeSnapshotStillRequiresMatchingSignedPairAndImmutableApk() {
        val apkName = "za002-update-$hash.apk"
        val rows = listOf(
            UpdateDirectoryRow(UPDATE_MANIFEST_NAME, "manifest", "text/plain", UpdateDocumentStatus.Ordinary),
            UpdateDirectoryRow(UPDATE_SIGNATURE_NAME, "signature", "application/octet-stream", UpdateDocumentStatus.Ordinary),
            UpdateDirectoryRow(apkName, "apk", "application/vnd.android.package-archive", UpdateDocumentStatus.Ordinary),
        )
        val changedRecord = record.decodeToString().replace("versionCode=402", "versionCode=403").toByteArray()
        val changedSignature = sign(changedRecord)
        data class Scenario(val manifest: ByteArray, val signature: ByteArray, val apkVisible: Boolean,
            val succeeds: Boolean)
        for (scenario in listOf(
            Scenario(record, changedSignature, true, false),
            Scenario(changedRecord, sig, true, false),
            Scenario(record, sig, false, false),
            Scenario(record, sig, true, true),
        )) {
            var scans = 0
            var reads = 0
            var dailyAdmissions = 0
            var candidateAdmissions = 0
            var outcome: UpdateTransferResult? = null
            val source = SnapshotUpdateSource({
                scans++
                UpdateDirectorySnapshot.Complete(if (scenario.apkVisible) rows else rows.dropLast(1))
            }, { id -> ByteArrayInputStream(when (id) {
                "manifest" -> scenario.manifest
                "signature" -> scenario.signature
                "apk" -> apk.also { reads++ }
                else -> error("unexpected provider document")
            }) }, {true})
            val directory = temp.newFolder()
            val result = runUpdateCheck(source, UpdateStage(directory, {}), key.public, 401, 11, signer, 1000,
                {true}, { dailyAdmissions++; true }, { candidateAdmissions++; true }, {_,_,_->true}, {},
                onAttemptFinished = { _, value -> outcome = value })
            assertEquals(1, scans)
            assertEquals(1, dailyAdmissions)
            assertEquals(scenario.succeeds, result != null)
            assertEquals(scenario.succeeds, File(directory, "ready.apk").exists())
            assertEquals(if (scenario.succeeds) 1 else 0, reads)
            if (!scenario.apkVisible) {
                assertEquals(1, candidateAdmissions)
                assertEquals(UpdateTransferResult.TRANSIENT, outcome)
            } else if (!scenario.succeeds) assertEquals(0, candidateAdmissions)
        }
    }

}
