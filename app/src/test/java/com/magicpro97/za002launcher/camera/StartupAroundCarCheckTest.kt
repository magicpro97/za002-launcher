package com.magicpro97.za002launcher.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupAroundCarCheckTest {

    @Test
    fun activatesInParkOrLowSpeedAndSkipsHighSpeed() {
        val check = StartupAroundCarCheck(windowMs = 12_000L)

        // Too fast on wake -> does not activate
        val fast = check.onLauncherStartOrScreenOn(gear = "D", speedKmh = 22f, nowMs = 1_000L)
        assertFalse(fast.active)

        // Parked -> activates
        val parked = check.onLauncherStartOrScreenOn(gear = "P", speedKmh = 0f, nowMs = 2_000L)
        assertTrue(parked.active)

        // Low speed <= 10 km/h -> activates
        val check2 = StartupAroundCarCheck()
        val slow = check2.onLauncherStartOrScreenOn(gear = "D", speedKmh = 8f, nowMs = 3_000L)
        assertTrue(slow.active)
    }

    @Test
    fun autoDismissesAbove15KmhAndOnUserDismiss() {
        val check = StartupAroundCarCheck()
        check.onLauncherStartOrScreenOn(gear = "P", speedKmh = 0f, nowMs = 1_000L)
        assertTrue(check.state.active)

        val stillActive = check.onTick(gear = "D", speedKmh = 12f, nowMs = 3_000L)
        assertTrue(stillActive.active)

        val dismissed = check.onTick(gear = "D", speedKmh = 16f, nowMs = 4_000L)
        assertFalse(dismissed.active)
        assertEquals(StartupCheckDismissReason.SPEED_EXCEEDED, dismissed.lastDismissReason)

        // User dismiss
        check.onLauncherStartOrScreenOn(gear = "P", speedKmh = 0f, nowMs = 5_000L)
        val userClosed = check.onUserDismiss()
        assertFalse(userClosed.active)
        assertEquals(StartupCheckDismissReason.USER_DISMISSED, userClosed.lastDismissReason)
    }

    @Test
    fun yieldsImmediatelyToReverseGearAndOemHandover() {
        val check = StartupAroundCarCheck()
        check.onLauncherStartOrScreenOn(gear = "P", speedKmh = 0f, nowMs = 1_000L)
        assertTrue(check.state.active)

        val onReverse = check.onTick(gear = "R", speedKmh = 0f, nowMs = 1_100L, ultraCloseAlertActive = true)
        assertFalse("Must immediately yield to Reverse even if <50cm alert active", onReverse.active)
        assertEquals(StartupCheckDismissReason.REVERSE_OR_OEM_HANDOVER, onReverse.lastDismissReason)

        // Blocked by Stock360Handover on startup
        val blocked = check.onLauncherStartOrScreenOn(gear = "P", speedKmh = 0f, nowMs = 2_000L, handoverBlocked = true)
        assertFalse(blocked.active)
        assertEquals(StartupCheckDismissReason.REVERSE_OR_OEM_HANDOVER, blocked.lastDismissReason)
    }

    @Test
    fun holdsOpenPastTimeoutWhileUltraCloseAlertActive() {
        val check = StartupAroundCarCheck(windowMs = 12_000L)
        check.onLauncherStartOrScreenOn(gear = "P", speedKmh = 0f, nowMs = 1_000L)

        // At 15s with <50cm obstacle still present -> stays open
        val held = check.onTick(gear = "P", speedKmh = 0f, nowMs = 16_000L, ultraCloseAlertActive = true)
        assertTrue(held.active)
        assertTrue(held.ultraCloseAlertActive)

        // Once obstacle clears past timeout -> auto-dismisses
        val done = check.onTick(gear = "P", speedKmh = 0f, nowMs = 17_000L, ultraCloseAlertActive = false)
        assertFalse(done.active)
        assertEquals(StartupCheckDismissReason.TIMEOUT, done.lastDismissReason)
    }
}
