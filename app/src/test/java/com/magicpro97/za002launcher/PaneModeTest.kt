package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.magicpro97.za002launcher.domain.pane.paneModeLine

/**
 * Guards the pane route: freeform when the ROM really has it, else the unit's PiP window, else full
 * screen with the reason the probe reads. The unit's own flags are the real ones measured on
 * emulator-5554: 0x410200 for an activity that declares `android:supportsPictureInPicture`,
 * 0x310200 for com.android.settings, which does not.
 */
class PaneModeTest {

    private val pipFlags = 0x410200
    private val plainFlags = 0x310200

    @Test
    fun freeformWinsWhenTheRomTakesTheSwitch() {
        assertEquals(WINDOWING_MODE_FREEFORM to "freeform on", paneModeFor(true, true, pipFlags))
    }

    @Test
    fun pipWhenTheAppOptedIn() {
        assertEquals(WINDOWING_MODE_PINNED to "freeform off", paneModeFor(false, true, pipFlags))
        assertEquals("pip", paneModeName(WINDOWING_MODE_PINNED))
        assertEquals("freeform", paneModeName(WINDOWING_MODE_FREEFORM))
    }

    @Test
    fun fullScreenWithTheReasonWhenPipIsNotPossible() {
        val noFeature = paneModeFor(false, false, pipFlags)
        assertNull(noFeature.first)
        assertTrue(noFeature.second, noFeature.second.startsWith("freeform off no pip feature"))

        val noFlag = paneModeFor(false, true, plainFlags)
        assertNull(noFlag.first)
        // The flags ride along: what the probe reads off the car's own store app.
        assertEquals("freeform off no supportsPictureInPicture flags=0x310200", noFlag.second)

        assertNull(paneModeFor(false, true, null).first)
    }

    @Test
    fun modeLineCarriesRouteReasonAndRect() {
        assertEquals(
            "pane mode=pip why=ok rect=96,0,560,720",
            paneModeLine("pip", "ok", 96, 0, 560, 720),
        )
    }
}
