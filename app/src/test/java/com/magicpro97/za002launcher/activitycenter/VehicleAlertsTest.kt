package com.magicpro97.za002launcher.activitycenter

import com.magicpro97.za002launcher.activitycenter.VehicleAlerts.Id
import com.magicpro97.za002launcher.activitycenter.WheelPosition.FL
import com.magicpro97.za002launcher.activitycenter.WheelPosition.FR
import org.junit.Assert.assertEquals
import org.junit.Test

class VehicleAlertsTest {
    private var readings = VehicleAlerts.Readings()
    private var now = 0L

    private fun poll(
        pressure: Int = 240,
        wheel: WheelPosition = FL,
        low: Boolean = false,
        hot: Boolean = false,
        free: Long = VehicleAlerts.DISK_BYTES,
        step: Long = 3000,
    ): Set<Id> {
        now += step
        val health = VehicleHealthSnapshot(
            Battery12vReading(level = if (low) Battery12vLevel.LOW else Battery12vLevel.NORMAL),
            ThermalReading(level = if (hot) ThermalLevel.HOT else ThermalLevel.NORMAL),
        )
        readings = readings.poll(now, health, mapOf(wheel to pressure), free)
        return VehicleAlerts.evaluate(now, readings).map { it.id }.toSet()
    }

    @Test fun threeConsecutivePollsAndThirtySecondsOfRecovery() {
        val all = Id.entries.toSet()
        repeat(2) { assertEquals(emptySet<Id>(), poll(179, low = true, hot = true, free = 1)) }
        assertEquals(all, poll(179, low = true, hot = true, free = 1))
        assertEquals(all, poll())
        assertEquals(all, poll(step = 29_999))
        assertEquals(emptySet<Id>(), poll(step = 1))
        assertEquals(emptySet<Id>(), poll(179, low = true, hot = true, free = 1))
    }

    @Test fun fortyKpaDropAboveAbsoluteThreshold() {
        repeat(100) { poll() }
        repeat(2) { assertEquals(emptySet<Id>(), poll(200)) }
        assertEquals(setOf(Id.TPMS_DROP), poll(200))
    }

    @Test fun expiredBaselineAndThresholdEquality() {
        repeat(100) { poll() }
        repeat(3) { assertEquals(emptySet<Id>(), poll(210)) }
        poll(180, step = 300_001)
        repeat(3) { assertEquals(emptySet<Id>(), poll(180)) }
    }

    @Test fun missingValuesAndOtherWheelsBreakStreak() {
        repeat(4) { poll(-1) }
        repeat(4) { assertEquals(emptySet<Id>(), poll(0)) }
        poll(179)
        poll(179)
        assertEquals(emptySet<Id>(), poll(179, FR))
        repeat(2) { assertEquals(emptySet<Id>(), poll(179)) }
        assertEquals(setOf(Id.TPMS_DROP), poll(179))
        repeat(12) { assertEquals(setOf(Id.TPMS_DROP), poll(0)) }
    }

    @Test fun independentRecoveryAndRelapse() {
        repeat(3) { poll(low = true, hot = true) }
        poll()
        poll(hot = true, step = 27_000)
        assertEquals(setOf(Id.THERMAL), poll())
        assertEquals(emptySet<Id>(), poll(step = 30_000))
    }
}
