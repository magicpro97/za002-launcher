package com.magicpro97.za002launcher.engine

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.CameraDemand
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import com.magicpro97.za002launcher.thermal.ThermalTier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ParkedAcousticDiagnosticTest {
    private val thermal = OptionalThermalEvidence()
    private val thermalOwner = thermal.begin()
    private fun evidence(now: Long = 61000): DiagnosticEvidence {
        // Tick continuous affirmative thermal observations for 60s through current time.
        for (at in 1000L..now step 1000L) thermalOwner.publish(ThermalTier.NORMAL, at)
        return DiagnosticEvidence(now, DrivingSample("P", 0, true, now, 1, true, 2),
            false, 0, 1, 0, 0, 0, 0, 0, 0, ThermalTier.NORMAL, now,
            thermal.changes.value, true)
    }

    @Test fun onlyFreshParkReadyNormalAndExplicitCurrentTap() {
        val e = evidence()
        assertNotNull(DiagnosticTap.capture(e))
        assertNull(DiagnosticTap.capture(e.copy(foregroundEpoch = null)))
        assertNull(DiagnosticTap.capture(e.copy(driving = e.driving?.copy(readyParkGeneration = 0))))
        assertNull(DiagnosticTap.capture(e.copy(memoryTier = ThermalTier.REDUCED)))
        assertNull(DiagnosticTap.capture(e.copy(oemClear = false)))
        assertNull(DiagnosticTap.capture(e.copy(reversing = true)))
        assertNull(DiagnosticTap.capture(e.copy(nowMs = e.nowMs + 500)))
        val tap = requireNotNull(DiagnosticTap.capture(e))
        assertFalse(tap.permits(e.copy(cameraAdasEpoch = 2)))
        assertFalse(tap.permits(e.copy(memoryEpoch = 2)))
        assertFalse(tap.permits(e.copy(cameraDemandEpoch = 2)))
        assertFalse(tap.permits(e.copy(warningEpoch = 2)))
        assertFalse(tap.permits(e.copy(foregroundEpoch = 3)))
        assertFalse(tap.permits(e.copy(nowMs = e.nowMs - 1)))
    }

    @Test fun pendingSideBeforeDemandAndRapidOverlayRecoveryInvalidateTap() {
        val bridge = CameraPreviewBridge()
        val e = evidence()
        fun read() = e.copy(overlayEpoch = bridge.overlayChanges.value.generation,
            oemClear = !bridge.overlayChanges.value.blocked)
        val tap = requireNotNull(DiagnosticTap.capture(read()))
        bridge.requestedSideOverlay = SideCamOverlay.LEFT
        assertEquals(CameraDemand.Idle, bridge.cameraDemand)
        assertFalse(bridge.homeCovered.value)
        assertNull(DiagnosticTap.capture(read()))
        assertFalse(tap.permits(read()))
        bridge.requestedSideOverlay = SideCamOverlay.NONE
        assertFalse(tap.permits(read()))
        for (set in listOf<(Boolean) -> Unit>(
            { bridge.fullScreen360Open = it },
            { bridge.setHomeCovered(it) },
        )) {
            val fresh = requireNotNull(DiagnosticTap.capture(read()))
            set(true); set(false)
            assertFalse(fresh.permits(read()))
        }
    }

    @Test fun finalBoundaryRejectsNewPlaybackOrModeAfterRender() {
        var writes = 0
        var configs = 1
        var normal = true
        fun observe() = if (configs == 1 && normal) DiagnosticRouteObservation.MATCHED
            else DiagnosticRouteObservation.REJECTED
        assertEquals(DiagnosticRouteObservation.MATCHED, observe()) // before DSP
        configs = 2 // public configuration changes during DSP
        assertFalse(writeIfIsolated(::observe, { true }, { true }) { writes++; true })
        assertEquals(0, writes)
        configs = 1
        normal = false
        assertFalse(writeIfIsolated(::observe, { true }, { true }) { writes++; true })
        normal = true
        assertFalse(writeIfIsolated(::observe, { false }, { true }) { writes++; true })
        assertTrue(writeIfIsolated(::observe, { true }, { true }) { writes++; true })
        assertEquals(1, writes)
    }

    @Test fun confirmationOnlyAfterCleanCompletedCurrentTap() {
        val e = evidence()
        val tap = requireNotNull(DiagnosticTap.capture(e))
        assertEquals(DiagnosticPhase.CONFIRM, diagnosticCompleted(AudioDiagnosticResult.WROTE_BOUNDED_PCM,
            tap.matches(e), false).phase)
        for (result in AudioDiagnosticResult.entries.filter { it != AudioDiagnosticResult.WROTE_BOUNDED_PCM }) {
            assertEquals(DiagnosticPhase.UNAVAILABLE, diagnosticCompleted(result, true, false).phase)
        }
        assertEquals(DiagnosticPhase.UNAVAILABLE, diagnosticCompleted(AudioDiagnosticResult.WROTE_BOUNDED_PCM,
            false, false).phase)
        assertEquals(DiagnosticPhase.UNAVAILABLE, diagnosticCompleted(AudioDiagnosticResult.WROTE_BOUNDED_PCM,
            true, true).phase)
        assertTrue(tap.confirmationAllowed(e.copy(thermal = OptionalThermalEvidence.Snapshot(null, null, -1))))
        assertFalse(tap.confirmationAllowed(e.copy(foregroundEpoch = 3)))
        assertFalse(tap.confirmationAllowed(e.copy(driving = e.driving?.copy(readyParkGeneration = 3))))
        assertFalse(tap.confirmationAllowed(e.copy(overlayEpoch = 2)))
    }

    private class Sink : DiagnosticAudio {
        var preflight = AudioDiagnosticResult.READY
        var focus = true
        var route = true
        var open = true
        var alive = true
        var warmWrites = 0
        var audibleWrites = 0
        var released = 0
        var duringPreflight: (() -> Unit)? = null
        var extraAudio = false
        var unexpectedLoss = false
        var beforeFocus: (() -> Unit)? = null
        var beforeWrite: (() -> Unit)? = null
        var duringWrite: (() -> Unit)? = null
        var failRelease = false
        var duringRelease: (() -> Unit)? = null
        var focusRequests = 0
        var peak = 0
        override fun preflight(): AudioDiagnosticResult = preflight.also { duringPreflight?.invoke() }
        override fun requestFocus(consent: DiagnosticFocusConsent, admit: () -> Boolean): Boolean {
            beforeFocus?.invoke()
            return admit() && focus.also { focusRequests++ }
        }
        override fun openMuted(admit: () -> Boolean) = admit() && open
        override fun writeSilence() = true.also { warmWrites++ }
        override fun observedRouteAndIsolation() = if (route && alive && !extraAudio) DiagnosticRouteObservation.MATCHED else DiagnosticRouteObservation.REJECTED
        override fun unmuteQuiet(admit: () -> Boolean) = admit() && alive
        override fun writeAudible(pcm: ShortArray, admit: () -> Boolean): Boolean {
            beforeWrite?.invoke()
            return writeIfIsolated(::observedRouteAndIsolation, admit, { alive }) {
                peak = maxOf(peak, pcm.maxOf { kotlin.math.abs(it.toInt()) })
                audibleWrites++
                duringWrite?.invoke()
                true
            }
        }
        override fun unexpectedInvalidation() = unexpectedLoss
        override fun release() { released++; duringRelease?.invoke(); if (failRelease) error("fixture cleanup") }
    }

    @Test fun absentExplicitDisclosedFocusConsentNeverRequestsFocus() = runBlocking {
        val e = evidence()
        val sink = Sink()
        val result = runParkedDiagnostic(requireNotNull(DiagnosticTap.capture(e)), null, { e }, sink) {}
        assertEquals(AudioDiagnosticResult.PRECONDITION, result)
        assertEquals(0, sink.focusRequests)
        assertEquals(0, sink.warmWrites)
        assertEquals(0, sink.audibleWrites)
        assertEquals(1, sink.released)
    }

    @Test fun finalPaceAudioLossOrExtraConfigNeverConfirmsCompleted() = runBlocking {
        val e = evidence()
        for (invalidate in listOf<(Sink) -> Unit>(
            { it.alive = false }, { it.extraAudio = true }, { it.unexpectedLoss = true },
        )) {
            val sink = Sink()
            var now = e.nowMs
            fun read() = e.copy(nowMs = now, driving = e.driving?.copy(atMs = now))
            val result = runParkedDiagnostic(requireNotNull(DiagnosticTap.capture(read())),
                DiagnosticFocusConsent.DISCLOSED_ONE_PARKED_TEST, ::read, sink) { ms ->
                now += ms
                if (now - e.nowMs >= 2900) invalidate(sink)
            }
            assertTrue(sink.audibleWrites > 0)
            assertEquals(1, sink.released)
            assertEquals(AudioDiagnosticResult.REVOKED, result)
            assertEquals(DiagnosticPhase.UNAVAILABLE, diagnosticCompleted(result, true, false).phase)
        }
    }

    @Test fun deliberateCleanupIsNotUnexpectedRevocation() {
        val clean = DiagnosticAudioFence()
        assertFalse(clean.denied())
        clean.beginCleanup()
        assertTrue(clean.denied())
        assertFalse(clean.unexpectedlyRevoked())
        clean.endCleanup()
        assertFalse(clean.revoke(AudioDiagnosticResult.FOCUS_DENIED))
        assertFalse(clean.unexpectedlyRevoked())
        val duringCleanup = DiagnosticAudioFence()
        duringCleanup.beginCleanup()
        assertTrue(duringCleanup.revoke(AudioDiagnosticResult.AUDIO_BUSY))
        duringCleanup.endCleanup()
        assertTrue(duringCleanup.unexpectedlyRevoked())
        val revoked = DiagnosticAudioFence()
        assertTrue(revoked.revoke(AudioDiagnosticResult.AUDIO_BUSY))
        revoked.beginCleanup()
        revoked.endCleanup()
        assertTrue(revoked.unexpectedlyRevoked())
        assertEquals(AudioDiagnosticResult.AUDIO_BUSY, revoked.reason())
    }

    @Test fun noAudibleWriteBeforeRouteAndFocusOrOnTransientRevocation() = runBlocking {
        val e = evidence()
        var now = e.nowMs
        var epoch = e.warningEpoch
        val bridge = CameraPreviewBridge()
        fun read() = e.copy(nowMs = now, driving = e.driving?.copy(atMs = now), warningEpoch = epoch,
            overlayEpoch = bridge.overlayChanges.value.generation, oemClear = !bridge.overlayChanges.value.blocked)
        suspend fun run(sink: Sink): AudioDiagnosticResult {
            now = e.nowMs; epoch = e.warningEpoch
            return runParkedDiagnostic(requireNotNull(DiagnosticTap.capture(read())),
                DiagnosticFocusConsent.DISCLOSED_ONE_PARKED_TEST, ::read, sink) { now += it }
        }
        val denied = Sink().apply { focus = false }
        assertEquals(AudioDiagnosticResult.FOCUS_DENIED, run(denied))
        assertEquals(0, denied.audibleWrites)
        assertEquals(1, denied.released)
        val expired = Sink().apply { duringPreflight = { now += 3000 } }
        assertEquals(AudioDiagnosticResult.REVOKED, run(expired))
        assertEquals(0, expired.focusRequests)
        assertEquals(0, expired.audibleWrites)
        val staleFocus = Sink().apply { beforeFocus = { epoch += 2 } }
        assertEquals(AudioDiagnosticResult.FOCUS_DENIED, run(staleFocus))
        assertEquals(0, staleFocus.focusRequests)
        assertEquals(0, staleFocus.audibleWrites)
        val staleWrite = Sink().apply { beforeWrite = { epoch += 2 } }
        assertEquals(AudioDiagnosticResult.REVOKED, run(staleWrite))
        assertEquals(0, staleWrite.audibleWrites)
        val pendingOverlay = Sink().apply {
            beforeWrite = {
                bridge.requestedSideOverlay = SideCamOverlay.LEFT
                bridge.requestedSideOverlay = SideCamOverlay.NONE
            }
        }
        assertEquals(AudioDiagnosticResult.REVOKED, run(pendingOverlay))
        assertEquals(0, pendingOverlay.audibleWrites)
        assertEquals(1, pendingOverlay.released)
        val addedPlayback = Sink().apply { beforeWrite = { extraAudio = true } }
        assertEquals(AudioDiagnosticResult.REVOKED, run(addedPlayback))
        assertEquals(0, addedPlayback.audibleWrites)
        assertEquals(1, addedPlayback.released)
        val unknown = Sink().apply { route = false }
        assertEquals(AudioDiagnosticResult.ROUTE_UNVERIFIED, run(unknown))
        assertEquals(0, unknown.audibleWrites)
        assertTrue(unknown.warmWrites in 1..10)
        assertEquals(1, unknown.released)
        val rollback = Sink().apply { duringWrite = { now -= 100 } }
        assertEquals(AudioDiagnosticResult.REVOKED, run(rollback))
        assertEquals(1, rollback.audibleWrites)
        assertEquals(1, rollback.released)
        val warning = Sink().apply { duringWrite = { epoch += 2 } }
        assertEquals(AudioDiagnosticResult.REVOKED, run(warning))
        assertEquals(1, warning.audibleWrites)
        assertEquals(1, warning.released)
        val good = Sink()
        assertEquals(AudioDiagnosticResult.WROTE_BOUNDED_PCM, run(good))
        assertTrue(good.audibleWrites in 1..145)
        assertTrue(now - e.nowMs <= 3000)
        assertEquals(1, good.released)
        assertTrue(good.peak in 1..656)
        val lateLoss = Sink().apply { duringRelease = { unexpectedLoss = true } }
        assertEquals(AudioDiagnosticResult.REVOKED, run(lateLoss))
        assertEquals(1, lateLoss.released)
        val cleanup = Sink().apply { failRelease = true; focus = false }
        assertEquals(AudioDiagnosticResult.CLEANUP_UNKNOWN, run(cleanup))
        assertEquals(1, cleanup.released)
    }
}
