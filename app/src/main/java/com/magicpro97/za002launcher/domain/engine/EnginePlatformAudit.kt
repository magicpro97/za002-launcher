package com.magicpro97.za002launcher.domain.engine

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class AuditFlag { YES, NO, UNKNOWN }
internal enum class AudioObservation { ACTIVE, IDLE_OBSERVED, UNKNOWN }
internal enum class PedalPreflight { NOT_AAOS, PERMISSION_ABSENT, PERMISSION_NOT_GRANTED, PROPERTY_NOT_VERIFIED, OBSERVATION_UNKNOWN }
internal enum class AudioPreflight { BUSY, ROUTE_PRIORITY_UNVERIFIED, OBSERVATION_UNKNOWN }

/** A process-start snapshot. No positive output or source authorization can be inferred from it. */
internal data class EnginePlatformAudit(
    val automotive: AuditFlag, val permissionDefined: AuditFlag, val permissionGranted: AuditFlag,
    val playback: AudioObservation,
) {
    val pedal: PedalPreflight get() = when {
        automotive == AuditFlag.NO -> PedalPreflight.NOT_AAOS
        automotive != AuditFlag.YES -> PedalPreflight.OBSERVATION_UNKNOWN
        permissionDefined == AuditFlag.NO -> PedalPreflight.PERMISSION_ABSENT
        permissionDefined != AuditFlag.YES -> PedalPreflight.OBSERVATION_UNKNOWN
        permissionGranted == AuditFlag.NO -> PedalPreflight.PERMISSION_NOT_GRANTED
        permissionGranted != AuditFlag.YES -> PedalPreflight.OBSERVATION_UNKNOWN
        else -> PedalPreflight.PROPERTY_NOT_VERIFIED
    }
    val audio: AudioPreflight get() = when (playback) {
        AudioObservation.ACTIVE -> AudioPreflight.BUSY
        AudioObservation.IDLE_OBSERVED -> AudioPreflight.ROUTE_PRIORITY_UNVERIFIED
        AudioObservation.UNKNOWN -> AudioPreflight.OBSERVATION_UNKNOWN
    }
}


/** One optional process audit. Platform failures are UNKNOWN; journal failure is a terminal drop. */
internal class EngineCapabilityAuditRunner(
    private val scope: CoroutineScope,
    private val read: () -> EnginePlatformAudit,
    private val log: (EnginePlatformAudit) -> Unit,
) {
    private val started = AtomicBoolean(false)
    private val observation = MutableStateFlow<EnginePlatformAudit?>(null)
    val lastProcessObservation = observation.asStateFlow()

    fun start(): Job? {
        if (!started.compareAndSet(false, true)) return null
        return scope.launch {
            val audit = try {
                read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                // Bound failures outside individual platform checks too, including packageManager.
                EnginePlatformAudit(AuditFlag.UNKNOWN, AuditFlag.UNKNOWN, AuditFlag.UNKNOWN, AudioObservation.UNKNOWN)
            }
            ensureActive()
            observation.value = audit
            try {
                log(audit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                // Local categorical result remains available; no retry or alternate output.
            }
        }
    }
}
