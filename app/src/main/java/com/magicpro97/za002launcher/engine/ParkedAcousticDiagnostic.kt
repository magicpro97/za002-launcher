package com.magicpro97.za002launcher.engine

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.PARK_READY_MAX_AGE_MS
import com.magicpro97.za002launcher.domain.engine.EngineStyle
import com.magicpro97.za002launcher.domain.engine.EngineSynth
import com.magicpro97.za002launcher.domain.engine.SyntheticPreviewTarget
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import com.magicpro97.za002launcher.thermal.ThermalTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.sin

/** Diagnostic-only; never creates a driving source or EngineAudioRouteGrant. */
internal enum class AudioDiagnosticResult {
    READY, PRECONDITION, AUDIO_BUSY, ROUTE_UNVERIFIED, FOCUS_DENIED, SINK_FAILED,
    REVOKED, OBSERVATION_FAILED, WROTE_BOUNDED_PCM, CLEANUP_UNKNOWN, CANCELLED
}
/** Created only by the disclosed v4.1 one-test action; never stored or converted to a drive/route grant. */
internal enum class DiagnosticFocusConsent { DISCLOSED_ONE_PARKED_TEST }

internal enum class DiagnosticPhase { QUALIFYING, READY, RUNNING, STOPPING, CONFIRM, HEARD, NOT_HEARD, UNAVAILABLE }

internal data class DiagnosticCardState(val phase: DiagnosticPhase, val reason: AudioDiagnosticResult? = null)

internal fun diagnosticCompleted(result: AudioDiagnosticResult, stillQualified: Boolean, interrupted: Boolean) =
    if (result == AudioDiagnosticResult.WROTE_BOUNDED_PCM && stillQualified && !interrupted)
        DiagnosticCardState(DiagnosticPhase.CONFIRM)
    else DiagnosticCardState(DiagnosticPhase.UNAVAILABLE,
        if (result == AudioDiagnosticResult.WROTE_BOUNDED_PCM) AudioDiagnosticResult.REVOKED else result)

internal enum class DiagnosticRouteObservation { WAITING_MUTED, MATCHED, REJECTED }

internal data class DiagnosticEvidence(
    val nowMs: Long, val driving: DrivingSample?, val reversing: Boolean, val reverseEpoch: Long,
    val foregroundEpoch: Long?, val warningEpoch: Long, val stockEpoch: Long, val cameraAdasEpoch: Long,
    val cameraDemandEpoch: Long, val overlayEpoch: Long, val memoryEpoch: Long, val memoryTier: ThermalTier?, val memoryAt: Long,
    val thermal: OptionalThermalEvidence.Snapshot, val oemClear: Boolean,
) {
    fun qualified(): Boolean = nowMs >= 0 && !reversing && foregroundEpoch != null &&
        reverseEpoch >= 0 && warningEpoch >= 0 && warningEpoch and 1L == 0L && oemClear &&
        memoryTier == ThermalTier.NORMAL && memoryAt in 1..nowMs && nowMs - memoryAt < 35_000 &&
        driving?.let {
            it.gear == "P" && it.speedKmh == 0 && it.parkedConfirmed && it.parkReadyObserved &&
                it.parkGeneration > 0 && it.readyParkGeneration > 0 && it.atMs in 0..nowMs &&
                nowMs - it.atMs < PARK_READY_MAX_AGE_MS
        } == true
}

