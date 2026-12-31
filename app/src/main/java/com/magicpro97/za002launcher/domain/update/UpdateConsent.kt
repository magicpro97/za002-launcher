package com.magicpro97.za002launcher.domain.update

/** Persisted as one byte in schema 6. Keep ordinal values stable. */
internal enum class UpdateRecovery { AVAILABLE, PENDING, SPENT }

/** Local policy snapshot, no URI or other capability is inferred from consent alone. */
internal data class UpdateConsent(
    val enabled: Boolean = false,
    val generation: Long = 0,
    val guard: Boolean = false,
    val source: String? = null,
    val ownedRead: Boolean = false,
    val lastCheckMs: Long? = null,
    val acceptedSequence: Long = 0,
    val lastAttemptedHash: String? = null,
    val attemptedSequence: Long = 0,
    val attemptedVersion: Long = 0,
    val attemptRetryable: Boolean = false,
    val lastCheckWallMs: Long? = null,
    val lastBootCount: Int? = null,
    val readyProof: ReadyUpdateProof? = null,
    val handoff: UpdateHandoff? = null,
    val ledgerUnknown: Boolean = false,
    val authorizedPublisher: String? = null,
    val recovery: UpdateRecovery = UpdateRecovery.AVAILABLE,
) {
    val usable: Boolean get() = enabled && !guard && !ledgerUnknown && source != null && generation > 0
    val handoffPending: Boolean get() = handoff != null
    fun publisherBound(fingerprint: String?): Boolean = !ledgerUnknown && fingerprint != null &&
        fingerprint == authorizedPublisher && fingerprint.length == 64 && fingerprint.all { it in '0'..'9' || it in 'a'..'f' }
    fun publisherAuthorized(fingerprint: String?): Boolean = usable && publisherBound(fingerprint)
}

/** A settings mutation must reach durable storage before any external grant change. */
internal fun guardedUpdateMutation(previous: UpdateConsent, persist: (UpdateConsent) -> Boolean): UpdateConsent? {
    if (previous.generation == Long.MAX_VALUE) return null
    val generation = previous.generation + 1
    val guarded = previous.copy(generation = generation, guard = true, recovery = UpdateRecovery.SPENT,
        readyProof = if (previous.handoffPending) previous.readyProof?.copy(generation = generation) else null)
    return guarded.takeIf(persist)
}

internal fun shouldReleaseUpdateRead(owned: Boolean, heldRead: Boolean, overlapping: Boolean, known: Boolean): Boolean =
    known && owned && heldRead && !overlapping

internal fun updateCheckAdmission(state: UpdateConsent, nowMs: Long, persist: (UpdateConsent) -> Boolean): UpdateConsent? {
    if (!state.usable || !updateCheckDue(nowMs, state.lastCheckMs)) return null
    return state.copy(lastCheckMs = nowMs).takeIf(persist)
}

/** Anti-rollback high-water plus one explicitly retryable immutable attempt, never A/B/A. */
internal fun admitUpdateCandidate(state: UpdateConsent, manifest: VerifiedUpdateManifest,
    persist: (UpdateConsent) -> Boolean): UpdateConsent? {
    val retry = state.attemptRetryable && state.lastAttemptedHash == manifest.sha256 &&
        state.attemptedVersion == manifest.versionCode && state.attemptedSequence == manifest.releaseSequence
    val newer = manifest.releaseSequence > state.attemptedSequence && manifest.versionCode > state.attemptedVersion &&
        state.lastAttemptedHash != manifest.sha256
    if (!state.usable || manifest.releaseSequence <= state.acceptedSequence || (!retry && !newer)) return null
    return state.copy(lastAttemptedHash = manifest.sha256, attemptedSequence = manifest.releaseSequence,
        attemptedVersion = manifest.versionCode, attemptRetryable = false, readyProof = null).takeIf(persist)
}

internal data class ReadyUpdateProof(val generation: Long, val metadata: String, val signatureBase64: String)

internal fun credibleUpdateWallMs(value: Long) = value in 1_577_836_800_000L..4_102_444_800_000L

/** Only an interrupted source read with observed network loss can reopen this window. */
internal fun UpdateConsent.afterUpdateRead(networkInterrupted: Boolean, transientHash: String? = null): UpdateConsent {
    if (!usable || handoffPending || readyProof != null || lastCheckMs == null || authorizedPublisher == null ||
        (transientHash != null && transientHash != lastAttemptedHash)) return this
    // Non-network transient failures remain eligible only on the next regular daily check.
    return copy(attemptRetryable = attemptRetryable || transientHash != null,
        recovery = if (networkInterrupted && recovery == UpdateRecovery.AVAILABLE) UpdateRecovery.PENDING else recovery)
}

