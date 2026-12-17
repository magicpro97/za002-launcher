package com.magicpro97.za002launcher.thermal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThermalAdasPolicyTest {
    @Test fun suspensionIsImmediateAndCoolingRequiresFullMinutePerTier() {
        val policy = ThermalAdasPolicy()
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.SUSPENDED, 0))
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.NORMAL, 1))
        assertEquals(ThermalTier.SUSPENDED, policy.update(ThermalTier.NORMAL, 60_000))
        assertEquals(ThermalTier.REDUCED, policy.update(ThermalTier.NORMAL, 60_001))
        assertEquals(520L, policy.tier.inferenceGapMs(260))
        assertEquals(ThermalTier.REDUCED, policy.update(ThermalTier.NORMAL, 60_002))
        assertEquals(ThermalTier.NORMAL, policy.update(ThermalTier.NORMAL, 120_002))
    }

    @Test fun ignoresUnknownZonesAndKeepsHotTierInsideHysteresis() {
        assertNull(thermalZoneTier("battery", 85000, 70000, 85000, ThermalTier.NORMAL))
        assertNull(thermalZoneTier("soc", 88, null, 85000, ThermalTier.NORMAL))
        assertEquals(ThermalTier.SUSPENDED, thermalZoneTier("cpu0", 81000, 70000, 85000, ThermalTier.SUSPENDED))
        assertEquals(ThermalTier.REDUCED, thermalZoneTier("cpu0", 81000, 70000, 85000, ThermalTier.NORMAL))
    }
}