internal class DiagnosticTap private constructor(val start: DiagnosticEvidence,
    private val thermal: OptionalThermalEvidence.Admission) {
    fun permits(e: DiagnosticEvidence): Boolean = matches(e) && e.nowMs - start.nowMs < 2900L
    fun matches(e: DiagnosticEvidence): Boolean = confirmationAllowed(e) &&
        thermal.permits(e.thermal, thermal.stableSince, e.nowMs)

    /** After deliberate thermal release, confirmation is still local self-report for the same
     * freshly parked uninterrupted modal; never a source or route grant. */
    fun confirmationAllowed(e: DiagnosticEvidence): Boolean = e.qualified() && e.nowMs >= start.nowMs &&
        e.driving?.parkGeneration == start.driving?.parkGeneration &&
        e.driving?.readyParkGeneration == start.driving?.readyParkGeneration &&
        e.foregroundEpoch == start.foregroundEpoch && e.reverseEpoch == start.reverseEpoch &&
        e.warningEpoch == start.warningEpoch && e.stockEpoch == start.stockEpoch &&
        e.cameraAdasEpoch == start.cameraAdasEpoch && e.cameraDemandEpoch == start.cameraDemandEpoch &&
        e.overlayEpoch == start.overlayEpoch && e.memoryEpoch == start.memoryEpoch

    companion object {
        fun capture(e: DiagnosticEvidence): DiagnosticTap? {
            if (!e.qualified()) return null
            val thermal = e.thermal.admit(e.thermal.normalSince ?: return null, e.nowMs, 60_000) ?: return null
            return DiagnosticTap(e, thermal)
        }
    }
}

/** Intentional cleanup denies further writes but does not imply unexpected audio loss.
 * External revocation still latches through cleanup until all platform cleanup returns. */
internal class DiagnosticAudioFence {
    private enum class Phase { OPEN, CLEANING, CLOSED }
    private data class Snapshot(val phase: Phase = Phase.OPEN, val reason: AudioDiagnosticResult? = null)
    private val current = AtomicReference(Snapshot())
    fun denied(): Boolean = current.get().let { it.phase != Phase.OPEN || it.reason != null }
    fun cleaning(): Boolean = current.get().phase != Phase.OPEN
    fun reason(): AudioDiagnosticResult? = current.get().reason
    fun unexpectedlyRevoked(): Boolean = reason() != null
    fun revoke(reason: AudioDiagnosticResult): Boolean {
        while (true) {
            val old = current.get()
            if (old.phase == Phase.CLOSED || old.reason != null) return false
            if (current.compareAndSet(old, old.copy(reason = reason))) return true
        }
    }
    fun beginCleanup() {
        current.updateAndGet { if (it.phase == Phase.OPEN) it.copy(phase = Phase.CLEANING) else it }
    }
    fun endCleanup() {
        current.updateAndGet { it.copy(phase = Phase.CLOSED) }
    }
}

/** Single admitted worker only. Warmup MUST remain muted; MATCHED is observational, not a priority grant. */
internal interface DiagnosticAudio {
    fun preflight(): AudioDiagnosticResult
    fun requestFocus(consent: DiagnosticFocusConsent, admit: () -> Boolean): Boolean
    fun openMuted(admit: () -> Boolean): Boolean
    fun writeSilence(): Boolean
    fun observedRouteAndIsolation(): DiagnosticRouteObservation
    fun unmuteQuiet(admit: () -> Boolean): Boolean
    fun writeAudible(pcm: ShortArray, admit: () -> Boolean): Boolean
    fun unexpectedInvalidation(): Boolean
    fun release()
}

/** Shared actual write boundary, after DSP and immediately before the native write.
 * A previously observed matched route/config is never a write permit. */
internal inline fun writeIfIsolated(
    observe: () -> DiagnosticRouteObservation, admit: () -> Boolean,
    alive: () -> Boolean, submit: () -> Boolean,
): Boolean = alive() && observe() == DiagnosticRouteObservation.MATCHED &&
    admit() && alive() && submit() && alive()

/** One absolute 2.9s submission budget, leaving 100ms for bounded queue/tail cleanup.
 * No retry after rejection/loss; muted route setup is part of the same attempt and deadline. */
