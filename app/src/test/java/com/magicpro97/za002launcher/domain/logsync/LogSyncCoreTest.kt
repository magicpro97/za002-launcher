package com.magicpro97.za002launcher.domain.logsync

import java.io.ByteArrayInputStream
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class LogSyncCoreTest {
    private val prefix = "2026-12-28T04:00:01.234Z tag=carprobe "
    private val sample = prefix + "resource pssKb=123456 availMb=1024 low=false tier=NORMAL"
    private val capture = "d".repeat(32)
    private val typedSample = encodeTrustedDiagnostic(DiagnosticMarker.ResourceSample(123456, 1024, false, DiagnosticTier.NORMAL),
        Instant.parse("2026-12-28T04:00:01.234Z"), DiagnosticProvenance(242, "0.2.0", "e".repeat(40)))!!
    private val first = LocalLogSegmentId("diagnostic-$capture-20261228.jsonl", "a".repeat(32))
    private val second = LocalLogSegmentId("diagnostic-$capture-20261228-1.jsonl", "b".repeat(32))

    @Test fun newConsentNeverSelectsOlderOrRawSegmentNames() {
        assertTrue(matchesDiagnosticCaptureName(first.name, capture))
        assertFalse(matchesDiagnosticCaptureName(first.name, "f".repeat(32)))
        assertFalse(matchesDiagnosticCaptureName("app-20261228.log", capture))
        assertFalse(matchesDiagnosticCaptureName("diagnostic-$capture-20261228.jsonl.bak", capture))
    }

    @Test fun allowlistRejectsRawPrivateMalformedAndUnrecognizedFields() {
        val result = sanitizeDiagnosticLine(sample)!!
        assertTrue(result.contains("\"kind\":\"resourceSample\""))
        assertTrue(result.contains("\"pssKb\":123456"))
        assertTrue(typedSample.contains("\"producerRevision\":\"${"e".repeat(40)}\""))
        assertFalse(result.contains("2026-12-28T04:00:01.234Z"))
        for (line in listOf(
            "$sample address=Private Home",
            sample.replace("NORMAL", "HOME_SSID"),
            sample.replace("123456", "-1"),
            "$prefix weather lat=12.34 lon=56.78 token=abc",
            "$prefix networkCommand control=WIFI outcome=CONFIRMED requestAcceptanceObserved=false",
            "$prefix networkCommand control=SUB123 outcome=TIMEOUT requestAcceptanceObserved=true",
            "FATAL thread=main private stack trace",
            "2026-12-28T04:00:01.234Z INFO provider=weather lat=12.3 lon=45.6",
        )) assertNull(line, sanitizeDiagnosticLine(line))
        val terminal = sanitizeDiagnosticLine(prefix + "networkCommand control=MOBILE outcome=CONFIRMED requestAcceptanceObserved=true")!!
        assertTrue(terminal.contains("\"outcome\":\"CONFIRMED\""))
        assertTrue(terminal.contains("\"control\":\"MOBILE\""))
    }

    @Test fun thermalAndFailureMarkersHaveFixedOutputAndNoRawPayload() {
        val thermal = sanitizeDiagnosticLine(prefix + "thermal tier=REDUCED source=sysfs hal=0 fallback=REDUCED atMs=123456")!!
        assertTrue(thermal.contains("\"source\":\"sysfs\""))
        assertFalse(thermal.contains("atMs"))
        assertFalse(thermal.contains("123456"))
        val error = sanitizeDiagnosticLine(prefix + "resource sample failed=SecurityException")!!
        assertTrue(error.contains("resourceSampleFailed"))
        assertFalse(error.contains("SecurityException"))
        assertNull(sanitizeDiagnosticLine(prefix + "resource sample failed=SecurityException: private message"))
    }

    @Test fun actualPendingCapabilitySchemaIsAcceptedButUnknownExtensionsAreNot() {
        val body = "networkCapability mode=readOnly writeVerified=false " +
            "wifiCandidate=false wifiEligibility=UNAVAILABLE wifiHardware=YES wifiReadPermission=YES " +
            "wifiChangePermission=NO wifiSystemApp=NO wifiOwnerRole=NO wifiExistingRole=NO " +
            "wifiRestrictionClear=YES wifiState=ON mobileCandidate=false mobileEligibility=UNKNOWN " +
            "mobileHardware=YES mobileActiveSubscription=UNKNOWN mobileDefaultStable=YES " +
            "mobileModifyPermission=NO mobileExistingAuthorization=UNKNOWN mobileCarrierPrivilege=UNKNOWN " +
            "mobileState=DENIED airplaneCandidate=false airplaneEligibility=UNAVAILABLE airplaneWriter=UNKNOWN airplaneState=OFF " +
            "versionCode=242 versionName=0.2.0"
        val clean = sanitizeDiagnosticLine(prefix + body)!!
        assertTrue(clean.contains("\"versionCode\":242"))
        assertTrue(clean.contains("\"mobileEligibility\":\"UNKNOWN\""))
        assertNull(sanitizeDiagnosticLine(prefix + body + " subscriptionId=123"))
        assertNull(sanitizeDiagnosticLine(prefix + body.replace("versionName=0.2.0", "versionName=private")))
        assertNull(sanitizeDiagnosticLine(prefix + body.replace("wifiCandidate=false", "wifiCandidate=true")))
    }

    @Test fun retryIsDeterministicAndCursorAdvancesOnlyMatchingAcknowledgement() {
        val bytes = ("$typedSample\n$sample\n$prefix weather address=PRIVATE\n").toByteArray()
        val segment = LocalLogSegment(first, bytes.size.toLong(), sealed = true)
        val cursor = LogSyncCursor(first)
        fun plan() = planDiagnosticChunk(segment, cursor, ByteArrayInputStream(bytes))
        val one = plan()
        val two = plan()
        assertEquals(one, two)
        assertNotNull(one.chunk)
        assertEquals(1, one.chunk!!.records)
        assertFalse(one.chunk!!.payload.contains("PRIVATE"))
        assertFalse(one.chunk!!.payload.contains(first.generation))
        assertNull(acknowledgeDiagnosticPlan(cursor, one, null))
        assertNull(acknowledgeDiagnosticPlan(cursor, one, DiagnosticReceipt("wrong", one.chunk!!.payloadSha256)))
        assertNull(acknowledgeDiagnosticPlan(cursor, one, DiagnosticReceipt(one.chunk!!.id, "wrong")))
        assertNull(acknowledgeDiagnosticPlan(LogSyncCursor(first, 1), one, DiagnosticReceipt(one.chunk!!.id, one.chunk!!.payloadSha256)))
        assertEquals(bytes.size.toLong(), acknowledgeDiagnosticPlan(cursor, one, DiagnosticReceipt(one.chunk!!.id, one.chunk!!.payloadSha256))!!.offset)
        val next = selectLogSegment(acknowledgeDiagnosticPlan(cursor, one, DiagnosticReceipt(one.chunk!!.id, one.chunk!!.payloadSha256)), listOf(
            segment, LocalLogSegment(second, 100, sealed = false),
        ))!!
        assertEquals(second, next.cursor.segment)
        assertEquals(0L, next.cursor.offset)
    }

    @Test fun persistedOutboxMustStillMatchAllowlistAndExactCursorDigest() {
        val raw = "$typedSample\n".toByteArray()
        val plan = planDiagnosticChunk(LocalLogSegment(first, raw.size.toLong(), true),
            LogSyncCursor(first), ByteArrayInputStream(raw))
        assertTrue(validDiagnosticPlan(plan))
        val chunk = plan.chunk!!
        val privatePayload = chunk.payload.replace("123456", "\"PRIVATE_ADDRESS\"")
        val forgedDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(privatePayload.toByteArray(Charsets.US_ASCII))
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        assertFalse(validDiagnosticChunk(chunk.copy(payload = privatePayload, payloadSha256 = forgedDigest)))
        assertFalse(validDiagnosticPlan(plan.copy(chunk = chunk.copy(id = "f".repeat(64)))))
        assertFalse(validDiagnosticPlan(plan.copy(next = plan.next.copy(offset = plan.next.offset + 1))))
    }

    @Test fun completeVersionedPackageAndLateDestinationReceipt() {
        val raw = "$typedSample\n".toByteArray()
        val plan = planDiagnosticChunk(LocalLogSegment(first, raw.size.toLong(), true),
            LogSyncCursor(first), ByteArrayInputStream(raw))
        val chunk = plan.chunk!!
        val revision = "c".repeat(40)
        val encoded = diagnosticPackageBytes(chunk, 242, "0.2.0", revision)!!
        val text = String(encoded, Charsets.US_ASCII)
        assertTrue(text.startsWith("{\"schema\":\"za002-diagnostic-v1\""))
        assertTrue(text.contains("\"exporterRevision\":\"$revision\""))
        assertTrue(text.contains(chunk.payloadSha256))
        assertTrue(text.endsWith(chunk.payload))
        assertNull(diagnosticPackageBytes(chunk, 242, "private@account", revision))
        val a = "a".repeat(32)
        val b = "b".repeat(32)
        val receipt = DiagnosticReceipt(chunk.id, chunk.payloadSha256)
        assertNull(acknowledgeDestinationPlan(plan.start, plan, receipt, a, b))
        assertEquals(plan.next, acknowledgeDestinationPlan(plan.start, plan, receipt, a, a))
    }

    @Test fun offAfterAmbiguousAttemptRetiresExactRangeWithoutReceiptOrReplay() {
        val raw = ("$typedSample\n").repeat(LOG_SYNC_MAX_RECORDS + 1).toByteArray()
        val seg = LocalLogSegment(first, raw.size.toLong(), true)
        val start = LogSyncCursor(first)
        val attempted = planDiagnosticChunk(seg, start, ByteArrayInputStream(raw))
        val dropped = retireDiagnosticPending(start, attempted, attempted = true)
        assertTrue(dropped.clearPending)
        assertTrue(dropped.droppedGap)
        assertEquals(attempted.next, dropped.cursor)
        // Regrant same destination, even if provider's listing is absent/eventually consistent:
        // scan resumes after the ambiguous package, not from the old unacknowledged cursor.
        val cursor = dropped.cursor!!
        val next = planDiagnosticChunk(seg, cursor,
            ByteArrayInputStream(raw, cursor.offset.toInt(), raw.size - cursor.offset.toInt()))
        assertEquals(1, next.chunk!!.records)
        assertNotEquals(attempted.chunk!!.id, next.chunk!!.id)
        val invalid = retireDiagnosticPending(LogSyncCursor(first, 1), attempted, attempted = true)
        assertFalse(invalid.clearPending)
        assertFalse(invalid.droppedGap)
        val unattempted = retireDiagnosticPending(start, attempted, attempted = false)
        assertEquals(start, unattempted.cursor)
        assertFalse(unattempted.droppedGap)
    }

    @Test fun partialLiveLineRetriedAndOversizedLineCannotTrapCursorOrLeakSuffix() {
        val partial = typedSample.toByteArray()
        val start = LogSyncCursor(first)
        val incomplete = planDiagnosticChunk(LocalLogSegment(first, partial.size.toLong(), false),
            start, ByteArrayInputStream(partial))
        assertNull(incomplete.chunk)
        assertEquals(0L, incomplete.next.offset)
        val complete = "$typedSample\n".toByteArray()
        assertNotNull(planDiagnosticChunk(LocalLogSegment(first, complete.size.toLong(), false),
            start, ByteArrayInputStream(complete)).chunk)
        val huge = ("X".repeat(LOG_SYNC_MAX_SCAN_BYTES + 100) + typedSample + "\n" + typedSample + "\n").toByteArray()
        val seg = LocalLogSegment(first, huge.size.toLong(), true)
        val a = planDiagnosticChunk(seg, start, ByteArrayInputStream(huge))
        assertNull(a.chunk)
        assertTrue(a.next.discardingOversize)
        assertEquals(LOG_SYNC_MAX_SCAN_BYTES.toLong(), a.next.offset)
        val b = planDiagnosticChunk(seg, a.next, ByteArrayInputStream(huge, a.next.offset.toInt(), huge.size - a.next.offset.toInt()))
        assertEquals(1, b.chunk!!.records)
        assertFalse(b.chunk!!.payload.contains("XXXX"))
    }

    @Test fun sealedTailAndIdenticalPayloadAcrossGenerations() {
        val raw = "$typedSample\n".toByteArray()
        val a = planDiagnosticChunk(LocalLogSegment(first, raw.size.toLong(), true),
            LogSyncCursor(first), ByteArrayInputStream(raw))
        val b = planDiagnosticChunk(LocalLogSegment(second, raw.size.toLong(), true),
            LogSyncCursor(second), ByteArrayInputStream(raw))
        assertEquals(a.chunk!!.payloadSha256, b.chunk!!.payloadSha256)
        assertNotEquals(a.chunk!!.id, b.chunk!!.id)
        val truncated = typedSample.toByteArray()
        val tail = planDiagnosticChunk(LocalLogSegment(first, truncated.size.toLong(), true),
            LogSyncCursor(first), ByteArrayInputStream(truncated))
        assertNull(tail.chunk)
        assertEquals(truncated.size.toLong(), acknowledgeDiagnosticPlan(LogSyncCursor(first), tail, null)!!.offset)
    }

    @Test fun recordCapPruningAndReusedSegmentNamesAreHandledWithoutSkippingOrDuplicateId() {
        val raw = ("$typedSample\n").repeat(LOG_SYNC_MAX_RECORDS + 3).toByteArray()
        val seg = LocalLogSegment(first, raw.size.toLong(), true)
        val one = planDiagnosticChunk(seg, LogSyncCursor(first), ByteArrayInputStream(raw))
        assertEquals(LOG_SYNC_MAX_RECORDS, one.chunk!!.records)
        val nextOffset = acknowledgeDiagnosticPlan(LogSyncCursor(first), one, DiagnosticReceipt(one.chunk!!.id, one.chunk!!.payloadSha256))!!.offset
        val two = planDiagnosticChunk(seg, LogSyncCursor(first, nextOffset),
            ByteArrayInputStream(raw, nextOffset.toInt(), raw.size - nextOffset.toInt()))
        assertEquals(3, two.chunk!!.records)
        assertNotEquals(one.chunk!!.id, two.chunk!!.id)
        val pruned = selectLogSegment(LogSyncCursor(first, 5), listOf(LocalLogSegment(second, 10, true)))!!
        assertTrue(pruned.gap)
        assertEquals(second, pruned.cursor.segment)
        val recycled = LocalLogSegmentId(first.name, "c".repeat(32))
        val replacement = selectLogSegment(LogSyncCursor(first, 5), listOf(LocalLogSegment(recycled, 10, true)))!!
        assertTrue(replacement.gap)
        assertEquals(recycled, replacement.cursor.segment)
        assertEquals(0L, replacement.cursor.offset)
        assertThrows(IllegalStateException::class.java) {
            selectLogSegment(LogSyncCursor(first, 5), listOf(LocalLogSegment(first, 4, true)))
        }
    }
}
