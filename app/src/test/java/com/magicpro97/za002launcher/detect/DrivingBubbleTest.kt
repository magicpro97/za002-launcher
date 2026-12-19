package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingBubbleTest {

    private fun decide(
        dismissed: Boolean = false,
        launcherForeground: Boolean = false,
        reversing: Boolean = false,
        canDrawOverlays: Boolean = true,
    ) = decideDrivingBubble(dismissed, launcherForeground, reversing, canDrawOverlays)

    @Test
    fun showsBubbleWhileLauncherIsBackground() {
        assertTrue(decide().visible)
    }

    @Test
    fun hidesBubbleWhileLauncherIsForeground() {
        assertFalse(decide(launcherForeground = true).visible)
    }

    @Test
    fun hidesBubbleWhileReversing() {
        assertFalse(decide(reversing = true).visible)
    }

    @Test
    fun showsBubbleAgainWhenReverseEndsInBackground() {
        assertFalse(decide(reversing = true).visible)
        assertTrue(decide(reversing = false).visible)
    }

    @Test
    fun staysHiddenWithoutOverlayPermission() {
        assertFalse(decide(canDrawOverlays = false).visible)
    }

    @Test
    fun dismissedBubbleStaysHiddenUntilLauncherIsForegroundAgain() {
        assertFalse(decide(dismissed = true).visible)
        val reset = decide(dismissed = true, launcherForeground = true)
        assertFalse(reset.visible)
        assertFalse(reset.dismissed)
        assertTrue(decide(dismissed = reset.dismissed).visible)
    }
}
