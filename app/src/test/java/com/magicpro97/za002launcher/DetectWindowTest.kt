package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.detect.launcherWindowLine
import com.magicpro97.za002launcher.detect.paneText
import com.magicpro97.za002launcher.detect.windowStateLine
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the overlay/window log lines: who asked, whether the launcher was up, which pane rect.
 * The Rect itself is an android.jar stub in JVM tests, so only the null/none branches go through
 * the Rect overloads and the coordinate format is pinned on [paneText] directly.
 */
class DetectWindowTest {

    @Test
    fun anOverlayLineNamesTheTriggerAndTheLauncherState() {
        assertEquals(
            "win overlay=add trigger=test launcher=foreground pane=none",
            windowStateLine("add", "test", launcherVisible = true, pane = null),
        )
        assertEquals(
            "win overlay=remove trigger=stop launcher=hidden pane=none",
            windowStateLine("remove", "stop", launcherVisible = false, pane = null),
        )
    }

    @Test
    fun theLauncherLineNamesTheEventAndThePane() {
        assertEquals("win launcher=foreground pane=none", launcherWindowLine("foreground", null))
        assertEquals("win launcher=hidden pane=none", launcherWindowLine("hidden", null))
        assertEquals("96,0,560,720", paneText(96, 0, 560, 720))
    }
}
