package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.parking.mcuFlag
import com.magicpro97.za002launcher.domain.speed.resolveCanSpeed
import com.magicpro97.za002launcher.domain.climate.tempText
import com.hcn.autocan.hiworld.gm.air.AIR
import com.hcn.autocan.hiworld.gm.air.AirParcel
import com.hcn.autocan.hiworld.gm.air.AirWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for CAN speed gating, climate merging, `AIR` Parcelable wire round-trip (including
 * `acFlag`), and `CanAccessibilityService` text parsing.
 */
class CanSignalsLogicTest {

    @Test
    fun parkingFlagSkipsUnknownExtrasAndAcceptsVendorEncodings() {
        for (raw in listOf(true, 1, -1, "1", " TRUE ", "On")) assertEquals(true, mcuFlag(raw))
        for (raw in listOf(false, 0, "0", "false", " OFF ")) assertEquals(false, mcuFlag(raw))
        for (raw in listOf(null, 1L, "2", "unknown")) assertNull(mcuFlag(raw))
    }

    @Test
    fun temperaturePrefersTrimmedVendorText() {
        assertEquals("LO", tempText(" LO ", 18f))
        assertEquals("22,5", tempText("22,5", 23f))
    }

    @Test
    fun temperatureFallsBackToPositiveDegreesWithOneDecimal() {
        assertEquals("23.0", tempText(" ", 23f))
        assertEquals("22.6", tempText(null, 22.56f))
        assertNull(tempText(null, 0f))
        assertNull(tempText("", -1f))
    }

    @Test
    fun resolveCanSpeedDropsStaticVf3ZeroWhenSpeedShowIsZero() {
        assertNull(resolveCanSpeed(rawSpeed = 0, speedShow = 0))
        assertNull(resolveCanSpeed(rawSpeed = -1, speedShow = 1))
        assertNull(resolveCanSpeed(rawSpeed = null, speedShow = 1))
    }

    @Test
    fun resolveCanSpeedAcceptsVerifiedZeroOrPositiveSpeed() {
        assertEquals(0, resolveCanSpeed(rawSpeed = 0, speedShow = 1))
        assertEquals(0, resolveCanSpeed(rawSpeed = 0, speedShow = null))
        assertEquals(42, resolveCanSpeed(rawSpeed = 42, speedShow = 0))
        assertEquals(65, resolveCanSpeed(rawSpeed = 65, speedShow = 1))
    }

    @Test
    fun climateStateEmptyAndMergePreservesKnownFields() {
        val empty = ClimateState()
        assertTrue(empty.isEmpty())

        val first = ClimateState(acOn = true, leftTemp = "22.5", fanLevel = 3)
        assertFalse(first.isEmpty())

        val merged = first.mergeWith(ClimateState(rightTemp = "24.0", airFlow = 2))
        assertEquals(
            ClimateState(acOn = true, leftTemp = "22.5", rightTemp = "24.0", fanLevel = 3, airFlow = 2),
            merged,
        )
    }

    @Test
    fun airWirePreservesAcFlagOnRoundTrip() {
        val original = AIR(
            powerFlag = 0,
            windLevel = 4,
            windMode = 2,
            leftTempNum = "22.5",
            rightTempNum = "24.0",
            leftTempValue = 22.5f,
            rightTempValue = 24.0f,
            acFlag = 1,
        )
        val buffer = ArrayDeque<Any?>()
        val parcel = object : AirParcel {
            override fun writeString(value: String?) { buffer += value }
            override fun writeInt(value: Int) { buffer += value }
            override fun writeFloat(value: Float) { buffer += value }
            override fun writeIntArray(value: IntArray?) { buffer += value }
            override fun readString(): String? = buffer.removeFirst() as String?
            override fun readInt(): Int = buffer.removeFirst() as Int
            override fun readFloat(): Float = buffer.removeFirst() as Float
            override fun readIntArray(): IntArray? = buffer.removeFirst() as IntArray?
        }
        AirWire.write(parcel, original)
        val decoded = AirWire.read(parcel)
        assertTrue(buffer.isEmpty())
        assertEquals(0, decoded.powerFlag)
        assertEquals(4, decoded.windLevel)
        assertEquals(2, decoded.windMode)
        assertEquals("22.5", decoded.leftTempNum)
        assertEquals("24.0", decoded.rightTempNum)
        assertEquals(22.5f, decoded.leftTempValue, 0.001f)
        assertEquals(24.0f, decoded.rightTempValue, 0.001f)
        assertEquals(1, decoded.acFlag)
    }

    @Test
    fun parseAccessibilityCanExtractsDualTempFanAndAc() {
        val reading = parseAccessibilityCan(
            listOf(
                "A/C ON",
                "22,5°C",
                "24.0°C",
                "Fan: 4",
                "Pin 78%",
            ),
        )
        assertEquals(
            ClimateState(acOn = true, leftTemp = "22.5", rightTemp = "24.0", fanLevel = 4),
            reading,
        )
    }

    @Test
    fun parseAccessibilityCanHandlesSingleZoneLoHiAndNoise() {
        val reading = parseAccessibilityCan(
            listOf(
                "Settings",
                "AirCondition-READY",
                "LO",
                "Random 123 text",
            ),
        )
        assertEquals(
            ClimateState(acOn = true, leftTemp = "LO", rightTemp = "LO"),
            reading,
        )
    }

    @Test
    fun theSameScrapedClimateIsNewOnlyOnce() {
        val bridge = CanAccessibilityBridge()
        val twenty = ClimateState(leftTemp = "20", rightTemp = "20")
        assertTrue(bridge.publish(twenty))
        assertFalse(bridge.publish(twenty.copy()))
        assertFalse("an empty scan is not a reading", bridge.publish(ClimateState()))
        assertTrue(bridge.publish(twenty.copy(leftTemp = "21")))
        assertTrue(bridge.publish(twenty))
    }

    @Test
    fun parseAccessibilityCanReturnsNullsForUnrelatedUiText() {
        val reading = parseAccessibilityCan(listOf("YouTube", "14:20", "Trang chủ"))
        assertNull(reading)
    }
}
