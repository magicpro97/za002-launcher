package com.magicpro97.za002launcher.engine

import android.content.Context
import android.os.SystemClock
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.AlertSounds
import com.magicpro97.za002launcher.detect.CameraDemand
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.domain.PARK_READY_MAX_AGE_MS
import com.magicpro97.za002launcher.thermal.ProcessThermalMonitor
import com.magicpro97.za002launcher.thermal.ThermalDemand
import com.magicpro97.za002launcher.thermal.ThermalDemandOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/** Parked modal-only diagnostic owner. No startup, drive preference, normal preview or HOME binding. */
@Singleton
internal class ParkedAcousticDiagnosticOwner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scope: CoroutineScope,
    private val driving: DrivingLock,
    private val gear: GearSource,
    private val resources: ResourceManager,
    private val detect: DetectGate,
    private val bridge: CameraPreviewBridge,
    private val stock: Stock360Handover,
    private val warnings: AlertSounds,
    private val thermal: ProcessThermalMonitor,
) {
    private val current = AtomicReference<Session?>(null)
    private val attempted = AtomicBoolean(false)
    private val _lastResult = MutableStateFlow<AudioDiagnosticResult?>(null)
    val lastResult = _lastResult.asStateFlow()
    private val _heard = MutableStateFlow<Boolean?>(null)
    val heard = _heard.asStateFlow()

    private fun read(foreground: Long?): DiagnosticEvidence {
        val now = SystemClock.elapsedRealtime()
        val camera = detect.engineInterruption.value
        val demand = bridge.cameraDemandChanges.value
        val overlay = bridge.overlayChanges.value
        val memory = resources.memoryQualification.value
        val warning = warnings.engineWarningVeto.generation
        return DiagnosticEvidence(now, driving.driving.value, gear.reversing, gear.reverseGeneration,
            foreground, warning, stock.changes.value, camera.generation, demand.generation, overlay.generation,
            memory.epoch, maxOf(memory.tier, resources.pressure.value), resources.lastMemorySampleAtMs,
            detect.optionalThermal.changes.value, !camera.blocked && demand.demand == CameraDemand.Idle &&
                stock.cameraIdle() && !stock.blocked() && !detect.launcherHoldingCamera0 &&
                !overlay.blocked)
    }

    /** Approved modal closes on actual focus/lifecycle/visibility loss immediately.
     * Opening qualifies existing thermal and read-only audio observations, no focus/track or queued tap. */
    fun prepare(foreground: () -> Long?): Session? {
        if (attempted.get()) return null
        val epoch = foreground() ?: return null
        if (!read(epoch).qualified()) return null
        val session = Session(epoch, foreground)
        if (!current.compareAndSet(null, session)) return null
        if (!session.startQualification()) { session.close(); return null }
        return session
    }

    internal inner class Session(private val initialForeground: Long, private val foreground: () -> Long?) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val _card = MutableStateFlow(DiagnosticCardState(DiagnosticPhase.QUALIFYING))
        val card = _card.asStateFlow()
        private val used = AtomicBoolean(false)
        private val worker = AtomicReference<Job?>(null)
        private var qualification: Job? = null
        private var probeJob: Job? = null
        private var thermalHandle: ThermalDemandOwner.Handle? = null
        private var preparedAudio: AndroidParkedDiagnosticAudio? = null
        private var preparedTap: DiagnosticTap? = null
        private var readyAt = 0L
        private var confirmTap: DiagnosticTap? = null
        private fun evidence() = read(foreground().takeIf { !closed.get() && it == initialForeground })

        @OptIn(ExperimentalCoroutinesApi::class)
        @Synchronized internal fun startQualification(): Boolean {
            if (!evidence().qualified()) return false
            thermalHandle = thermal.open(ThermalDemand.ENGINE_DIAGNOSTIC, true)
            // Demand-scoped existing transitions + one-shot deadline for silent READY expiry.
            qualification = scope.launch(start = CoroutineStart.LAZY) {
                val ended = withTimeoutOrNull(90_000L) {
                    merge(driving.driving.map { Unit }, gear.reverseChanges.map { Unit },
                        resources.memoryQualification.map { Unit }, resources.memorySampleAtMs.map { Unit },
                        detect.engineInterruption.map { Unit }, bridge.cameraDemandChanges.map { Unit },
                        stock.changes.map { Unit }, bridge.overlayChanges.map { Unit },
                        warnings.engineWarningVeto.changes.map { Unit }, detect.optionalThermal.changes.map { Unit })
                        .collectLatest {
                            val e = evidence()
                            checkModal(e)
                            if (closed.get()) return@collectLatest
                            val ready = e.driving ?: return@collectLatest
                            val ms = minOf(PARK_READY_MAX_AGE_MS - (e.nowMs - ready.atMs),
                                35_000L - (e.nowMs - e.memoryAt),
                                e.thermal.remainingAt(e.nowMs).takeIf { it > 0 } ?: Long.MAX_VALUE)
                            delay(ms.coerceAtLeast(1))
                            checkModal(evidence())
                        }
                }
                if (ended == null) fail(AudioDiagnosticResult.REVOKED)
            }
            qualification?.invokeOnCompletion {
                if (!closed.get()) fail(AudioDiagnosticResult.REVOKED)
            }
            return qualification?.start() == true && !closed.get()
        }

        @Synchronized private fun checkModal(e: DiagnosticEvidence) {
            if (closed.get()) return
            if (!e.qualified()) { fail(AudioDiagnosticResult.REVOKED); return }
            when (_card.value.phase) {
                DiagnosticPhase.QUALIFYING -> if (probeJob == null)
                    DiagnosticTap.capture(e)?.let(::startProbe)
                DiagnosticPhase.READY -> if (!preparedStillValid(e)) fail(AudioDiagnosticResult.REVOKED)
                DiagnosticPhase.CONFIRM -> if (confirmTap?.confirmationAllowed(e) != true)
                    fail(AudioDiagnosticResult.REVOKED)
                else -> Unit
            }
        }

        private fun preparedStillValid(e: DiagnosticEvidence): Boolean =
            readyAt > 0 && e.nowMs >= readyAt && e.nowMs - readyAt < 30_000L &&
                preparedTap?.matches(e) == true && preparedAudio?.invalidated?.value == null &&
                preparedAudio != null

        /** Once per modal, only when real thermal admission is ready. Read-only route/idle
         * observation with a bounded callback lease; no focus/track, no retries. */
        @Synchronized private fun startProbe(tap: DiagnosticTap) {
            if (probeJob != null || closed.get()) return
            val job = scope.launch(start = CoroutineStart.LAZY) {
                var audio: AndroidParkedDiagnosticAudio? = null
                var retained = false
                try {
                    val candidate = AndroidParkedDiagnosticAudio(context)
                    audio = candidate
                    val result = candidate.prepareObserved()
                    if (result != AudioDiagnosticResult.READY) { fail(result); return@launch }
                    synchronized(this@Session) {
                        val now = evidence()
                        if (!closed.get() && !used.get() && tap.matches(now) && candidate.invalidated.value == null) {
                            preparedAudio = candidate
                            preparedTap = tap
                            readyAt = now.nowMs
                            retained = true
                            _card.value = DiagnosticCardState(DiagnosticPhase.READY)
                        }
                    }
                    if (!retained) { fail(AudioDiagnosticResult.REVOKED); return@launch }
                    val invalid = withTimeoutOrNull(30_000L) { candidate.invalidated.filterNotNull().first() }
                    if (!used.get()) fail(invalid ?: AudioDiagnosticResult.REVOKED)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    fail(AudioDiagnosticResult.OBSERVATION_FAILED)
                } finally {
                    // Transfer occurs atomically at the explicit tap. Otherwise this job owns cleanup.
                    val owns = synchronized(this@Session) {
                        val stillOwned = !retained || preparedAudio === audio
                        if (stillOwned) { preparedAudio = null; preparedTap = null }
                        stillOwned
                    }
                    if (owns) try { audio?.release() } catch (_: RuntimeException) {
                        _card.value = DiagnosticCardState(DiagnosticPhase.UNAVAILABLE, AudioDiagnosticResult.CLEANUP_UNKNOWN)
                    }
                }
            }
            probeJob = job
            job.invokeOnCompletion { if (closed.get()) clearIfIdle() }
            job.start()
        }

        @Synchronized fun ready(): Boolean = !closed.get() && !used.get() &&
            _card.value.phase == DiagnosticPhase.READY && preparedStillValid(evidence())

        /** Explicit immediate tap only. Capture synchronously and transfer one prepared adapter. */
        @OptIn(ExperimentalCoroutinesApi::class)
        @Synchronized fun start(consent: DiagnosticFocusConsent): Boolean {
            if (consent != DiagnosticFocusConsent.DISCLOSED_ONE_PARKED_TEST) return false
            val e = evidence()
            if (!ready() || !preparedStillValid(e)) return false
            val tap = DiagnosticTap.capture(e) ?: return false
            val audio = preparedAudio ?: return false
            if (closed.get() || !used.compareAndSet(false, true) || !attempted.compareAndSet(false, true)) return false
            preparedAudio = null
            preparedTap = null
            probeJob?.cancel()
            _card.value = DiagnosticCardState(DiagnosticPhase.RUNNING)
            _lastResult.value = null
            _heard.value = null
            // ATOMIC enters the worker's cleanup even when cancelled before dispatch. It still
            // checks cancellation/current admission before any audio side effect.
            val job = scope.launch(start = CoroutineStart.ATOMIC) {
                var result = AudioDiagnosticResult.CANCELLED
                try {
                    result = runParkedDiagnostic(tap, consent, ::evidence, audio, ::delay)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    result = AudioDiagnosticResult.OBSERVATION_FAILED
                } finally {
                    complete(tap, result)
                }
            }
            worker.set(job)
            job.invokeOnCompletion { if (closed.get()) clearIfIdle() }
            return true
        }

        @Synchronized private fun complete(tap: DiagnosticTap, result: AudioDiagnosticResult) {
            // Audio cleanup has completed before this point; check original modal/park/epochs
            // before intentionally releasing the thermal lease (which invalidates thermal evidence).
            val still = !closed.get() && tap.matches(evidence())
            val completed = diagnosticCompleted(result, still, closed.get())
            _lastResult.value = completed.reason ?: result
            thermalHandle?.close()
            thermalHandle = null
            if (completed.phase == DiagnosticPhase.CONFIRM) {
                confirmTap = tap
                _card.value = completed
            } else {
                _card.value = completed
                closeInternal(completed.reason ?: AudioDiagnosticResult.REVOKED, cancelWorker = false)
            }
        }

        @Synchronized fun canConfirm(): Boolean = !closed.get() &&
            _card.value.phase == DiagnosticPhase.CONFIRM && confirmTap?.confirmationAllowed(evidence()) == true

        @Synchronized fun confirm(heard: Boolean) {
            if (!canConfirm()) return
            _heard.value = heard
            _card.value = DiagnosticCardState(if (heard) DiagnosticPhase.HEARD else DiagnosticPhase.NOT_HEARD)
            // Self-report is only process-local, never writes any preference or grant.
            closed.set(true)
            qualification?.cancel()
            clearIfIdle()
        }

        private fun fail(reason: AudioDiagnosticResult) = closeInternal(reason, cancelWorker = true)

        override fun close() = closeInternal(AudioDiagnosticResult.CANCELLED, cancelWorker = true)

        @Synchronized private fun closeInternal(reason: AudioDiagnosticResult, cancelWorker: Boolean) {
            if (!closed.compareAndSet(false, true)) return
            val active = worker.get()
            _card.value = if (active != null && !active.isCompleted && cancelWorker)
                DiagnosticCardState(DiagnosticPhase.STOPPING)
            else DiagnosticCardState(DiagnosticPhase.UNAVAILABLE, reason)
            qualification?.cancel()
            probeJob?.cancel()
            thermalHandle?.close()
            thermalHandle = null
            if (cancelWorker) active?.cancel()
            clearIfIdle()
        }

        @Synchronized private fun clearIfIdle() {
            if (closed.get() && worker.get()?.isCompleted != false && probeJob?.isCompleted != false)
                current.compareAndSet(this, null)
        }
    }
}
