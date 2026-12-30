package com.magicpro97.za002launcher.domain.update

import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence

/** Only an explicit tapped, verified candidate can request ordinary external confirmation. */
internal data class VerifiedInstallEvidence(
    val generation: Long, val versionCode: Long, val signerSha256: String,
    val verifiedHash: Boolean, val verifiedFullPackage: Boolean,
)

internal fun dispatchStockConfirmation(
    observed: VerifiedInstallEvidence, currentGeneration: Long, installedVersion: Long, installedSigner: String?,
    explicitTap: Boolean, freshRealPark: () -> Boolean, installerAvailable: () -> Boolean,
    freshCandidate: () -> Boolean, foreground: () -> Boolean, launchConfirmation: () -> Boolean,
): Boolean {
    if (!explicitTap || observed.generation != currentGeneration || observed.versionCode <= installedVersion ||
        observed.signerSha256 != installedSigner || !observed.verifiedHash || !observed.verifiedFullPackage) return false
    if (!freshRealPark() || !installerAvailable() || !freshCandidate() || !freshRealPark() || !foreground()) return false
    return launchConfirmation()
}

/** Bound the existing READY expiry wait to every freshness deadline, not a coarse event.
 * Zero is unavailable. This is a projection only: no change to durable proof/consent. */
internal fun updateReadyEvidenceRemaining(admission: OptionalThermalEvidence.Admission,
    thermal: OptionalThermalEvidence.Snapshot, stableSince: Long, memoryAt: Long, parkAt: Long,
    nowMs: Long, wallMs: Long, expiresAtSeconds: Long, sameReady: Boolean,
): Long {
    if (!sameReady || !admission.permits(thermal, stableSince, nowMs) ||
        memoryAt <= 0 || memoryAt !in 0..nowMs || parkAt !in 0..nowMs ||
        !credibleUpdateWallMs(wallMs)) return 0
    val wallSeconds = wallMs / 1000
    if (expiresAtSeconds <= wallSeconds || expiresAtSeconds - wallSeconds > 30L * 24 * 3600) return 0
    return minOf(thermal.remainingAt(nowMs), 45_001 - (nowMs - memoryAt),
        USB_CAN_STALE_TIMEOUT_MS - (nowMs - parkAt), expiresAtSeconds * 1000 - wallMs).coerceAtLeast(0)
}
