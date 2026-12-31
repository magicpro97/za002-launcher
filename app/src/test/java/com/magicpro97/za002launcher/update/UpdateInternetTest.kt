package com.magicpro97.za002launcher.update

import android.net.NetworkCapabilities
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import com.magicpro97.za002launcher.thermal.ThermalTier
import org.junit.Assert.*
import org.junit.Test

class UpdateInternetTest {
    @Test fun validatedWifiCellularAndMeteredHotspotNeedOnlyInternetAndValidation() {
        val internet = NetworkCapabilities.NET_CAPABILITY_INTERNET
        val validated = NetworkCapabilities.NET_CAPABILITY_VALIDATED
        val free = NetworkCapabilities.NET_CAPABILITY_NOT_METERED
        for (caps in listOf(setOf(internet, validated, free), setOf(internet, validated))) {
            assertTrue(updateInternetEligible(caps::contains))
        }
        assertFalse(updateInternetEligible(setOf(internet, free)::contains))
        assertFalse(updateInternetEligible(setOf(validated)::contains))
        assertFalse(updateInternetEligible { throw SecurityException() })
    }

    @Test fun reconnectRequiresNewFullStableWindowEvenWithContinuousNormalThermal() {
        val snapshot = OptionalThermalEvidence.Snapshot(Any(), ThermalTier.NORMAL, 69_999, 1, Any())
        assertNull(snapshot.admit(10_000, 69_999, UPDATE_STABLE_MS))
        val admission = requireNotNull(snapshot.admit(10_000, 70_000, UPDATE_STABLE_MS))
        assertFalse(admission.permits(snapshot, 0, 70_000))
        assertNull(snapshot.admit(70_000, 70_000, UPDATE_STABLE_MS))
    }
}
