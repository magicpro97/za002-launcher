package com.magicpro97.za002launcher.tailscale

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.magicpro97.za002launcher.data.readTailscaleAutoConnect
import com.magicpro97.za002launcher.data.writeTailscaleAutoConnect
import com.magicpro97.za002launcher.domain.DrivingSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress

class ReconnectTest {
    @get:Rule val folder = TemporaryFolder()
    private val ready = Link(installed = true, receiver = true, internet = true, vpn = false)
    private val parked = DrivingSample("P", 0, true, 100)
    private val cycle = ReconnectCycle()
    private var sends = 0

    private fun request(
        now: Long = 0, link: Link = ready, auto: Boolean = true, manual: Boolean = false,
        safe: () -> Boolean = { true },
    ) = cycle.request(now, link, auto, manual, safe) { sends++ }

    @Test fun cgnatAndInterfaceBoundaries() {
        fun match(ip: String, up: Boolean = true, loop: Boolean = false) =
            InetAddress.getByName(ip).vpnHint(up, loop)
        assertFalse(match("100.63.255.255"))
        assertTrue(match("100.64.0.0"))
        assertTrue(match("100.127.255.255"))
        assertFalse(match("100.128.0.0"))
        assertFalse(match("101.64.0.1"))
        assertFalse(match("::1"))
        assertFalse(match("100.64.0.1", up = false))
        assertFalse(match("100.64.0.1", loop = true))
        assertEquals(true, vpnEvidence(true, null))
        assertEquals(true, vpnEvidence(null, true))
        assertNull(vpnEvidence(false, null))
        assertNull(vpnEvidence(null, false))
        assertEquals(false, vpnEvidence(false, false))
    }

    @Test fun parkedOnlyIncludingAtExecution() {
        fun allowed(sample: DrivingSample?, now: Long = 100, reverse: Boolean = false, resumed: Boolean = true) =
            sample.permitsConnect(now, reverse, resumed)
        assertTrue(allowed(parked, 5099))
        assertFalse(allowed(null))
        assertFalse(allowed(parked, 5100))
        assertFalse(allowed(parked, 99))
        assertFalse(allowed(parked, reverse = true))
        assertFalse(allowed(parked, resumed = false))
        assertFalse(allowed(parked.copy(gear = "D")))
        assertFalse(allowed(parked.copy(gear = "R")))
        assertFalse(allowed(parked.copy(speedKmh = 1)))
        assertFalse(allowed(parked.copy(parkedConfirmed = false)))
        for (manual in listOf(true, false)) {
            request(manual = manual) { false }
        }
        assertEquals(0, sends)
        request()
        assertEquals(1, sends)
    }

    @Test fun unavailableOrRevokedNeverDispatches() {
        listOf(
            Link(), ready.copy(installed = false), ready.copy(receiver = false),
            ready.copy(internet = false), ready.copy(vpn = true), ready.copy(vpn = null),
            ready.copy(internet = null), ready.copy(installed = null),
        ).forEach {
            request(link = it)
            request(link = it, manual = true)
            assertFalse(it.canConnect)
        }
        request(auto = false)
        assertEquals(0, sends)
        request(manual = true, auto = false)
        request(999, manual = true, auto = false)
        assertEquals(1, sends)
    }

    @Test fun elapsedCooldownAndThreeUnconfirmedAttempts() {
        listOf(0L, 59999, 60000, 120000, 180000).forEach { request(it) }
        assertEquals(3, sends)
        request(180001, manual = true)
        request(240001)
        assertEquals(5, sends)
    }

    @Test fun resetsPreserveAutomaticSpacing() {
        val resets = listOf<() -> Unit>(
            { cycle.observe(ready.copy(vpn = true)) },
            { cycle.observe(ready.copy(internet = false)) },
            { cycle.reset() }, // ACC
            { cycle.settingChanged(false); cycle.settingChanged(true) },
        )
        resets.forEachIndexed { index, reset ->
            val base = index * 180000L
            request(base)
            request(base + 60000)
            request(base + 120000)
            reset()
            request(base + 179999)
            assertEquals(3 * (index + 1), sends)
        }
        request(720000)
        assertEquals(13, sends)
    }

    @Test fun receiverFailureIsBoundedAndManualBypassesCooldown() {
        repeat(4) {
            cycle.request(it * 60000L, ready, true, false, { true }) {
                sends++
                throw SecurityException()
            }
        }
        assertEquals(3, sends)
        request(121000, manual = true)
        request(180000)
        assertEquals(5, sends)
    }

    @Test fun dataStoreSurvivesReopenAndRejectedEdit() = runBlocking {
        // JVM File.renameTo cannot replace an existing target on Windows. Exercise each
        // value with its own real writer and a fresh reader, including an explicit true.
        for (value in listOf(false, true)) {
            val file = File(folder.root, "$value.preferences_pb")
            val job = Job()
            try {
                val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
                assertTrue(store.readTailscaleAutoConnect())
                assertFalse(store.writeTailscaleAutoConnect(false) { false })
                assertTrue(store.readTailscaleAutoConnect())
                assertTrue(store.writeTailscaleAutoConnect(value) { true })
                assertEquals(value, store.readTailscaleAutoConnect())
            } finally {
                job.cancelAndJoin()
            }
            val reader = Job()
            try {
                val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + reader)) { file }
                assertEquals(value, store.readTailscaleAutoConnect())
                assertFalse(store.writeTailscaleAutoConnect(!value) { false })
                assertEquals(value, store.readTailscaleAutoConnect())
            } finally {
                reader.cancelAndJoin()
            }
        }
    }
}
