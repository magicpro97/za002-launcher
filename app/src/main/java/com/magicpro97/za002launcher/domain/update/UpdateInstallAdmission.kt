package com.magicpro97.za002launcher.domain.update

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
