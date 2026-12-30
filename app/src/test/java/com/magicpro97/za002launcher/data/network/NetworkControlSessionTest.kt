package com.magicpro97.za002launcher.data.network

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class NetworkControlSessionTest {
    private val wifiIdentity = NetworkBindingIdentity()
    private val mobileIdentity = NetworkBindingIdentity()

    @Test fun explicitTapOnlyConfirmedByObservationAndCancellationStopsSession() = runTest {
        var parked = true
        var reads = 0
        var writes = 0
        var actual = NetworkCommandState(wifi = AuditState.ON, wifiIdentity = wifiIdentity)
        val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler), events = { events },
            observe = { reads++; actual }, request = { _, authorize ->
                if (authorize()) { writes++; true } else false
            }, parkedNow = { parked },
        )
        controller.start()
        runCurrent()
        assertEquals(0, writes)
        controller.tap(NetworkControlId.WIFI)
        controller.tap(NetworkControlId.WIFI)
        runCurrent()
        assertEquals(1, writes)
        assertEquals(AuditState.ON, controller.state.value.wifi)
        assertNotNull(controller.state.value.pending)
        actual = NetworkCommandState(wifi = AuditState.OFF, wifiIdentity = wifiIdentity)
        events.tryEmit(Unit)
        runCurrent()
        assertEquals(AuditState.OFF, controller.state.value.wifi)
        assertNull(controller.state.value.pending)
        parked = false
        controller.tap(NetworkControlId.WIFI)
        runCurrent()
        assertEquals(1, writes)
        controller.stop()
        runCurrent()
        val count = reads
        events.tryEmit(Unit)
        runCurrent()
        assertEquals(count, reads)
        assertEquals(NetworkCommandState(), controller.state.value)
    }

    @Test fun terminalDiagnosticsOnlyForAdmittedActionAndNeverOptimistic() = runTest {
        var actual = NetworkCommandState(wifi = AuditState.ON, wifiIdentity = wifiIdentity)
        val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val messages = mutableListOf<NetworkCommandDiagnostic>()
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler), events = { events },
            observe = { actual }, request = { _, authorize -> authorize() },
            parkedNow = { true }, onTerminal = { messages += it },
        )
        controller.start()
        runCurrent()
        controller.tap(NetworkControlId.MOBILE) // unknown: not admitted
        events.tryEmit(Unit)
        runCurrent()
        assertTrue(messages.isEmpty())
        controller.tap(NetworkControlId.WIFI)
        runCurrent()
        assertTrue(messages.isEmpty()) // acceptance is not confirmation
        actual = NetworkCommandState(wifi = AuditState.OFF, wifiIdentity = wifiIdentity)
        events.tryEmit(Unit)
        runCurrent()
        assertEquals(listOf(NetworkCommandDiagnostic(NetworkControlId.WIFI,
            NetworkCommandOutcome.CONFIRMED, true)), messages)
        events.tryEmit(Unit)
        controller.stop()
        runCurrent()
        assertEquals(1, messages.size)
    }

    @Test fun rejectedRequestCannotReappearFromUnrelatedEventInSameSession() = runTest {
        val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        var requests = 0
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler), events = { events },
            observe = { NetworkCommandState(AuditState.ON, AuditState.OFF, wifiIdentity = wifiIdentity, mobileIdentity = mobileIdentity) },
            request = { _, _ -> requests++; false }, parkedNow = { true },
        )
        controller.start()
        runCurrent()
        controller.tap(NetworkControlId.WIFI)
        runCurrent()
        assertEquals(AuditState.UNKNOWN, controller.state.value.wifi)
        events.tryEmit(Unit)
        runCurrent()
        assertEquals(AuditState.UNKNOWN, controller.state.value.wifi)
        assertEquals(AuditState.OFF, controller.state.value.mobile)
        controller.tap(NetworkControlId.WIFI)
        runCurrent()
        assertEquals(1, requests)
        controller.stop()
        controller.start()
        runCurrent()
        assertEquals(AuditState.ON, controller.state.value.wifi)
        controller.stop()
    }

    @Test fun defaultReplacementBetweenAdmissionAndExecutionNeverCallsWriter() = runTest {
        var actual = NetworkCommandState(mobile = AuditState.ON, mobileIdentity = mobileIdentity)
        var writerCalls = 0
        val messages = mutableListOf<NetworkCommandDiagnostic>()
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler),
            events = { MutableSharedFlow<Unit>() }, observe = { actual },
            request = { _, _ -> writerCalls++; true }, parkedNow = { true },
            onTerminal = { messages += it },
        )
        controller.start()
        runCurrent()
        controller.tap(NetworkControlId.MOBILE)
        actual = NetworkCommandState(mobile = AuditState.ON, mobileIdentity = NetworkBindingIdentity())
        runCurrent()
        assertEquals(0, writerCalls)
        assertNull(controller.state.value.pending)
        assertSame(actual.mobileIdentity, controller.state.value.mobileIdentity)
        assertEquals(AuditState.ON, controller.state.value.mobile)
        assertEquals(listOf(NetworkCommandDiagnostic(NetworkControlId.MOBILE,
            NetworkCommandOutcome.BINDING_CHANGED, false)), messages)
        controller.stop()
    }

    @Test fun lostParkCannotDeferAnIntentUntilParkReturns() = runTest {
        var parked = true
        var writes = 0
        val messages = mutableListOf<NetworkCommandDiagnostic>()
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler),
            events = { MutableSharedFlow<Unit>() },
            observe = { NetworkCommandState(wifi = AuditState.ON, wifiIdentity = wifiIdentity) },
            request = { _, authorize -> if (authorize()) { writes++; true } else false },
            parkedNow = { parked }, onTerminal = { messages += it },
        )
        controller.start()
        runCurrent()
        controller.tap(NetworkControlId.WIFI)
        parked = false
        controller.onParkLost()
        parked = true
        runCurrent()
        assertEquals(0, writes)
        assertNull(controller.state.value.pending)
        controller.stop()
        assertEquals(listOf(NetworkCommandDiagnostic(NetworkControlId.WIFI,
            NetworkCommandOutcome.CANCELLED_PARK_LOST, false)), messages)
    }

    @Test fun staleAuthorizationAtExecutionAndConfirmationDeadlineFailClosed() = runTest {
        var parked = true
        var writes = 0
        val messages = mutableListOf<NetworkCommandDiagnostic>()
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler),
            events = { MutableSharedFlow<Unit>() }, observe = {
                NetworkCommandState(wifi = AuditState.ON, mobile = AuditState.ON, wifiIdentity = wifiIdentity, mobileIdentity = mobileIdentity)
            },
            request = { _, authorize -> if (authorize()) { writes++; true } else false },
            parkedNow = { parked }, onTerminal = { messages += it },
        )
        controller.start()
        runCurrent()
        controller.tap(NetworkControlId.WIFI)
        parked = false
        runCurrent()
        assertEquals(0, writes)
        assertEquals(AuditState.UNKNOWN, controller.state.value.wifi)
        controller.stop()
        parked = true
        controller.start()
        runCurrent()
        controller.tap(NetworkControlId.WIFI)
        runCurrent()
        assertEquals(1, writes)
        advanceTimeBy(NETWORK_CONFIRMATION_MS + 1)
        runCurrent()
        assertEquals(AuditState.UNKNOWN, controller.state.value.wifi)
        assertEquals(AuditState.ON, controller.state.value.mobile)
        assertNull(controller.state.value.pending)
        controller.stop()
        assertEquals(listOf(
            NetworkCommandDiagnostic(NetworkControlId.WIFI, NetworkCommandOutcome.REQUEST_REJECTED_OR_UNAVAILABLE, false),
            NetworkCommandDiagnostic(NetworkControlId.WIFI, NetworkCommandOutcome.TIMEOUT, true),
        ), messages)
        assertEquals("networkCommand control=WIFI outcome=TIMEOUT requestAcceptanceObserved=true",
            messages.last().logLine())
    }

    @Test fun initialRefreshAfterRestartUsesNewExactOwnerNotOldBinding() = runTest {
        var platformOwner: kotlinx.coroutines.Job? = null
        val reads = mutableListOf<Boolean>()
        val ownerEvents = mutableListOf<kotlinx.coroutines.Job?>()
        val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler),
            events = { error("Legacy events must not run") }, observe = { error("Legacy observe must not run") },
            request = { _, _ -> error("No request expected") }, parkedNow = { true },
            eventsForOwner = { token -> platformOwner = token; events },
            observeForOwner = { token ->
                val matching = platformOwner === token
                reads += matching
                if (matching) NetworkCommandState(wifi = AuditState.ON, wifiIdentity = wifiIdentity)
                else NetworkCommandState()
            },
            ownerChanged = { ownerEvents += it },
        )
        controller.start()
        runCurrent()
        assertEquals(listOf(false), reads)
        events.tryEmit(Unit)
        runCurrent()
        assertEquals(AuditState.ON, controller.state.value.wifi)
        val prior = platformOwner
        controller.stop() // platform binding deliberately remains old during teardown
        controller.start()
        runCurrent()
        assertEquals(false, reads.last())
        assertNotSame(prior, platformOwner)
        assertEquals(AuditState.UNKNOWN, controller.state.value.wifi)
        assertNull(ownerEvents[1])
        assertNotSame(ownerEvents[0], ownerEvents[2])
        controller.stop()
        runCurrent()
    }
}
