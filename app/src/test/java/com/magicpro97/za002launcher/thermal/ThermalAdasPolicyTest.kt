package com.magicpro97.za002launcher.thermal

import android.os.PowerManager
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalAdasPolicyTest {
    @Test fun suspensionIsImmediateAndCoolingRequiresFullMinutePerTier() {
        val policy = ThermalAdasPolicy()
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.SUSPENDED, 0))
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.NORMAL, 1))
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.NORMAL, 60_000))
        assertEquals(ThermalTier.REDUCED, policy.update(ThermalTier.NORMAL, 60_001))
        assertEquals(500L, ThermalTier.REDUCED.inferenceGapMs(200))
        assertEquals(520L, policy.tier.inferenceGapMs(260))
        assertEquals(Long.MAX_VALUE, ThermalTier.SUSPENDED.inferenceGapMs(200))
        // Hot spike during cooling cancels the 60 s cooldown timer.
        assertEquals(ThermalTier.REDUCED, policy.update(ThermalTier.NORMAL, 100_000))
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.SUSPENDED, 110_000))
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.NORMAL, 110_001))
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.NORMAL, 170_000))
        assertEquals(ThermalTier.REDUCED, policy.update(ThermalTier.NORMAL, 170_001))
        assertEquals(ThermalTier.REDUCED, policy.update(ThermalTier.NORMAL, 170_002))
        assertEquals(ThermalTier.NORMAL, policy.update(ThermalTier.NORMAL, 230_002))
    }

    @Test fun ignoresUnknownZonesAndKeepsHotTierInsideHysteresis() {
        assertNull(thermalZoneTier("battery", 85000, 70000, 85000, ThermalTier.NORMAL))
        assertNull(thermalZoneTier("skin-therm", 85000, 70000, 85000, ThermalTier.NORMAL))
        assertNull(thermalZoneTier("soc", 88, null, 85000, ThermalTier.NORMAL))
        assertEquals(ThermalTier.SUSPENDED, thermalZoneTier("cpu0", 81000, 70000, 85000, ThermalTier.SUSPENDED))
        assertEquals(ThermalTier.REDUCED, thermalZoneTier("cpu0", 81000, 70000, 85000, ThermalTier.NORMAL))
        assertEquals(ThermalTier.REDUCED, thermalZoneTier("cpu0", 66000, 70000, 85000, ThermalTier.REDUCED))
        assertEquals(ThermalTier.NORMAL, thermalZoneTier("cpu0", 64999, 70000, 85000, ThermalTier.REDUCED))
    }

    @Test fun sysfsFallbackReadsTripPointsAndRejectsMalformedZones() {
        val root = Files.createTempDirectory("thermal-policy").toFile()
        try {
            val zone = root.resolve("thermal_zone0").apply { mkdir() }
            zone.resolve("type").writeText("soc")
            zone.resolve("temp").writeText("88000")
            zone.resolve("trip_point_0_type").writeText("passive")
            zone.resolve("trip_point_0_temp").writeText("70000")
            zone.resolve("trip_point_1_type").writeText("hot")
            zone.resolve("trip_point_1_temp").writeText("85000")
            assertEquals(ThermalTier.SUSPENDED, root.readThermalZones(ThermalTier.NORMAL))
            zone.resolve("temp").writeText("unavailable")
            assertNull(root.readThermalZones(ThermalTier.NORMAL))
        } finally {
            root.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun monitorFallsBackToSysfsWhenHalUnavailableAndLogsUnavailableOnce() = runTest {
        val root = Files.createTempDirectory("thermal-monitor").toFile()
        val logs = mutableListOf<String>()
        val tiers = mutableListOf<ThermalTier>()
        val monitor = AndroidThermalMonitor(
            manager = null,
            onTier = { tiers += it },
            log = { logs += it },
            root = root,
            clock = { currentTime },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        try {
            // Empty sysfs root -> logs "thermal fallback unavailable" once and stays NORMAL.
            monitor.start(backgroundScope)
            runCurrent()
            assertEquals(ThermalTier.NORMAL, monitor.tierFlow.value)
            assertEquals(1, logs.count { it == "thermal fallback unavailable" })

            // Add valid SoC thermal zone above hot trip -> advances after 10 s poll interval.
            val zone = root.resolve("thermal_zone0").apply { mkdir() }
            zone.resolve("type").writeText("soc-thermal")
            zone.resolve("temp").writeText("88000")
            zone.resolve("trip_point_0_type").writeText("passive")
            zone.resolve("trip_point_0_temp").writeText("70000")
            zone.resolve("trip_point_1_type").writeText("hot")
            zone.resolve("trip_point_1_temp").writeText("85000")
            advanceTimeBy(THERMAL_SYSFS_POLL_MS)
            assertEquals("not before the poll interval", ThermalTier.NORMAL, monitor.tierFlow.value)
            runCurrent()
            assertEquals(ThermalTier.SUSPENDED, monitor.tierFlow.value)
            assertEquals("sysfs", monitor.sourceFlow.value)

            // HAL reporting MODERATE overrides source back to HAL while cooling obeys 60 s hysteresis.
            monitor.onHalStatusForTest(PowerManager.THERMAL_STATUS_MODERATE)
            runCurrent()
            advanceTimeBy(60_000L)
            assertEquals("not before a full minute", ThermalTier.SUSPENDED, monitor.tierFlow.value)
            runCurrent()
            assertEquals(ThermalTier.REDUCED, monitor.tierFlow.value)
            assertEquals("hal", monitor.sourceFlow.value)
            assertTrue(tiers.contains(ThermalTier.SUSPENDED))
            assertTrue(tiers.contains(ThermalTier.REDUCED))
        } finally {
            monitor.stopAndJoin()
            root.deleteRecursively()
        }
    }
}
