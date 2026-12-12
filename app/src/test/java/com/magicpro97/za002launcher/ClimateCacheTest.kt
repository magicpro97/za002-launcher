package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** The cached frame is one pref string; a field that silently shifted would show the wrong temperature. */
class ClimateCacheTest {

    @Test
    fun roundTripsAFullFrame() {
        val frame = ClimateState(acOn = true, leftTemp = "22.5", rightTemp = "24", fanLevel = 3, airFlow = 2)
        assertEquals(frame, decodeClimate(encodeClimate(frame)))
        assertEquals("true|22.5|24|3|2", encodeClimate(frame))
    }

    @Test
    fun keepsDashesEmpty() {
        assertEquals(ClimateState(), decodeClimate(null))
        assertEquals(ClimateState(), decodeClimate(""))
        assertEquals(ClimateState(), decodeClimate("true|22.5"))
        assertEquals(ClimateState(), decodeClimate(encodeClimate(ClimateState())))
    }

    @Test
    fun survivesOneFieldMissing() {
        // A car that reports a temperature but no fan level, the shape a partial frame takes here.
        assertEquals(ClimateState(acOn = false, leftTemp = "18"), decodeClimate("false|18|?|?|?"))
    }
}