internal fun updateCheckDue(state: UpdateConsent, elapsedMs: Long, wallMs: Long, bootCount: Int?): Boolean =
    dailyUpdateDue(state, elapsedMs, wallMs, bootCount) ||
        (state.recovery == UpdateRecovery.PENDING && state.usable && !state.handoffPending &&
            state.readyProof == null && elapsedMs >= 0 && credibleUpdateWallMs(wallMs) &&
            state.lastCheckWallMs?.let { credibleUpdateWallMs(it) && wallMs >= it } == true)

/** Same boot: monotonic. Confirmed different boot: credible wall elapsed, no catch-up. */
private fun dailyUpdateDue(state: UpdateConsent, elapsedMs: Long, wallMs: Long, bootCount: Int?): Boolean {
    if (elapsedMs < 0 || !credibleUpdateWallMs(wallMs)) return false
    val previous = state.lastCheckMs ?: return true
    val previousWall = state.lastCheckWallMs ?: return updateCheckDue(elapsedMs, previous)
    if (!credibleUpdateWallMs(previousWall) || wallMs < previousWall) return false
    if (bootCount != null && state.lastBootCount != null && bootCount > state.lastBootCount)
        return wallMs - previousWall >= UPDATE_CHECK_INTERVAL_MS
    // Unknown or same boot: wall jumps never bypass monotonic elapsed.
    return updateCheckDue(elapsedMs, previous) && wallMs - previousWall >= UPDATE_CHECK_INTERVAL_MS
}

internal fun updateCheckAdmission(state: UpdateConsent, elapsedMs: Long, wallMs: Long, bootCount: Int?,
    persist: (UpdateConsent) -> Boolean): UpdateConsent? {
    if (!state.usable || state.readyProof != null || state.handoffPending ||
        !updateCheckDue(state, elapsedMs, wallMs, bootCount)) return null
    // Spending a reconnect never slides the daily anchor or grants a second reconnect.
    val next = if (dailyUpdateDue(state, elapsedMs, wallMs, bootCount))
        state.copy(lastCheckMs = elapsedMs, lastCheckWallMs = wallMs, lastBootCount = bootCount,
            recovery = UpdateRecovery.AVAILABLE)
    else state.copy(recovery = UpdateRecovery.SPENT)
    return next.takeIf(persist)
}


internal enum class HandoffPhase { PREPARED, DISPATCHING, RETURNED }

/** Historical signed proof time is for installed readback only; not a new installation authorization. */
internal data class UpdateHandoff(
    val phase: HandoffPhase,
    val verifiedAtSeconds: Long,
    val priorVersion: Long,
    val priorSigner: String,
    val candidateHash: String,
)

internal enum class HandoffRecovery { INSTALLED_IDENTITY_MATCH, ENDED_WITHOUT_INSTALL, UNRESOLVED }

internal fun classifyHandoffRecovery(
    handoff: UpdateHandoff, candidate: VerifiedUpdateManifest, installedVersion: Long, installedSigner: String,
): HandoffRecovery {
    if (candidate.sha256 != handoff.candidateHash || candidate.signerSha256 != handoff.priorSigner ||
        installedSigner != handoff.priorSigner || !updateManifestFresh(candidate, handoff.verifiedAtSeconds))
        return HandoffRecovery.UNRESOLVED
    if (installedVersion == candidate.versionCode) return HandoffRecovery.INSTALLED_IDENTITY_MATCH
    if (installedVersion != handoff.priorVersion) return HandoffRecovery.UNRESOLVED
    return if (handoff.phase == HandoffPhase.PREPARED || handoff.phase == HandoffPhase.RETURNED)
        HandoffRecovery.ENDED_WITHOUT_INSTALL else HandoffRecovery.UNRESOLVED
}

internal enum class ReadReleaseDecision { PRESERVE, ALREADY_ABSENT, BLOCKED, RELEASE }

internal fun updateReadReleaseDecision(owned: Boolean, heldRead: Boolean, overlapping: Boolean,
    known: Boolean, freshPark: Boolean): ReadReleaseDecision = when {
    !owned || overlapping -> ReadReleaseDecision.PRESERVE
    !known -> ReadReleaseDecision.BLOCKED
    !heldRead -> ReadReleaseDecision.ALREADY_ABSENT
    !freshPark -> ReadReleaseDecision.BLOCKED
    else -> ReadReleaseDecision.RELEASE
}
