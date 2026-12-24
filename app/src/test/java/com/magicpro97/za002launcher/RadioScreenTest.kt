package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.magicpro97.za002launcher.data.mainScreen

/**
 * The radio button used to land on the radio's widget/skin picker because it took the first
 * MAIN+LAUNCHER match. The real package declares several, so the pick is a pure function of their
 * class names - pinned here with the names the vendor's own skins use.
 */
class RadioScreenTest {

    @Test
    fun picksTheRadioScreenOverItsSkinPicker() {
        val names = listOf(
            "com.hcn.autoradio.RadioSkinActivity",
            "com.hcn.autoradio.skins.SkinConfigActivity",
            "com.hcn.autoradio.RadioMainActivity",
        )
        assertEquals("com.hcn.autoradio.RadioMainActivity", mainScreen(names))
    }

    @Test
    fun picksTheRadioScreenWhenItComesFirst() {
        val names = listOf("com.hcn.autoradio.RadioMainActivity", "com.hcn.autoradio.WidgetActivity")
        assertEquals("com.hcn.autoradio.RadioMainActivity", mainScreen(names))
    }

    @Test
    fun fallsBackToTheOnlyActivityAndToNothing() {
        assertEquals("com.hcn.autoradio.SkinActivity", mainScreen(listOf("com.hcn.autoradio.SkinActivity")))
        assertNull(mainScreen(emptyList()))
    }
}
