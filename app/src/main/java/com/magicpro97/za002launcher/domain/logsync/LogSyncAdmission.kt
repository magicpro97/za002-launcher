package com.magicpro97.za002launcher.domain.logsync

internal const val LOG_SYNC_BATCH_INTERVAL_MS = 15 * 60_000L
internal const val LOG_SYNC_GRANT_MODES = 3 // Android documented READ (1) + WRITE (2) URI modes.

/** Local policy requires direct validated unmetered Wi-Fi, not merely no metering. */
internal data class DiagnosticWifiEvidence(
    val internet: Boolean,
    val validated: Boolean,
    val unmetered: Boolean,
    val notVpn: Boolean,
    val wifi: Boolean,
    val competingTransport: Boolean,
) {
    val permitted: Boolean get() = internet && validated && unmetered && notVpn && wifi && !competingTransport
}

/** Unsupported public satellite API is distinct from unknown support/evidence. */
internal fun satelliteBlocksDiagnosticWifi(supported: Boolean?, present: Boolean?): Boolean =
    when (supported) {
        false -> false
        true -> present != false
        null -> true
    }

/** No unknown input defaults true; each caller supplies current evidence. */
internal data class LogSyncEligibility(
    val optedIn: Boolean,
    val realFreshPark: Boolean,
    val stableNormalResources: Boolean,
    val validatedUnmetered: Boolean,
    val diskAvailable: Boolean,
    val currentOwnedGrant: Boolean,
    val sameDestinationGeneration: Boolean,
    val essentialWorkClear: Boolean,
) {
    val permitted: Boolean get() = optedIn && realFreshPark && stableNormalResources &&
        validatedUnmetered && diskAvailable && currentOwnedGrant &&
        sameDestinationGeneration && essentialWorkClear
}

internal fun canAcquireDiagnosticGrant(priorModes: Int, returnedModes: Int, persistable: Boolean): Boolean =
    priorModes == 0 && returnedModes and LOG_SYNC_GRANT_MODES == LOG_SYNC_GRANT_MODES && persistable

internal fun diagnosticModesToRelease(heldModes: Int, acquiredModes: Int): Int =
    heldModes and acquiredModes and LOG_SYNC_GRANT_MODES

/** A reboot with a lower elapsed time waits a fresh interval; no burst catch-up. */
internal fun nextDiagnosticBatchAt(now: Long, lastStarted: Long?): Long {
    require(now in 0..Long.MAX_VALUE - LOG_SYNC_BATCH_INTERVAL_MS)
    if (lastStarted == null) return now
    if (lastStarted !in 0..Long.MAX_VALUE - LOG_SYNC_BATCH_INTERVAL_MS || now < lastStarted)
        return now + LOG_SYNC_BATCH_INTERVAL_MS
    return lastStarted + LOG_SYNC_BATCH_INTERVAL_MS
}

/** Only a matching durable admission consumes the in-memory interval, never lease contention. */
internal fun admittedDiagnosticBatchNextAt(admittedAt: Long, persistedStart: Long?, sameGeneration: Boolean): Long? =
    if (sameGeneration && persistedStart == admittedAt) nextDiagnosticBatchAt(admittedAt, admittedAt) else null

internal data class DiagnosticStartup(val autoStart: Boolean, val paused: Boolean, val canExplicitlyResume: Boolean)

/** Durable settings guard precedes interactive consent changes; an unfinished mutation never revives a writer. */
internal fun restoreDiagnosticSession(
    persistedEnabled: Boolean,
    persistedPaused: Boolean,
    knownOwnedGrant: Boolean,
    ambiguousAttempt: Boolean,
    mutationGuard: Boolean,
): DiagnosticStartup {
    val needsReview = persistedPaused || ambiguousAttempt || mutationGuard || (persistedEnabled && !knownOwnedGrant)
    return DiagnosticStartup(
        autoStart = persistedEnabled && knownOwnedGrant && !needsReview,
        paused = needsReview,
        canExplicitlyResume = persistedEnabled && knownOwnedGrant && mutationGuard,
    )
}
