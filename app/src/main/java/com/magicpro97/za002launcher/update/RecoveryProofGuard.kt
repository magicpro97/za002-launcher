package com.magicpro97.za002launcher.update

import com.magicpro97.za002launcher.domain.update.ReadyUpdateProof
import com.magicpro97.za002launcher.domain.update.UpdateConsent
import com.magicpro97.za002launcher.domain.update.UpdateHandoff

/** A delayed installed-file readback may only project/commit its exact current proof. */
internal fun recoveryProofStillCurrent(tokenCurrent: Boolean, current: UpdateConsent,
    proof: ReadyUpdateProof, handoff: UpdateHandoff, mutating: Boolean,
): Boolean = tokenCurrent && !mutating && current.generation == proof.generation &&
    current.readyProof == proof && current.handoff == handoff

internal fun sameRecoveryThermalEpoch(owner: Any?, epoch: Any?, currentOwner: Any?, currentEpoch: Any?): Boolean =
    owner != null && epoch != null && currentOwner === owner && currentEpoch === epoch
