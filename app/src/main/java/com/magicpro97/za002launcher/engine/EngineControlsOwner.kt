package com.magicpro97.za002launcher.engine

import android.os.SystemClock
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.AlertSounds
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.PARK_READY_MAX_AGE_MS
import com.magicpro97.za002launcher.domain.drivingState
import com.magicpro97.za002launcher.domain.engine.EngineAudioRouteGrant
import com.magicpro97.za002launcher.domain.engine.EngineInput
import com.magicpro97.za002launcher.domain.engine.EnginePolicy
import com.magicpro97.za002launcher.domain.engine.EnginePreferenceAction
import com.magicpro97.za002launcher.domain.engine.EnginePreferences
import com.magicpro97.za002launcher.thermal.ThermalTier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A supported platform adapter may supply these read-only capabilities only under existing access.
 * Ordinary AudioManager status and the current B15 USB field cannot supply either proof.
 */
internal data class EngineActualProof(val source: EngineInput? = null, val route: EngineAudioRouteGrant? = null)

internal fun engineAdmissionRemaining(now: Long, readyAt: Long, sourceAt: Long, routeAt: Long,
    memoryAt: Long, thermalRemaining: Long): Long {
    fun remaining(at: Long, maxAge: Long) =
        if (at in 0..now) (maxAge - (now - at)).coerceAtLeast(0L) else 0L
    return minOf(remaining(readyAt, PARK_READY_MAX_AGE_MS), remaining(sourceAt, EnginePolicy.MAX_AGE_MS),
        remaining(routeAt, EnginePolicy.MAX_AGE_MS), remaining(memoryAt, 35_000L), thermalRemaining)
}

internal data class EngineTapEpoch(val readyPark: Long, val reverse: Long, val proof: Any,
    val foreground: Long, val warning: Long, val stock: Long, val cameraAdas: Long) {
    fun matches(current: EngineTapEpoch?) = current != null && readyPark == current.readyPark &&
        reverse == current.reverse && proof === current.proof && foreground == current.foreground &&
        warning == current.warning && stock == current.stock && cameraAdas == current.cameraAdas
}

internal data class EngineDriveTap(val epoch: EngineTapEpoch, val thermal: OptionalThermalEvidence.Admission)

@Singleton
internal class EngineControlsOwner @Inject constructor(
    audit: AndroidEngineCapabilityAudit,
    private val preferences: EnginePreferenceStore,
    private val driving: DrivingLock,
    private val gear: GearSource,
    private val resources: ResourceManager,
    private val detect: DetectGate,
    private val stock: Stock360Handover,
    private val warnings: AlertSounds,
) {
    val processObservation = audit.lastProcessObservation
    // No authorized production source/route provider exists. A future supported adapter
    // must be composed here after separate review; never promote audit metadata into proof.
    private val actualProof = MutableStateFlow(EngineActualProof())
    val proof = actualProof.asStateFlow()
    private val _confirmedPreferences = MutableStateFlow<EnginePreferences?>(null)
    val confirmedPreferences = _confirmedPreferences.asStateFlow()
    val drivingSamples = driving.driving
    val reverseChanges = gear.reverseChanges

    fun parked(now: Long = SystemClock.elapsedRealtime()): Boolean =
        driving.driving.value.drivingState(now, gear.reversing) == DrivingState.PARKED

    /** Real parked + READY qualification, no UI/sim/GPS fallback. */
    fun parkedReady(now: Long = SystemClock.elapsedRealtime()): Boolean = driving.driving.value?.let {
        !gear.reversing && it.gear == "P" && it.speedKmh == 0 && it.parkedConfirmed &&
            it.parkGeneration > 0 && it.parkReadyObserved && it.readyParkGeneration > 0 &&
            it.atMs in 0..now && now - it.atMs < PARK_READY_MAX_AGE_MS
    } == true

    private fun remaining(now: Long): Long {
        val p = proof.value
        val source = p.source ?: return 0
        val route = p.route ?: return 0
        val thermal = detect.optionalThermal.changes.value
        val normalSince = thermal.normalSince ?: return 0
        val ready = driving.driving.value ?: return 0
        if (!(source.verified && source.sourceEpoch > 0 && source.normalized.isFinite() &&
            source.normalized in 0.0..1.0 && route.qualified(now) && parkedReady(now) &&
            resources.pressure.value == ThermalTier.NORMAL && resources.lastMemorySampleAtMs > 0 &&
            thermal.admit(normalSince, now, 60_000) != null && !stock.blocked() &&
            !detect.engineInterruption.value.blocked &&
            warnings.engineWarningVeto.permits(warnings.engineWarningVeto.generation))) return 0
        return engineAdmissionRemaining(now, ready.atMs, source.acceptedAtMs, route.atMs,
            resources.lastMemorySampleAtMs, thermal.remainingAt(now))
    }

    fun canToggleDrive(now: Long = SystemClock.elapsedRealtime()): Boolean = remaining(now) > 0

    /** Only collected for a positive source/route candidate. Every existing transition
     * invalidates stale visibility; a single cancellable deadline covers silent expiry. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun driveVisibility(): Flow<Boolean> = merge(
        proof.map { Unit }, drivingSamples.map { Unit }, reverseChanges.map { Unit },
        resources.pressure.map { Unit }, resources.memorySampleAtMs.map { Unit },
        detect.optionalThermal.changes.map { Unit }, stock.changes.map { Unit },
        detect.engineInterruption.map { Unit },
        warnings.engineWarningVeto.changes.map { Unit },
    ).transformLatest {
        val ms = remaining(SystemClock.elapsedRealtime())
        emit(ms > 0)
        if (ms > 0) { delay(ms); emit(false) }
    }.distinctUntilChanged()

    private fun tapEpoch(foreground: () -> Long?): EngineTapEpoch? {
        val focus = foreground() ?: return null
        val ready = driving.driving.value?.readyParkGeneration ?: return null
        val cameraAdas = detect.engineInterruption.value.takeUnless { it.blocked } ?: return null
        return EngineTapEpoch(ready, gear.reverseGeneration, proof.value, focus,
            warnings.engineWarningVeto.generation, stock.changes.value, cameraAdas.generation)
    }

    /** Called synchronously in the click handler, never after scheduling an IO mutation. */
    fun captureDriveTap(foreground: () -> Long?): EngineDriveTap? {
        val epoch = tapEpoch(foreground) ?: return null
        val t = detect.optionalThermal.changes.value
        val thermal = t.admit(t.normalSince ?: return null, SystemClock.elapsedRealtime(), 60_000) ?: return null
        if (!canToggleDrive() || !epoch.matches(tapEpoch(foreground))) return null
        return EngineDriveTap(epoch, thermal)
    }

    suspend fun loadPreferences() {
        if (parked()) _confirmedPreferences.value = preferences.load()
    }

    /** One HOME/Settings preference mutation only after fresh source+route and real parked gate. No playback. */
    suspend fun toggleDrive(tap: EngineDriveTap, foreground: () -> Long?) {
        fun qualifies(): Boolean {
            val t = detect.optionalThermal.changes.value
            val since = t.normalSince ?: return false
            val now = SystemClock.elapsedRealtime()
            return tap.epoch.matches(tapEpoch(foreground)) && canToggleDrive(now) &&
                tap.thermal.permits(t, since, now) && tap.epoch.matches(tapEpoch(foreground))
        }
        if (!qualifies()) return
        val result = preferences.mutate(EnginePreferenceAction.ToggleDrive, ::qualifies)
        if (result != null && qualifies()) _confirmedPreferences.value = result
    }
}
