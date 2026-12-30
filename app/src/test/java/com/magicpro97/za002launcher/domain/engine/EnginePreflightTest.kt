package com.magicpro97.za002launcher.domain.engine

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.engine.PreviewReadiness
import com.magicpro97.za002launcher.engine.EnginePreviewLease
import com.magicpro97.za002launcher.engine.EnginePreviewWorker
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import com.magicpro97.za002launcher.thermal.ThermalTier
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class EnginePreflightTest {
    private val now = 70000L
    private val provider = Any()
    private val owner = Any()
    private val normal = Any()

    @Test fun sourceIsTypedAndNotJustAValidPercent() {
        for (semantic in listOf(EngineSourceSemantic.BATTERY_SOC_PERCENT,
            EngineSourceSemantic.UNCLASSIFIED_PERCENT, EngineSourceSemantic.VEHICLE_SPEED)) {
            assertNull(EngineSourceRegistry.qualify(EngineSourceEvidence(semantic, provider, 1, true, true, true),
                EngineSourceSample(semantic, provider, 1, now, 40.0, true), now))
        }
        val e = EngineSourceEvidence(EngineSourceSemantic.AAOS_PEDAL_PERCENT, provider, 1, true, true, true)
        val s = EngineSourceSample(e.semantic, provider, 1, now, 40.0, true)
        assertEquals(.4, requireNotNull(EngineSourceRegistry.qualify(e, s, now)).normalized, .0001)
        assertEquals(InputKind.PEDAL, EngineSourceRegistry.qualify(e, s, now)?.kind)
        val load = EngineSourceSemantic.OEM_TRACTION_LOAD_PERCENT
        assertEquals(InputKind.LOAD, EngineSourceRegistry.qualify(e.copy(semantic = load), s.copy(semantic = load), now)?.kind)
        assertNull(EngineSourceRegistry.qualify(e.copy(existingAccess = false), s, now))
        assertNull(EngineSourceRegistry.qualify(e.copy(documented = false), s, now))
        assertNull(EngineSourceRegistry.qualify(e.copy(readOnly = false), s, now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(epoch = 2), now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(provider = Any()), now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(atMs = now - 500), now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(atMs = now + 1), now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(available = false), now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(percent = Double.NaN), now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(percent = 101.0), now))
        assertNull(EngineSourceRegistry.qualify(e, s.copy(semantic = EngineSourceSemantic.BATTERY_SOC_PERCENT), now))
    }

    private fun preview(at: Long = now) = PreviewReadiness(
        at, DrivingSample("P", 0, true, at, 1, true, 2), false, 0,
        1, 1, 1, ThermalTier.NORMAL, at,
        OptionalThermalEvidence.Snapshot(owner, ThermalTier.NORMAL, at, 1, normal),
        1, true, 20, EngineStyle.SPORT
    )

    @Test fun previewRequiresOwnConsentAndDeadlineAndNeverRevives() {
        val p = preview()
        assertNull(EnginePreviewLease.start(p.copy(previewConsentEpoch = 0), now))
        assertNull(EnginePreviewLease.start(p.copy(audioPriorityEpoch = 0), now))
        assertNull(EnginePreviewLease.start(p.copy(driving = p.driving?.copy(readyParkGeneration = 0)), now))
        assertNull(EnginePreviewLease.start(p, now - 1))
        val lease = requireNotNull(EnginePreviewLease.start(p, now))
        assertNotNull(lease.next(preview(now + 2999)))
        assertNull(lease.next(preview(now + 3000)))
        assertNull(lease.next(p))
        for (loss in listOf(p.copy(reversing = true), p.copy(reverseGeneration = 1), p.copy(settingsEpoch = 2),
            p.copy(resourceEpoch = 2), p.copy(audioPriorityEpoch = 2), p.copy(oemPriorityClear = false),
            p.copy(thermal = p.thermal.copy(owner = Any())), p.copy(thermal = p.thermal.copy(normalEpoch = Any())),
            p.copy(memoryTier = ThermalTier.SUSPENDED), p.copy(memorySampleAtMs = 0),
            p.copy(driving = p.driving?.copy(readyParkGeneration = 3)), p.copy(driving = p.driving?.copy(atMs = now - 500)))) {
            val l = requireNotNull(EnginePreviewLease.start(p, now))
            assertNull(l.next(loss))
            assertNull(l.next(p))
        }
    }

    @Test fun warningVetoAndStaleLeaseProduceOneTerminalAndNoLaterWrites() {
        val warning = EngineWarningVeto()
        val p = preview()
        val ends = mutableListOf<PreviewTerminal>()
        val sink = FakeSink()
        val worker = EnginePreviewWorker(requireNotNull(EnginePreviewLease.start(p, now)),
            warning, warning.generation, sink, { ends.add(it) })
        assertTrue(worker.step { p })
        warning.begin()
        warning.finish() // even a wholly transient warning invalidates the captured generation
        assertFalse(worker.step { p })
        assertFalse(worker.step { p })
        worker.close()
        assertEquals(1, sink.writes)
        assertEquals(1, sink.releases)
        assertEquals(listOf(PreviewTerminal.WARNING), ends)
        val sink2 = FakeSink()
        val worker2 = EnginePreviewWorker(requireNotNull(EnginePreviewLease.start(p, now)),
            warning, warning.generation, sink2, { ends.add(it) })
        var reads = 0
        assertFalse(worker2.step { if (reads++ == 1) p.copy(audioPriorityEpoch = 0) else p })
        assertEquals(0, sink2.writes)
        assertEquals(1, sink2.releases)
    }

    @Test fun optionalAuditRuntimeFailuresAreContainedAndNeverRetried() = runTest {
        var reads = 0
        var logs = 0
        val runner = EngineCapabilityAuditRunner(this, {
            reads++
            throw IllegalStateException("package manager failed")
        }, {
            logs++
            throw IllegalStateException("logger failed")
        })
        val job = requireNotNull(runner.start())
        job.join()
        assertFalse(job.isCancelled)
        assertEquals(EnginePlatformAudit(AuditFlag.UNKNOWN, AuditFlag.UNKNOWN, AuditFlag.UNKNOWN,
            AudioObservation.UNKNOWN), runner.lastProcessObservation.value)
        assertNull(runner.start())
        assertEquals(1, reads)
        assertEquals(1, logs)
    }

    @Test fun optionalAuditCancellationPropagatesWithoutRetry() = runTest {
        var logs = 0
        val readCancelled = EngineCapabilityAuditRunner(this, { throw CancellationException("read") }, { logs++ })
        val first = requireNotNull(readCancelled.start())
        first.join()
        assertTrue(first.isCancelled)
        assertNull(readCancelled.lastProcessObservation.value)
        assertNull(readCancelled.start())
        val known = EnginePlatformAudit(AuditFlag.NO, AuditFlag.UNKNOWN, AuditFlag.UNKNOWN, AudioObservation.UNKNOWN)
        val logCancelled = EngineCapabilityAuditRunner(this, { known }, { logs++; throw CancellationException("log") })
        val second = requireNotNull(logCancelled.start())
        second.join()
        assertTrue(second.isCancelled)
        assertEquals(known, logCancelled.lastProcessObservation.value)
        assertNull(logCancelled.start())
        assertEquals(1, logs)
    }

    @Test fun reentrantSinkCloseDuringOpenOrWriteNeverReturnsActive() {
        val p = preview()
        for (duringOpen in listOf(true, false)) {
            val warning = EngineWarningVeto()
            val ends = mutableListOf<PreviewTerminal>()
            lateinit var worker: EnginePreviewWorker
            var opens = 0
            var writes = 0
            var releases = 0
            val sink = object : EnginePcmSink {
                override fun open(): Boolean { opens++; if (duringOpen) worker.close(); return true }
                override fun write(chunk: ShortArray): Boolean { writes++; worker.close(); return true }
                override fun release() { releases++ }
            }
            worker = EnginePreviewWorker(requireNotNull(EnginePreviewLease.start(p, now)),
                warning, warning.generation, sink, { ends.add(it) })
            assertFalse(worker.step { p })
            assertFalse(worker.step { p })
            worker.close()
            assertEquals(1, opens)
            assertEquals(if (duringOpen) 0 else 1, writes)
            assertEquals(1, releases)
            assertEquals(listOf(PreviewTerminal.CANCELLED), ends)
        }
    }

    @Test fun workerCancellationIsTerminalAndPropagates() {
        val p = preview()
        val warning = EngineWarningVeto()
        val ends = mutableListOf<PreviewTerminal>()
        val sink = FakeSink()
        val worker = EnginePreviewWorker(requireNotNull(EnginePreviewLease.start(p, now)),
            warning, warning.generation, sink, { ends.add(it) })
        assertTrue(worker.step { p })
        try {
            worker.step { throw CancellationException("cancel preview") }
            fail("expected cancellation")
        } catch (_: CancellationException) { }
        assertFalse(worker.step { p })
        assertEquals(1, sink.writes)
        assertEquals(1, sink.releases)
        assertEquals(listOf(PreviewTerminal.CANCELLED), ends)
    }

    @Test fun preflightDiagnosticUsesOnlyFixedCategories() {
        val a = EnginePlatformAudit(AuditFlag.YES, AuditFlag.YES, AuditFlag.YES, AudioObservation.IDLE_OBSERVED)
        val marker = com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker.EngineCapability(
            com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker.EngineFlag.valueOf(a.automotive.name),
            com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker.EngineFlag.valueOf(a.permissionDefined.name),
            com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker.EngineFlag.valueOf(a.permissionGranted.name),
            com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker.EnginePlayback.valueOf(a.playback.name))
        val line = "2026-12-30T00:00:00Z tag=carprobe " + marker.probeText()
        val cleaned = requireNotNull(com.magicpro97.za002launcher.domain.logsync.sanitizeDiagnosticLine(line))
        assertTrue(com.magicpro97.za002launcher.domain.logsync.isSanitizedDiagnosticRecord(cleaned))
        assertNull(com.magicpro97.za002launcher.domain.logsync.sanitizeDiagnosticLine(line + " payload=private"))
        assertNull(com.magicpro97.za002launcher.domain.logsync.sanitizeDiagnosticLine(line.replace("ROUTE_PRIORITY_UNVERIFIED", "AVAILABLE")))
        assertNull(com.magicpro97.za002launcher.domain.logsync.sanitizeDiagnosticLine(line.replace("PROPERTY_NOT_VERIFIED", "NOT_AAOS")))
        assertNotNull(com.magicpro97.za002launcher.domain.logsync.sanitizeDiagnosticLine(
            "2026-12-30T00:00:00Z tag=carprobe enginePreviewTerminal outcome=WARNING"))
        assertNull(com.magicpro97.za002launcher.domain.logsync.sanitizeDiagnosticLine(
            "2026-12-30T00:00:00Z tag=carprobe enginePreviewTerminal outcome=WARNING app=private"))
    }

    private class FakeSink : EnginePcmSink {
        var writes = 0
        var releases = 0
        override fun open() = true
        override fun write(chunk: ShortArray): Boolean { writes++; return true }
        override fun release() { releases++ }
    }

    @Test fun idleAudioAndGrantedPermissionAreNotPositiveRouteOrSourceProof() {
        val eligibleForFurtherInspection = EnginePlatformAudit(AuditFlag.YES, AuditFlag.YES, AuditFlag.YES,
            AudioObservation.IDLE_OBSERVED)
        assertEquals(PedalPreflight.PROPERTY_NOT_VERIFIED, eligibleForFurtherInspection.pedal)
        assertEquals(AudioPreflight.ROUTE_PRIORITY_UNVERIFIED, eligibleForFurtherInspection.audio)
        assertEquals(PedalPreflight.NOT_AAOS, eligibleForFurtherInspection.copy(automotive = AuditFlag.NO).pedal)
        assertEquals(PedalPreflight.PERMISSION_ABSENT, eligibleForFurtherInspection.copy(permissionDefined = AuditFlag.NO).pedal)
        assertEquals(PedalPreflight.PERMISSION_NOT_GRANTED, eligibleForFurtherInspection.copy(permissionGranted = AuditFlag.NO).pedal)
        assertEquals(PedalPreflight.OBSERVATION_UNKNOWN, eligibleForFurtherInspection.copy(automotive = AuditFlag.UNKNOWN).pedal)
        assertEquals(AudioPreflight.BUSY, eligibleForFurtherInspection.copy(playback = AudioObservation.ACTIVE).audio)
        assertEquals(AudioPreflight.OBSERVATION_UNKNOWN, eligibleForFurtherInspection.copy(playback = AudioObservation.UNKNOWN).audio)
    }
}
