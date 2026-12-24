package com.magicpro97.za002launcher

import android.os.RemoteException
import com.hcn.autocan.hiworld.gm.air.AIR
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.climate.RANK_POLL
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AutoCan AIDL link as it behaved before round 31: bind, register, push, death and rebind. */
class CarSignalsAidlTest {

    private fun air(fan: Int, left: String? = "22.5") =
        AIR(powerFlag = 1, windLevel = fan, windMode = 2, leftTempNum = left, rightTempNum = "24.0")

    @Test
    fun aPushIsAppliedAndCachedBeforeTheVendorCallReturns() = CarSignalsHarness().use { car ->
        car.start()
        car.connectAir()
        val callback = checkNotNull(car.air.callback)
        // The vendor calls in on a binder thread and waits, so the reading must be there when it returns.
        lateinit var vendor: Thread
        var seenOnReturn: Int? = null
        thread {
            vendor = Thread.currentThread()
            callback.CallBackEvent(air(3))
            seenOnReturn = (car.signals.climate.value.value ?: ClimateState()).fanLevel
        }.join()
        assertEquals(3, seenOnReturn)
        assertEquals(ClimateState(true, "22.5", "24.0", 3, 2), (car.signals.climate.value.value ?: ClimateState()))
        assertEquals("true|22.5|24.0|3|2", car.prefs["car_climate_last/frame"])
        assertEquals(setOf(vendor), car.probeThreads("air first callback"))
        callback.CallBackEvent(null)
        callback.CallBackEvent(air(4))
        assertEquals(4, (car.signals.climate.value.value ?: ClimateState()).fanLevel)
        assertEquals("the first callback is logged once", 1, car.probed("air first callback").size)
        car.signals.climateSource.absorb("windLevel", "7", RANK_POLL)
        assertEquals("a poll never overwrites a push", 4, (car.signals.climate.value.value ?: ClimateState()).fanLevel)
    }

    @Test
    fun aBlankResetOnlyCountsWhileNothingIsKnown() = CarSignalsHarness().use { car ->
        car.start()
        car.connectAir()
        val callback = checkNotNull(car.air.callback)
        val blank = AIR(0, 0, 0, null, null)
        callback.CallBackEvent(blank)
        assertEquals(ClimateState(acOn = false, fanLevel = 0, airFlow = 0), (car.signals.climate.value.value ?: ClimateState()))
        callback.CallBackEvent(air(3))
        callback.CallBackEvent(blank)
        assertEquals(3, (car.signals.climate.value.value ?: ClimateState()).fanLevel)
        assertEquals(1, car.probed("air blank reset").size)
    }

    @Test
    fun noPushOfABurstIsLost() = CarSignalsHarness().use { car ->
        car.start()
        car.connectAir()
        val callback = checkNotNull(car.air.callback)
        repeat(1_000) { i ->
            callback.CallBackEvent(air(i))
            assertEquals(i, (car.signals.climate.value.value ?: ClimateState()).fanLevel)
        }
    }

    @Test
    fun aFailedPushDoesNotEndTheLink() = CarSignalsHarness().use { car ->
        car.start()
        car.connectAir()
        val callback = checkNotNull(car.air.callback)
        car.prefsFailure = IllegalStateException("disk")
        runCatching { callback.CallBackEvent(air(3)) }
        car.prefsFailure = null
        callback.CallBackEvent(air(4))
        assertEquals(4, (car.signals.climate.value.value ?: ClimateState()).fanLevel)
        assertEquals("true|22.5|24.0|4|2", car.prefs["car_climate_last/frame"])
    }

