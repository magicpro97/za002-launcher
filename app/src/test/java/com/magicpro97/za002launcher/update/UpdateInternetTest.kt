package com.magicpro97.za002launcher.update

import android.net.NetworkCapabilities
import com.magicpro97.za002launcher.domain.update.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import com.magicpro97.za002launcher.thermal.ThermalTier
import org.junit.Assert.*
import org.junit.Test

class UpdateInternetTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun lateNegativeSampleOfADoesNotStrandPendingRecoveryOnValidatedB() {
        val wall = 1_800_000_000_000L
        val store = UpdateConsentStore(temp.newFolder()) {}
        val enabled = UpdateConsent(true, 1, false, "content://fixture/tree", true,
            authorizedPublisher = "b".repeat(64))
        val daily = requireNotNull(updateCheckAdmission(enabled, 100, wall, 4, store::save))
        var stableSince = 1L
        var cancellations = 0
        val network = UpdateNetworkEvidence {
            stableSince = 0
            cancellations++
        }
        network.refresh { true }
        val a = network.generation
        var active = "A"
        assertFalse(network.recheck(a) {
            val sampled = active
            // The Binder query is in flight when B replaces A and validation completes.
            active = "B"
            network.invalidate()
            assertEquals(0L, stableSince)
            network.refresh { true }
            stableSince = 10_000L
            sampled == active
        })
        assertNotSame(a, network.generation)
        assertTrue(network.validated)
        assertEquals(1, cancellations)
        assertTrue(store.save(daily.afterUpdateRead(a !== network.generation)))
        assertEquals(UpdateRecovery.PENDING, store.load().recovery)

        // Only coarse resource events from here on. No new network callback or owner restart.
        val thermal = OptionalThermalEvidence.Snapshot(Any(), ThermalTier.NORMAL, 10_000, 1, Any())
        var reads = 0
        fun resourceEvent(now: Long) {
            if (!network.eligibleOnEvent(store.load().recovery == UpdateRecovery.PENDING) { active == "B" }) return
            if (thermal.copy(at = now).admit(stableSince, now, UPDATE_STABLE_MS) == null) return
            updateCheckAdmission(store.load(), now, wall + now, 4, store::save) ?: return
            assertEquals(UpdateRecovery.SPENT, store.load().recovery)
            reads++
        }
        resourceEvent(69_999)
        assertEquals(0, reads)
        resourceEvent(70_000)
        assertEquals(1, reads)
        resourceEvent(100_000)
        assertEquals(1, reads)
    }

    @Test fun pendingCanRevalidateOnResourceEventAfterWorkerInvalidationWithoutAnotherCallback() {
        val network = UpdateNetworkEvidence {}
        network.refresh { true }
        assertFalse(network.recheck(network.generation) { false })
        assertFalse(network.eligibleOnEvent(false) { fail("offline without pending work"); true })
        assertFalse(network.eligibleOnEvent(true) { false })
        assertTrue(network.eligibleOnEvent(true) { true })
        assertTrue(network.validated)
    }

    @Test fun stalePositiveCannotReviveLostNetworkAndCurrentFailureCancels() {
        var cancellations = 0
        val network = UpdateNetworkEvidence { cancellations++ }
        network.refresh { network.invalidate(); true }
        assertFalse(network.validated)
        network.refresh { true }
        val current = network.generation
        assertFalse(network.recheck(current) { false })
        assertFalse(network.validated)
        assertNotSame(current, network.generation)
        assertEquals(2, cancellations)
        assertFalse(network.recheck(current) { fail("stale worker queried Android"); true })
    }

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
