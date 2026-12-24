package com.magicpro97.za002launcher

import com.hcn.autocan.hiworld.gm.air.AIR
import org.junit.Assert.assertEquals
import org.junit.Test
import com.magicpro97.za002launcher.data.climate.airBroadcastFields
import com.magicpro97.za002launcher.data.diagnostics.AIR_SCAN_ACTIONS
import com.magicpro97.za002launcher.data.diagnostics.airScanChannel
import com.magicpro97.za002launcher.data.diagnostics.airText

/**
 * The scan's summary line is only worth reading if each action lands on its own counter: a channel
 * that folded into another would hide the one producer the car actually uses.
 */
class AirScanTest {

    @Test
    fun eachCandidateActionHasItsOwnCounter() {
        assertEquals("airinfo", airScanChannel("ACTION_AIR_INFO"))
        assertEquals("airctrl", airScanChannel("action.hcn.air.control"))
        assertEquals("outdoortemp", airScanChannel("hcn.air.outdoor_temp"))
        assertEquals("outdoortempshow", airScanChannel("ACTION_OUTDOOR_TEMP_DATA"))
        assertEquals("mcu", airScanChannel("android.mcu.device.action.ACC"))
        assertEquals("other", airScanChannel("com.example.unknown"))
        assertEquals(null, airScanChannel(null))
    }

    @Test
    fun everyListedActionMapsToAKnownCounter() {
        val unknown = AIR_SCAN_ACTIONS.filter { airScanChannel(it) == "other" }
        assertEquals(emptyList<String>(), unknown)
    }

    @Test
    fun emptyFrameStillPrintsItsShape() {
        assertEquals("ac=0 left=null right=null fan=0 flow=0", airText(AIR()))
        assertEquals("air=null", airText(null))
    }

    @Test
    fun intentWithoutExtrasYieldsNoFields() {
        assertEquals(emptyMap<String, String>(), airBroadcastFields(null))
    }
}
