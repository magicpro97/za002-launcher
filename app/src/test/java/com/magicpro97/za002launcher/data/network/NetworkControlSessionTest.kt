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
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler),
            events = { MutableSharedFlow<Unit>() }, observe = { actual },
            request = { _, _ -> writerCalls++; true }, parkedNow = { true },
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
        controller.stop()
    }

    @Test fun lostParkCannotDeferAnIntentUntilParkReturns() = runTest {
        var parked = true
        var writes = 0
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler),
            events = { MutableSharedFlow<Unit>() },
            observe = { NetworkCommandState(wifi = AuditState.ON, wifiIdentity = wifiIdentity) },
            request = { _, authorize -> if (authorize()) { writes++; true } else false },
            parkedNow = { parked },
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
    }

    @Test fun staleAuthorizationAtExecutionAndConfirmationDeadlineFailClosed() = runTest {
        var parked = true
        var writes = 0
        val controller = NetworkControlSession(
            scope = this, io = StandardTestDispatcher(testScheduler),
            events = { MutableSharedFlow<Unit>() }, observe = {
                NetworkCommandState(wifi = AuditState.ON, mobile = AuditState.ON, wifiIdentity = wifiIdentity, mobileIdentity = mobileIdentity)
            },
            request = { _, authorize -> if (authorize()) { writes++; true } else false },
            parkedNow = { parked },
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
    }
}
