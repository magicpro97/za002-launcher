package com.magicpro97.za002launcher.domain

import org.junit.Assert.*
import org.junit.Test

class HomeEditPolicyTest {
    private val focus = HomeEditFocus(1) { 1L }
    private val park = DrivingSample("P", 0, true, 100L, parkGeneration = 1L)
    private fun token(sample: DrivingSample? = park, now: Long = 100L,
                      reverse: Boolean = false, fake: Boolean = false,
                      owner: Long = 1, overlay: Boolean = false, stock: Boolean = false,
                      reverseGen: Long = 0, overlayGen: Long = 0, stockGen: Long = 0) =
        homeEditEpoch(sample, now, reverse, fake, owner, overlay, stock,
            reverseGen, overlayGen, stockGen, true)

    @Test fun onlyFreshRealParkAllowsEdit() {
        assertNotNull(token())
        assertNull(token(sample = null))
        assertNull(token(sample = park.copy(gear = "D")))
        assertNull(token(sample = park.copy(speedKmh = 1)))
        assertNull(token(sample = park.copy(parkedConfirmed = false)))
        assertNull(token(sample = park.copy(parkGeneration = 0L)))
        assertNull(token(now = 99))
        assertNull(token(now = 5100))
        assertNotNull(token(now = 5099))
        assertNull(token(reverse = true))
        assertNull(token(fake = true))
        assertNull(token(owner = 0))
        assertNull(token(overlay = true))
        assertNull(token(stock = true))
    }

    @Test fun cancellationAndParkRestorationRequireNewGesture() {
        val original = token()!!
        val p = HomeEditPermit(original)
        assertTrue(p.active(original))
        p.cancel()
        assertFalse(p.active(original))
        assertFalse(p.submit(original, focus))
        val second = HomeEditPermit(original)
        val resumed = token(sample = park.copy(parkGeneration = 2))
        assertFalse(second.active(resumed))
        assertFalse(second.submit(resumed, focus))
        assertTrue(HomeEditPermit(resumed!!).submit(resumed, focus))
    }

    @Test fun queuedWriteCannotSurviveFocusLossAndReturnOrDismissal() {
        val original = token()!!
        var focusGeneration: Long? = 1
        val captured = HomeEditFocus(1) { focusGeneration }
        val p = HomeEditPermit(original)
        assertTrue(p.submit(original, captured))
        assertTrue(p.visible(original))
        focusGeneration = null
        assertFalse(p.admitWrite(original))
        focusGeneration = 3
        assertFalse(p.admitWrite(original))
        val fresh = HomeEditPermit(original)
        assertTrue(fresh.submit(original, HomeEditFocus(3) { focusGeneration }))
        fresh.cancel()
        assertFalse(fresh.admitWrite(original))
    }

    @Test fun submittedWriteRechecksEpochAtStorageAdmissionAndCannotRepeat() {
        val original = token()!!
        val p = HomeEditPermit(original)
        assertTrue(p.submit(original, focus))
        assertFalse(p.submit(original, focus))
        assertTrue(p.admitWrite(original))
        assertFalse(p.admitWrite(null))
        assertFalse(p.admitWrite(token(reverseGen = 2)))
        assertFalse(p.admitWrite(token(overlayGen = 2)))
        assertFalse(p.admitWrite(token(stockGen = 2)))
        assertFalse(p.admitWrite(token(owner = 2)))
        assertFalse(p.admitWrite(token(sample = park.copy(parkGeneration = 2))))
    }
}
