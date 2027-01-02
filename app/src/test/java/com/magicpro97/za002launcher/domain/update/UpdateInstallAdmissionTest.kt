package com.magicpro97.za002launcher.domain.update

import org.junit.Assert.*
import org.junit.Test

class UpdateInstallAdmissionTest {
    private val signer = "a".repeat(64)
    private val evidence = VerifiedInstallEvidence(4, 402, signer, true, true)
    @Test fun fakeInstallerNeverCalledOnStaleTapOrParkLostDuringReverification() {
        var calls = 0
        var parked = true
        assertFalse(dispatchStockConfirmation(evidence, 5, 401, signer, true, { true }, { true }, { true }, { true }, { calls++; true }))
        assertFalse(dispatchStockConfirmation(evidence, 4, 401, signer, false, { true }, { true }, { true }, { true }, { calls++; true }))
        assertFalse(dispatchStockConfirmation(evidence, 4, 401, signer, true, { parked }, { true }, { parked = false; true }, { true }, { calls++; true }))
        assertFalse(dispatchStockConfirmation(evidence, 4, 401, signer, true, { true }, { false }, { true }, { true }, { calls++; true }))
        assertFalse(dispatchStockConfirmation(evidence, 4, 401, signer, true, { true }, { true }, { true }, { false }, { calls++; true }))
        assertEquals(0, calls)
        assertTrue(dispatchStockConfirmation(evidence, 4, 401, signer, true, { true }, { true }, { true }, { true }, { calls++; true }))
        assertEquals(1, calls)
    }
}
