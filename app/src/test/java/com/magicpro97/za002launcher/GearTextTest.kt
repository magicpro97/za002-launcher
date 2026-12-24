package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.gearText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pins the gear letters to the vendor's own table (Util.smali, `gearDisp`). The codes are what
 * AutoCan writes into Settings.System `key_can_gear`, so a wrong letter here is a wrong letter on
 * the dash: -1 is AutoCan's "invaluable" and must print as a dash, not as a number.
 */
class GearTextTest {

    @Test
    fun lettersMatchTheVendorTable() {
        assertEquals("N", gearText(0))
        assertEquals("D", gearText(100))
        assertEquals("P", gearText(101))
        assertEquals("R", gearText(102))
        assertEquals("S", gearText(103))
        assertEquals("L", gearText(104))
    }

    @Test
    fun invaluablePrintsADash() {
        assertNull(gearText(-1))
    }

    @Test
    fun manualGearsKeepTheirNumber() {
        assertEquals("1", gearText(1))
        assertEquals("6", gearText(6))
    }
}