internal suspend fun runParkedDiagnostic(tap: DiagnosticTap, consent: DiagnosticFocusConsent?, read: () -> DiagnosticEvidence,
    audio: DiagnosticAudio, pace: suspend (Long) -> Unit): AudioDiagnosticResult {
    val execution = currentCoroutineContext()
    val synth = EngineSynth()
    val pcm = ShortArray(EngineSynth.CHUNK_SAMPLES)
    var lastNow = tap.start.nowMs
    var writes = 0
    var lastMatches = true
    fun safe(): Boolean {
        execution.ensureActive()
        val e = read()
        if (e.nowMs < lastNow) { lastMatches = false; return false }
        lastNow = e.nowMs
        lastMatches = tap.matches(e)
        return lastMatches && e.nowMs - tap.start.nowMs < 2900L
    }
    fun expired() = lastNow - tap.start.nowMs >= 2900L
    fun terminalObserved(): AudioDiagnosticResult {
        if (!lastMatches || writes <= 0 || audio.unexpectedInvalidation() ||
            audio.observedRouteAndIsolation() != DiagnosticRouteObservation.MATCHED ||
            audio.unexpectedInvalidation()) return AudioDiagnosticResult.REVOKED
        // Deadline has ended submission, not observation: recheck exact vehicle/foreground
        // token after the final platform read without granting another write.
        execution.ensureActive()
        val e = read()
        return if (e.nowMs >= lastNow && tap.matches(e) && !audio.unexpectedInvalidation())
            AudioDiagnosticResult.WROTE_BOUNDED_PCM else AudioDiagnosticResult.REVOKED
    }
    fun finish() = if (expired() && lastMatches && writes > 0) terminalObserved() else AudioDiagnosticResult.REVOKED
    suspend fun attempt(): AudioDiagnosticResult {
        val approvedConsent = consent ?: return AudioDiagnosticResult.PRECONDITION
        if (approvedConsent != DiagnosticFocusConsent.DISCLOSED_ONE_PARKED_TEST || !safe()) return AudioDiagnosticResult.PRECONDITION
        val preflight = audio.preflight()
        if (preflight != AudioDiagnosticResult.READY) return preflight
        if (!safe()) return finish()
        if (!audio.requestFocus(approvedConsent, ::safe)) return AudioDiagnosticResult.FOCUS_DENIED
        if (!safe()) return finish()
        if (!audio.openMuted(::safe)) return AudioDiagnosticResult.SINK_FAILED
        var matched = false
        for (i in 0 until 10) {
            if (!safe()) return finish()
            if (!audio.writeSilence()) return AudioDiagnosticResult.SINK_FAILED
            pace(20)
            if (!safe()) return finish()
            when (audio.observedRouteAndIsolation()) {
                DiagnosticRouteObservation.MATCHED -> { matched = true; break }
                DiagnosticRouteObservation.REJECTED -> return AudioDiagnosticResult.ROUTE_UNVERIFIED
                DiagnosticRouteObservation.WAITING_MUTED -> Unit
            }
        }
        if (!matched) return AudioDiagnosticResult.ROUTE_UNVERIFIED
        if (!safe()) return finish()
        if (!audio.unmuteQuiet(::safe)) return AudioDiagnosticResult.ROUTE_UNVERIFIED
        while (writes < 145) {
            if (!safe()) return finish()
            if (audio.observedRouteAndIsolation() != DiagnosticRouteObservation.MATCHED)
                return AudioDiagnosticResult.REVOKED
            val elapsed = (lastNow - tap.start.nowMs).toDouble() / 2900L
            synth.fill(pcm, SyntheticPreviewTarget(sin(PI * elapsed).coerceIn(0.0, 1.0), 20, EngineStyle.SPORT))
            if (!safe()) return finish()
            if (!audio.writeAudible(pcm, ::safe)) return AudioDiagnosticResult.REVOKED
            writes++
            if (!safe()) return finish()
            pace(20)
        }
        return terminalObserved()
    }
    var cleanupFailed = false
    val result = try {
        attempt()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        AudioDiagnosticResult.OBSERVATION_FAILED
    } finally {
        pcm.fill(0)
        synth.reset()
        try { audio.release() } catch (cancelled: CancellationException) { throw cancelled }
          catch (_: RuntimeException) { cleanupFailed = true }
    }
    return when {
        cleanupFailed -> AudioDiagnosticResult.CLEANUP_UNKNOWN
        result == AudioDiagnosticResult.WROTE_BOUNDED_PCM && audio.unexpectedInvalidation() -> AudioDiagnosticResult.REVOKED
        else -> result
    }
}
