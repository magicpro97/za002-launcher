package com.magicpro97.za002launcher.tailscale

import android.net.LinkProperties
import android.net.Network
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.readTailscaleAutoConnect
import com.magicpro97.za002launcher.data.writeTailscaleAutoConnect
import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.accStatus
import com.magicpro97.za002launcher.domain.parseVf3CanFrame
import java.io.File
import java.net.InetAddress
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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

    private fun parkedFrame() = ByteArray(20).let { raw ->
        byteArrayOf(0x2e, 3, 0x10).copyInto(raw)
        raw[19] = 0xec.toByte()
        checkNotNull(parseVf3CanFrame(raw))
    }

    @Test fun concurrentInterruptionCannotReplayAfterRecovery() {
        val park = parkedFrame()
        for (clear in listOf(false, true)) {
            val lock = DrivingLock()
            lock.updateDriving(park, park, 100)
            var now = 150L
            fun capture() = lock.parkTrigger({ it.permitsConnect(now, false, true) }) { true }
            val before = capture()
            assertTrue(before.safe())
            // Pause StateFlow publication at the same point as the independent review reproducer.
            val monitor = DrivingLock::class.java.getDeclaredField("_driving")
                .apply { isAccessible = true }.get(lock)
            val writer = thread(start = false, isDaemon = true) {
                if (clear) lock.clear() else lock.updateDriving(park, null, 150)
            }
            val during = synchronized(checkNotNull(monitor)) {
                writer.start()
                val deadline = System.nanoTime() + 5_000_000_000L
                while (writer.state != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.yield()
                assertEquals(Thread.State.BLOCKED, writer.state)
                capture()
            }
            writer.join(5000)
            assertFalse(writer.isAlive)
            val interrupted = capture()
            assertFalse(interrupted.allowedAtArrival)
            now = 250
            lock.updateDriving(park, park, now)
            for (pending in listOf(before, during, interrupted)) {
                for (manual in listOf(false, true)) {
                    ReconnectCycle().request(now, ready, true, manual, pending.safe) { sends++ }
                }
                assertEquals(0, sends)
                assertFalse("toggle and wake reset must stay blocked", pending.safe())
            }
            assertTrue(capture().safe())
        }
    }

    @Test fun staleGapBlocksPreferenceWriteAndWakeResetUntilNewTrigger() = runBlocking {
        val lock = DrivingLock()
        val park = parkedFrame()
        var now = 100L
        fun capture() = lock.parkTrigger({ it.permitsConnect(now, false, true) }) { true }
        lock.updateDriving(park, park, now)
        val old = capture()
        repeat(3) { request(it * 60_000L) }
        now += 5_000
        assertFalse(old.safe())
        lock.updateDriving(park, park, now)
        val job = Job()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "gap.preferences_pb")
            }
            assertFalse(store.writeTailscaleAutoConnect(false, old.safe))
            assertTrue(store.readTailscaleAutoConnect())
            if (old.safe()) cycle.reset()
            request(180_000)
            assertEquals(3, sends)
            val fresh = capture()
            assertTrue(store.writeTailscaleAutoConnect(false, fresh.safe))
            if (fresh.safe()) cycle.reset()
            request(180_000, safe = fresh.safe)
            assertEquals(4, sends)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun interruptionDuringExecutionCheckInvalidatesInFlightAttempt() {
        val lock = DrivingLock()
        val park = parkedFrame()
        lock.updateDriving(park, park, 100)
        val pending = lock.parkTrigger({ it.permitsConnect(300, false, true) }) {
            lock.updateDriving(park, null, 150)
            lock.updateDriving(park, park, 250)
            true
        }
        assertTrue(pending.allowedAtArrival)
        request(safe = pending.safe)
        assertEquals(0, sends)
        assertFalse(pending.safe())
    }

    @Test fun linkPropertiesAloneRefreshCarrierMappingInBothDirections() {
        // Host android.jar stub only. The callback uses neither argument as cached evidence.
        val network = Network::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val address = InetAddress.getByName("100.64.0.1")
        var mapped = false
        fun snapshot() = ready.copy(vpn = vpnEvidence(false, address.vpnHint(true, false, mapped)))
        var link = snapshot()
        assertNull(link.vpn)
        val callback = LinkCallback {
            link = snapshot()
            request(link = link)
        }
        mapped = true
        callback.onLinkPropertiesChanged(network, LinkProperties())
        assertTrue(link.canConnect)
        assertEquals(1, sends)
        mapped = false
        callback.onLinkPropertiesChanged(network, LinkProperties())
        assertNull(link.vpn)
        request(2000, link, manual = true)
        assertEquals(1, sends)
    }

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
        assertEquals(true, vpnEvidence(true, true))
        assertNull(vpnEvidence(null, true))
        assertNull(vpnEvidence(false, null))
        assertNull(vpnEvidence(null, false))
        assertEquals(false, vpnEvidence(false, false))
    }

    @Test fun bufferedEventsCannotAcquireParkedAuthorizationLater() {
        for (manual in listOf(false, true)) {
            for (initial in listOf(null, parked.copy(atMs = 0), parked.copy(parkedConfirmed = false), parked)) {
                var sample = initial
                var generation = 0
                val start = generation
                val pending = ReconnectTrigger({ sample.permitsConnect(5_000, false, true) }) {
                    generation == start
                }.safe
                if (initial == parked) generation++ // P lost and restored inside the buffer window
                sample = parked
                request(manual = manual, safe = pending)
                assertEquals(0, sends)
            }
        }
        request()
        assertEquals(1, sends)
    }

    @Test fun recoveryDuringSettleOrCoalescingCannotReplayWakeOrResetAttempts() {
        var parkedNow = false
        fun trigger() = ReconnectTrigger({ parkedNow }) { true }
        val events = ReconnectEvents(trigger())
        val staleNetwork = trigger()
        val staleWake = trigger()
        assertFalse(staleWake.allowedAtArrival)
        parkedNow = true
        assertFalse(events.consume(trigger(), null, initial = true).safe())
        val pending = events.consume(trigger(), staleWake, initial = false)
        request(safe = pending.safe)
        assertEquals(0, sends)
        val next = events.consume(staleNetwork, staleWake, initial = false)
        assertFalse(next.wake)
        assertFalse(next.safe())
        repeat(3) { request(it * 60_000L) }
        if (pending.wake && pending.safe()) cycle.reset()
        request(180_000)
        assertEquals(3, sends)
        val fresh = events.consume(staleNetwork, trigger(), initial = false)
        if (fresh.wake && fresh.safe()) cycle.reset()
        request(180_000, safe = fresh.safe)
        assertEquals(4, sends)
    }

    @Test fun malformedAccCannotResetOrSend() {
        repeat(3) { request(it * 60_000L) }
        for (extra in listOf(null, false, 0, 1, "true", "false", 1L)) {
            if (accStatus(extra) == true) cycle.reset()
            request(180_000)
            assertEquals(3, sends)
        }
        assertEquals(false, accStatus(false))
        assertEquals(true, accStatus(true))
    }

    @Test fun portalAndUnvalidatedLinksStayOfflineUntilValidation() {
        for (validated in listOf(false, true)) for (portal in listOf(true, false)) {
            val link = ready.copy(internet = usableInternet(true, validated, portal, true))
            if (!validated || portal) {
                request(link = link)
                request(link = link, manual = true)
                assertEquals(0, sends)
                assertFalse(link.canConnect)
            } else {
                request(link = link)
                assertEquals(1, sends)
            }
        }
        assertFalse(usableInternet(false, true, false, true))
        assertFalse(usableInternet(true, true, false, false))
    }

    @Test fun cellularCgnatIsNeitherVpnNorSuccess() {
        val hint = InetAddress.getByName("100.64.0.1").vpnHint(true, false, knownNonVpn = true)
        val cellular = ready.copy(vpn = vpnEvidence(false, hint))
        assertTrue(cellular.canConnect)
        repeat(3) { request(it * 60_000L, cellular) }
        cycle.observe(cellular)
        request(180_000)
        assertEquals(3, sends)
    }

    @Test fun unmappedSharedAddressIsUnknownAndCannotResetLimit() {
        repeat(3) { request(it * 60_000L) }
        val unknown = ready.copy(vpn = vpnEvidence(false, true))
        assertNull(unknown.vpn)
        assertFalse(unknown.canConnect)
        cycle.observe(unknown)
        request(180_000)
        assertEquals(3, sends)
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