    @Test
    fun aDeadServiceClearsTheClimateAndIsBoundAgainAfterOneSecond() = CarSignalsHarness().use { car ->
        car.start()
        car.connectAir()
        checkNotNull(car.air.callback).CallBackEvent(air(3))
        car.airBinds.last().onServiceDisconnected(null)
        assertEquals(ClimateState(), (car.signals.climate.value.value ?: ClimateState()))
        car.clock.advance(999)
        assertEquals(1, car.airBinds.size)
        car.clock.advance(1)
        assertEquals("unbound first, or the bind is a no-op", 1, car.unbinds)
        assertEquals(2, car.airBinds.size)
        car.connectAir()
        assertEquals(2, car.air.registers)
        checkNotNull(car.air.callback).CallBackEvent(air(5))
        assertEquals(5, (car.signals.climate.value.value ?: ClimateState()).fanLevel)
    }

    @Test
    fun retriesBackOffFromOneToThirtySecondsAndResetOnSuccess() = CarSignalsHarness().use { car ->
        car.bindResult = { false }
        car.start()
        var binds = 1
        for (seconds in listOf(1, 2, 4, 8, 16, 30, 30)) {
            car.clock.advance(seconds * 1_000L - 1)
            assertEquals("waits $seconds s", binds, car.airBinds.size)
            car.clock.advance(1)
            assertEquals(++binds, car.airBinds.size)
        }
        car.bindResult = { true }
        car.clock.advance(30_000)
        car.connectAir()
        car.airBinds.last().onServiceDisconnected(null)
        val before = car.airBinds.size
        car.clock.advance(1_000)
        assertEquals("a good link starts over at 1 s", before + 1, car.airBinds.size)
    }

    @Test
    fun refusedBindRegisterAndForeignBindersAreRetried() {
        CarSignalsHarness().use { car ->
            car.bindResult = { throw SecurityException("no") }
            car.start()
            assertEquals(1, car.probed("air bind refused").size)
            car.clock.advance(1_000)
            assertEquals(2, car.airBinds.size)
        }
        CarSignalsHarness().use { car ->
            car.start()
            car.air.onRegister = { throw RemoteException() }
            car.connectAir()
            assertNull(car.air.callback)
            car.clock.advance(1_000)
            assertEquals(2, car.airBinds.size)
            assertEquals(1, car.unbinds)
        }
        CarSignalsHarness().use { car ->
            car.start()
            car.connectAir(iface = "some.other.IFace")
            assertEquals("a foreign binder is never called", 0, car.air.registers)
            car.clock.advance(1_000)
            assertEquals(2, car.airBinds.size)
        }
        CarSignalsHarness().use { car ->
            car.start()
            car.airBinds.last().onServiceConnected(null, null)
            car.clock.advance(1_000)
            assertEquals(2, car.airBinds.size)
        }
    }

    @Test
    fun aBuildWithoutAutoCanIsNeverBoundOrRetried() = CarSignalsHarness().use { car ->
        car.autoCanInstalled = false
        car.start()
        car.clock.advance(120_000)
        assertEquals(0, car.airBinds.size)
        assertEquals(1, car.probed("air no CanService").size)
    }

    @Test
    fun startTwiceBindsOnceAndStopReleasesOnce() {
        val car = CarSignalsHarness()
        car.use {
            car.start()
            car.start()
            assertEquals(1, car.airBinds.size)
            car.connectAir()
            assertNotNull(car.air.callback)
            car.signals.stop()
            assertEquals("released on the worker", 0, car.unbinds)
            car.clock.advance(0)
            assertEquals(1, car.air.unregisters)
            assertNull(car.air.callback)
            assertEquals(1, car.unbinds)
            car.clock.advance(120_000)
            assertEquals("no rebind after stop", 1, car.airBinds.size)
        }
        assertEquals(1, car.unbinds)
    }

    @Test
    fun stopCancelsAPendingRetry() = CarSignalsHarness().use { car ->
        car.bindResult = { false }
        car.start()
        car.signals.stop()
        car.clock.advance(120_000)
        assertEquals(1, car.airBinds.size)
        assertTrue(car.probed("binder call unRegisterCallBack").isEmpty())
    }
}
