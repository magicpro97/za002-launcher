package com.magicpro97.za002launcher.tailscale

import android.content.ContextWrapper
import android.content.Intent
import android.net.LinkProperties
import android.net.Network
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.CarPrefsRepository
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.readTailscaleAutoConnect
import com.magicpro97.za002launcher.data.writeTailscaleAutoConnect
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.accStatus
import com.magicpro97.za002launcher.domain.parseVf3CanFrame
import com.magicpro97.za002launcher.thermal.ThermalTier
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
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
    private var epoch = 0L

    private fun request(
        now: Long = 0, link: Link = ready, auto: Boolean = true, manual: Boolean = false,
        safe: () -> Boolean = { true },
    ) = cycle.request(now, link, auto, manual, safe, epoch) { sends++ }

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
            if (old.safe()) epoch++
            request(180_000)
            assertEquals(1, sends)
            val fresh = capture()
            assertTrue(store.writeTailscaleAutoConnect(false, fresh.safe))
            if (fresh.safe()) epoch++
            request(180_000, safe = fresh.safe)
            assertEquals(2, sends)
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
        if (pending.wake && pending.safe()) epoch++
        request(180_000)
        assertEquals(1, sends)
        val fresh = events.consume(staleNetwork, trigger(), initial = false)
        if (fresh.wake && fresh.safe()) epoch++
        request(180_000, safe = fresh.safe)
        assertEquals(2, sends)
    }

    @Test fun malformedAccCannotResetOrSend() {
        repeat(3) { request(it * 60_000L) }
        for (extra in listOf(null, false, 0, 1, "true", "false", 1L)) {
            if (accStatus(extra) == true) epoch++
            request(180_000)
            assertEquals(1, sends)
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
        request(150_000, cellular)
        request(180_000)
        assertEquals(1, sends)
    }

    @Test fun unmappedSharedAddressIsUnknownAndCannotResetLimit() {
        repeat(3) { request(it * 60_000L) }
        val unknown = ready.copy(vpn = vpnEvidence(false, true))
        assertNull(unknown.vpn)
        assertFalse(unknown.canConnect)
        request(150_000, unknown)
        request(180_000)
        assertEquals(1, sends)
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

    @Test fun genuineWakePreservesSpacingAndDoesNotQueueCooldownWork() {
        request()
        epoch++
        assertEquals("skip=cooldown", request(59_999))
        assertEquals(1, sends)
        request(60_000, ready.copy(internet = false))
        request(61_000)
        assertEquals(2, sends)
        request(121_000)
        assertEquals(2, sends)
    }

    @Test fun linkChurnToggleAndManualNeverRearmAutomaticSend() {
        request()
        request(1_000, manual = true)
        request(1_999, manual = true)
        assertEquals(2, sends)
        request(60_000, auto = false)
        request(61_000, ready.copy(vpn = true))
        request(62_000, ready.copy(internet = false))
        request(63_000)
        assertEquals(2, sends)
        assertEquals("skip=vpn-unknown", request(180_000, ready.copy(vpn = null)))
        assertEquals("skip=vpn-transport", request(240_000, ready.copy(vpn = true)))
    }

    @Test fun otherReceiverFailureAlsoConsumesTheOpportunity() {
        cycle.request(0, ready, true, false, { true }) {
            sends++
            throw IllegalStateException()
        }
        request(60_000)
        assertEquals(1, sends)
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

    private inner class OwnerFixture(
        onSetAuto: ((Boolean, () -> Boolean) -> Boolean)? = null,
    ) {
        val broadcasts = AtomicInteger()
        var refuseBroadcast = false
        val driving = DrivingLock()
        val log = AppLog(folder.newFolder())
        val gear = GearSource(log::writeProbe)
        val window = LauncherWindow().apply { visible = true }
        val stock = Stock360Handover()
        val resourceJob = Job()
        val resources = ResourceManager(CoroutineScope(resourceJob), log)
        val context = object : ContextWrapper(null) {
            override fun sendBroadcast(intent: Intent?) {
                broadcasts.incrementAndGet()
                if (refuseBroadcast) throw SecurityException()
            }
        }
        val prefs = Proxy.newProxyInstance(
            CarPrefsRepository::class.java.classLoader,
            arrayOf(CarPrefsRepository::class.java),
        ) { _, method, args ->
            when (method.name) {
                "setTailscaleAutoConnect" -> {
                    @Suppress("UNCHECKED_CAST")
                    val authorized = args[1] as () -> Boolean
                    onSetAuto?.invoke(args[0] as Boolean, authorized) ?: authorized()
                }
                "tailscaleAutoConnect" -> true
                else -> throw UnsupportedOperationException(method.name)
            }
        } as CarPrefsRepository
        val owner = TailscaleOwner(
            context, Dispatchers.IO, prefs, driving, gear, window, stock, resources, log,
        )
        private val sessionClass = TailscaleOwner::class.java.declaredClasses.first { it.simpleName == "Session" }
        private val sessionCtor = sessionClass.getDeclaredConstructor(Job::class.java).apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        private val sessionField = TailscaleOwner::class.java.getDeclaredField("session")
            .apply { isAccessible = true }.get(owner) as AtomicReference<Any?>
        private val authMethod = TailscaleOwner::class.java
            .getDeclaredMethod("authorization", DrivingSample::class.java).apply { isAccessible = true }
        private val requestMethod = TailscaleOwner::class.java.getDeclaredMethod(
            "request",
            Boolean::class.javaPrimitiveType,
            Link::class.java,
            Boolean::class.javaPrimitiveType,
            Function0::class.java,
            Continuation::class.java,
        ).apply { isAccessible = true }
        private val sessionJobs = mutableListOf<Job>()

        init {
            val park = parkedFrame()
            driving.updateDriving(park, park, 0L)
            installSession()
        }

        fun installSession(): Job = Job().also {
            sessionJobs += it
            sessionField.set(sessionCtor.newInstance(it))
        }

        fun authorization(): ReconnectTrigger =
            authMethod.invoke(owner, driving.driving.value) as ReconnectTrigger

        suspend fun invokeRequest(manual: Boolean, safe: () -> Boolean, link: Link = ready) {
            suspendCoroutineUninterceptedOrReturn<Unit> { cont ->
                requestMethod.invoke(owner, true, link, manual, safe, cont)
            }
        }

        fun waitBlockedInStock(worker: Thread) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline) {
                if (worker.state == Thread.State.BLOCKED &&
                    worker.stackTrace.any { it.className == Stock360Handover::class.java.name && it.methodName == "blocked" }
                ) return
                Thread.yield()
            }
            fail("worker did not block in Stock360Handover.blocked(): state=${worker.state}")
        }

        fun runWorker(ignoreCancel: Boolean = false, block: () -> Unit): Pair<Thread, AtomicReference<Throwable?>> {
            val error = AtomicReference<Throwable?>()
            val worker = thread(start = false, isDaemon = true) {
                try {
                    block()
                } catch (cancel: CancellationException) {
                    if (!ignoreCancel) error.set(cancel)
                } catch (t: Throwable) {
                    error.set(t)
                }
            }
            return worker to error
        }

        fun joinWorker(pair: Pair<Thread, AtomicReference<Throwable?>>) {
            pair.first.join(5_000)
            assertFalse("worker thread hung", pair.first.isAlive)
            pair.second.get()?.let { throw AssertionError("worker threw unexpectedly", it) }
        }

        fun close() {
            sessionJobs.forEach { it.cancel() }
            resourceJob.cancel()
        }
    }

    @Test fun mcuReverseDuringStockHandoverBlockInvalidatesAutoManualToggleAndWakeReset() = runBlocking {
        for (manual in listOf(false, true)) {
            val fx = OwnerFixture()
            try {
                val trigger = fx.authorization()
                assertTrue(trigger.allowedAtArrival)
                val worker = fx.runWorker { runBlocking { fx.invokeRequest(manual, trigger.safe) } }
                synchronized(fx.stock) {
                    worker.first.start()
                    fx.waitBlockedInStock(worker.first)
                    fx.gear.setMcuReverse(true)
                    fx.gear.setMcuReverse(false)
                }
                fx.joinWorker(worker)
                assertEquals("manual=$manual must not send after MCU reverse during stock handover", 0, fx.broadcasts.get())
                assertFalse(trigger.safe())
            } finally {
                fx.close()
            }
        }
        // Verify preference write and wake reset also stay blocked across the same stock handover schedule.
        val fx = OwnerFixture()
        val storeJob = Job()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + storeJob)) {
                File(folder.root, "stock-rev.preferences_pb")
            }
            val editTrigger = fx.authorization()
            val wakeTrigger = fx.authorization()
            repeat(3) { request(it * 60_000L) }
            var wrote = true
            var resetRan = true
            val editWorker = fx.runWorker {
                wrote = runBlocking { store.writeTailscaleAutoConnect(false, editTrigger.safe) }
            }
            val wakeWorker = fx.runWorker {
                resetRan = wakeTrigger.safe()
                if (resetRan) epoch++
            }
            synchronized(fx.stock) {
                editWorker.first.start()
                wakeWorker.first.start()
                fx.waitBlockedInStock(editWorker.first)
                fx.waitBlockedInStock(wakeWorker.first)
                fx.gear.setMcuReverse(true)
                fx.gear.setMcuReverse(false)
            }
            fx.joinWorker(editWorker)
            fx.joinWorker(wakeWorker)
            assertFalse(wrote)
            assertTrue(store.readTailscaleAutoConnect())
            assertFalse(resetRan)
            request(180_000)
            assertEquals(1, sends)
            // Control: a fresh trigger after reverse clears succeeds.
            fx.invokeRequest(manual = false, safe = fx.authorization().safe)
            assertEquals(1, fx.broadcasts.get())
        } finally {
            storeJob.cancelAndJoin()
            fx.close()
        }
    }

    @Test fun accOffBlocksLateValidationAndResumedHomeUntilWake() = runBlocking {
        val fx = OwnerFixture()
        try {
            fx.owner.onSleep()
            val offline = ready.copy(internet = false)
            fx.invokeRequest(false, fx.authorization().safe, offline)
            fx.invokeRequest(false, fx.authorization().safe)
            fx.installSession()
            fx.invokeRequest(false, fx.authorization().safe)
            fx.invokeRequest(true, fx.authorization().safe)
            assertEquals(0, fx.broadcasts.get())
            fx.driving.clear()
            fx.owner.onWake()
            val unsafe = fx.authorization()
            val frame = parkedFrame()
            fx.driving.updateDriving(frame, frame, 0L)
            fx.invokeRequest(false, unsafe.safe)
            fx.invokeRequest(false, fx.authorization().safe, offline)
            assertEquals(0, fx.broadcasts.get())
            fx.invokeRequest(false, fx.authorization().safe)
            assertEquals(1, fx.broadcasts.get())
        } finally {
            fx.close()
        }
    }

    @Test fun validationCanSendOnceButCannotRetryOnAnotherLinkOrResume() {
        request(0, ready.copy(internet = false))
        assertEquals(0, sends)
        request(10_000)
        assertEquals(1, sends)
        request(80_000, ready.copy(internet = false))
        request(90_000)
        request(180_000)
        assertEquals(1, sends)
    }

    @Test fun deniedReceiverStopsAllFurtherWrites() {
        cycle.request(0, ready, true, false, { true }) {
            sends++
            throw SecurityException()
        }
        assertFalse(cycle.available(ready).canConnect)
        epoch++
        request(90_000)
        request(120_000, manual = true)
        assertEquals(1, sends)
    }

    @Test fun ownerDisablesDeniedRouteAcrossNewSessionsAndPowerCycles() = runBlocking {
        val fx = OwnerFixture()
        try {
            fx.refuseBroadcast = true
            fx.invokeRequest(false, fx.authorization().safe)
            assertEquals(1, fx.broadcasts.get())
            assertFalse(fx.owner.state.value.link.receiver)
            fx.owner.onSleep()
            fx.installSession()
            fx.owner.onWake()
            fx.invokeRequest(true, fx.authorization().safe)
            assertEquals(1, fx.broadcasts.get())
            assertFalse(fx.owner.state.value.link.canConnect)
        } finally {
            fx.close()
        }
    }

    @Test fun screenAndAccSleepMustBothClearAndBootCannotOverrideEither() = runBlocking {
        val fx = OwnerFixture()
        try {
            fx.owner.onSleep()
            fx.owner.onScreenOff()
            fx.owner.onBoot()
            fx.owner.onScreenOn()
            assertFalse(fx.authorization().allowedAtArrival)
            fx.owner.onScreenOff()
            fx.owner.onWake()
            assertFalse(fx.authorization().safe())
            fx.owner.onScreenOn()
            assertTrue(fx.authorization().safe())
            fx.invokeRequest(false, fx.authorization().safe)
            assertEquals(1, fx.broadcasts.get())
        } finally {
            fx.close()
        }
    }

    @Test fun sleepInvalidatesTriggerEvenWhenParkedAcrossWake() = runBlocking {
        val fx = OwnerFixture()
        try {
            val trigger = fx.authorization()
            assertTrue(trigger.safe())
            fx.owner.onSleep()
            assertFalse(trigger.safe())
            fx.owner.onWake()
            fx.invokeRequest(false, trigger.safe)
            assertEquals(0, fx.broadcasts.get())
            assertTrue(fx.authorization().safe())
        } finally {
            fx.close()
        }
    }

    @Test fun wakeDuringStockHandoverBlockInvalidatesAutoManualToggleAndWakeReset() = runBlocking {
        for (manual in listOf(false, true)) {
            val fx = OwnerFixture()
            try {
                val trigger = fx.authorization()
                assertTrue(trigger.allowedAtArrival)
                val worker = fx.runWorker { runBlocking { fx.invokeRequest(manual, trigger.safe) } }
                synchronized(fx.stock) {
                    worker.first.start()
                    fx.waitBlockedInStock(worker.first)
                    fx.owner.onWake()
                }
                fx.joinWorker(worker)
                assertEquals("manual=$manual must not send after onWake during stock handover", 0, fx.broadcasts.get())
                assertFalse(trigger.safe())
            } finally {
                fx.close()
            }
        }
        val fx = OwnerFixture()
        val storeJob = Job()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + storeJob)) {
                File(folder.root, "stock-wake.preferences_pb")
            }
            val editTrigger = fx.authorization()
            val wakeTrigger = fx.authorization()
            repeat(3) { request(it * 60_000L) }
            var wrote = true
            var resetRan = true
            val editWorker = fx.runWorker {
                wrote = runBlocking { store.writeTailscaleAutoConnect(false, editTrigger.safe) }
            }
            val wakeWorker = fx.runWorker {
                resetRan = wakeTrigger.safe()
                if (resetRan) epoch++
            }
            synchronized(fx.stock) {
                editWorker.first.start()
                wakeWorker.first.start()
                fx.waitBlockedInStock(editWorker.first)
                fx.waitBlockedInStock(wakeWorker.first)
                fx.owner.onWake()
            }
            fx.joinWorker(editWorker)
            fx.joinWorker(wakeWorker)
            assertFalse(wrote)
            assertTrue(store.readTailscaleAutoConnect())
            assertFalse(resetRan)
            request(180_000)
            assertEquals(1, sends)
            fx.invokeRequest(manual = true, safe = fx.authorization().safe)
            assertEquals(1, fx.broadcasts.get())
        } finally {
            storeJob.cancelAndJoin()
            fx.close()
        }
    }

    @Test fun canSessionPressureAndJobCancelDuringStockHandoverBlockPreventDispatchAndToggle() = runBlocking {
        val park = parkedFrame()
        // 1. CAN conflict and recovery during stock handover block.
        for (manual in listOf(false, true)) {
            val fx = OwnerFixture()
            try {
                val trigger = fx.authorization()
                val worker = fx.runWorker { runBlocking { fx.invokeRequest(manual, trigger.safe) } }
                synchronized(fx.stock) {
                    worker.first.start()
                    fx.waitBlockedInStock(worker.first)
                    fx.driving.updateDriving(park, null, 0L)
                    fx.driving.updateDriving(park, park, 0L)
                }
                fx.joinWorker(worker)
                assertEquals(0, fx.broadcasts.get())
                assertFalse(trigger.safe())
            } finally {
                fx.close()
            }
        }
        // 2. Session replacement (pause + resume) during stock handover block.
        for (manual in listOf(false, true)) {
            val fx = OwnerFixture()
            try {
                val trigger = fx.authorization()
                val worker = fx.runWorker { runBlocking { fx.invokeRequest(manual, trigger.safe) } }
                synchronized(fx.stock) {
                    worker.first.start()
                    fx.waitBlockedInStock(worker.first)
                    fx.installSession()
                }
                fx.joinWorker(worker)
                assertEquals(0, fx.broadcasts.get())
                assertFalse(trigger.safe())
            } finally {
                fx.close()
            }
        }
        // 3. Pressure escalation (REDUCED blocks auto; SUSPENDED blocks manual) during stock handover block.
        for (pair in listOf(false to ThermalTier.REDUCED, true to ThermalTier.SUSPENDED)) {
            val (manual, tier) = pair
            val fx = OwnerFixture()
            try {
                val trigger = fx.authorization()
                val worker = fx.runWorker { runBlocking { fx.invokeRequest(manual, trigger.safe) } }
                synchronized(fx.stock) {
                    worker.first.start()
                    fx.waitBlockedInStock(worker.first)
                    fx.resources.pressure.value = tier
                }
                fx.joinWorker(worker)
                assertEquals("manual=$manual tier=$tier must not send", 0, fx.broadcasts.get())
            } finally {
                fx.close()
            }
        }
        // 4. Coroutine job cancellation during stock handover block prevents request and toggle edit.
        for (manual in listOf(false, true)) {
            val fx = OwnerFixture()
            try {
                val trigger = fx.authorization()
                val job = Job()
                val worker = fx.runWorker(ignoreCancel = true) {
                    runBlocking(job) { fx.invokeRequest(manual, trigger.safe) }
                }
                synchronized(fx.stock) {
                    worker.first.start()
                    fx.waitBlockedInStock(worker.first)
                    job.cancel()
                }
                fx.joinWorker(worker)
                assertEquals("cancelled job manual=$manual must not send", 0, fx.broadcasts.get())
            } finally {
                fx.close()
            }
        }
        // 5. Real TailscaleOwner.tap(false) toggle rejects write if job cancels while blocked in stock handover.
        val enteredEdit = CountDownLatch(1)
        val allowEditCheck = CountDownLatch(1)
        var editAuthorized = true
        val fx = OwnerFixture { _, authorized ->
            enteredEdit.countDown()
            assertTrue(allowEditCheck.await(5, TimeUnit.SECONDS))
            editAuthorized = authorized()
            editAuthorized
        }
        val tapJob = Job()
        try {
            val scope = CoroutineScope(Dispatchers.IO + tapJob)
            val launched = scope.launch { fx.owner.tap(false) }
            assertTrue(enteredEdit.await(5, TimeUnit.SECONDS))
            val checkThread = AtomicReference<Thread>()
            val driver = fx.runWorker(ignoreCancel = true) {
                allowEditCheck.countDown()
                runBlocking { launched.join() }
            }
            synchronized(fx.stock) {
                driver.first.start()
                val deadline = System.nanoTime() + 5_000_000_000L
                while (System.nanoTime() < deadline) {
                    val blocked = Thread.getAllStackTraces().entries.firstOrNull { (t, st) ->
                        t.state == Thread.State.BLOCKED &&
                            st.any { it.className == Stock360Handover::class.java.name && it.methodName == "blocked" }
                    }?.key
                    if (blocked != null) {
                        checkThread.set(blocked)
                        break
                    }
                    Thread.yield()
                }
                assertNotNull("tap toggle edit did not block in Stock360Handover.blocked()", checkThread.get())
                tapJob.cancel()
            }
            fx.joinWorker(driver)
            assertFalse("cancelled tap toggle must not authorize preference write", editAuthorized)
            assertNull(fx.owner.state.value.auto)
        } finally {
            tapJob.cancel()
            fx.close()
        }
    }

    @Test fun gearReverseExitAdvancesGenerationAtomically() {
        val gear = GearSource {}
        val initial = gear.reverseGeneration
        gear.setMcuReverse(true)
        val during = gear.reverseGeneration
        assertTrue(during > initial)
        gear.setMcuReverse(false)
        val after = gear.reverseGeneration
        assertTrue("exiting reverse must advance generation so a mid-reverse capture cannot match", after > during)
        gear.gear = "P"
        assertEquals("non-reverse gear updates must not spuriously advance generation", after, gear.reverseGeneration)
    }
}
