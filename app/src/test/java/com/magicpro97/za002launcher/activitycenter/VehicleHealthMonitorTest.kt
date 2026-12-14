package com.magicpro97.za002launcher.activitycenter

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VehicleHealthMonitorTest {

    @Test
    fun validates12vBatteryPlausibilityAndRejectsPhoneDummyValues() {
        assertEquals(12.0f, 12.0f.validateBattery12v())
        assertEquals(14.2f, 14.2f.validateBattery12v())
        assertEquals(6.0f, 6.0f.validateBattery12v())
        assertEquals(18.0f, 18.0f.validateBattery12v())

        assertNull("3.7V phone dummy rejected", 3.7f.validateBattery12v())
        assertNull("4.2V phone dummy rejected", 4.2f.validateBattery12v())
        assertNull(0.0f.validateBattery12v())
        assertNull(24.0f.validateBattery12v())
        assertNull(Float.NaN.validateBattery12v())
        assertNull(Float.POSITIVE_INFINITY.validateBattery12v())

        assertNull("4150 mV phone fallback rejected", 4150.parseBatteryChangedMillivolts())
        assertEquals(12.4f, 12400.parseBatteryChangedMillivolts())
    }

    @Test
    fun classifies12vBatteryVoltageThresholds() {
        assertEquals(Battery12vLevel.GOOD, 14.1f.classifyBattery12v())
        assertEquals(Battery12vLevel.GOOD, 12.6f.classifyBattery12v())
        assertEquals(Battery12vLevel.NORMAL, 12.4f.classifyBattery12v())
        assertEquals(Battery12vLevel.NORMAL, 12.0f.classifyBattery12v())
        assertEquals(Battery12vLevel.NORMAL, 11.8f.classifyBattery12v())
        assertEquals(Battery12vLevel.LOW, 11.7f.classifyBattery12v())
        assertEquals(Battery12vLevel.LOW, 10.9f.classifyBattery12v())
        assertEquals(Battery12vLevel.UNKNOWN, (null as Float?).classifyBattery12v())
        assertEquals(Battery12vLevel.UNKNOWN, 4.1f.classifyBattery12v())
    }

    @Test
    fun normalizesThermalZonesAndPrefersSocCpuBoard() {
        assertEquals(52.5f, "52500".parseThermalTempC())
        assertEquals(48.0f, "48".parseThermalTempC())
        assertNull("too cold", "5000".parseThermalTempC())
        assertNull("too hot", "140000".parseThermalTempC())
        assertNull("non-numeric", "N/A".parseThermalTempC())

        val zones = listOf(
            ThermalZoneRaw("battery", "34000"),
            ThermalZoneRaw("cpu-thmzone", "58000"),
            ThermalZoneRaw("soc-thmzone", "63200"),
            ThermalZoneRaw("pmic-temp", "50000"),
            ThermalZoneRaw("invalid-zone", "-1000"),
        )
        val picked = zones.selectPreferredThermalZone()
        assertNotNull(picked)
        assertEquals("soc-thmzone", picked?.type)
        assertEquals(63.2f, picked?.tempC ?: 0f, 0.01f)
    }

    @Test
    fun classifiesThermalLevelsWithAndroidThermalStatusFallback() {
        assertEquals(ThermalLevel.NORMAL, classifyThermalLevel(52f, PowerManager.THERMAL_STATUS_NONE))
        assertEquals(ThermalLevel.WARM, classifyThermalLevel(65f, PowerManager.THERMAL_STATUS_NONE))
        assertEquals(ThermalLevel.HOT, classifyThermalLevel(78f, PowerManager.THERMAL_STATUS_NONE))
        // Even if SELinux blocks sysfs, OS thermal status still escalates honestly.
        assertEquals(ThermalLevel.WARM, classifyThermalLevel(null, PowerManager.THERMAL_STATUS_MODERATE))
        assertEquals(ThermalLevel.HOT, classifyThermalLevel(null, PowerManager.THERMAL_STATUS_SEVERE))
        assertEquals(ThermalLevel.HOT, classifyThermalLevel(50f, PowerManager.THERMAL_STATUS_CRITICAL))
    }
}
