package com.magicpro97.za002launcher.update

import com.magicpro97.za002launcher.domain.update.FullUpdatePackageVerifier
import com.magicpro97.za002launcher.domain.update.unavailableUpdateVerifier
import java.security.PublicKey
import javax.inject.Inject
import javax.inject.Singleton

/** Deliberately unavailable in this draft: no authorized stable feed trust root or full verifier. */
@Singleton
internal class UpdaterTrust @Inject constructor() {
    val publicKey: PublicKey? = null
    val fullVerifier: FullUpdatePackageVerifier = unavailableUpdateVerifier
    val verifierAvailable: Boolean = false
    val configured: Boolean get() = publicKey != null && verifierAvailable
}
