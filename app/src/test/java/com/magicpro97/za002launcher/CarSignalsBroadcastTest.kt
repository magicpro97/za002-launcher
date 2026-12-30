package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.speed.CAN_SPEED_KEY
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.climate.RANK_POLL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

private const val PARKING = "android.mcu.device.action.PARKING"
private const val AIR_INFO = "ACTION_AIR_INFO"

/** The climate/parking broadcasts as they behaved before round 30: delivery, thread, registration. */
class CarSignalsBroadcastTest {

    @Test
    fun parkingFollowsTheFirstReadableExtraAndKeepsTheLastState() = CarSignalsHarness().use { car ->
        car.start()
        assertNull(car.signals.parking.value.value)
        car.broadcast(PARKING, "junk" to "?", "state" to 1)
        assertEquals(true, car.signals.parking.value.value)
        car.broadcast(PARKING, "junk" to "?")
        assertEquals("unreadable extras change nothing", true, car.signals.parking.value.value)
        car.broadcast(PARKING, "state" to false)
        assertEquals(false, car.signals.parking.value.value)
        car.broadcast("other.ACTION", "state" to true)
        assertEquals(false, car.signals.parking.value.value)
        assertEquals(listOf("mcu parking=true", "mcu parking=false"), car.probed("mcu parking"))
    }

    @Test
    fun climateIsAppliedCachedAndOutranksAPoll() = CarSignalsHarness().use { car ->
        car.start()
        car.broadcast(AIR_INFO)
        assertEquals(emptyList<String>(), car.probed("air broadcast"))
        car.broadcast(
            AIR_INFO, "KEY_VALUE_LEFT_TEMP" to "22.5", "KEY_VALUE_RIGHT_TEMP" to "HI",
            "KEY_VALUE_WIND_LEVEL" to 3, "KEY_VALUE_WINDMODE" to 2, "KEY_VALUE_ACFLAG" to 1,
        )
        val pushed = ClimateState(true, "22.5", "HI", 3, 2)
        assertEquals(pushed, (car.signals.climate.value.value ?: ClimateState()))
        car.clock.advance(0)
        assertEquals("true|22.5|HI|3|2", car.prefs["car_climate_last/frame"])
        assertEquals(1, car.probed("air broadcast").size)
        car.signals.climateSource.absorb("windLevel", "7", RANK_POLL)
        assertEquals("a poll never overwrites a push", pushed, (car.signals.climate.value.value ?: ClimateState()))
    }

    @Test
    fun everyEventOfABurstIsHandledInOrderBeforeOnReceiveReturns() = CarSignalsHarness().use { car ->
        car.start()
        repeat(1_000) { i ->
            car.broadcast(PARKING, "state" to (i % 2))
            assertEquals(i % 2 == 1, car.signals.parking.value.value)
        }
        assertEquals(List(1_000) { "mcu parking=${it % 2 == 1}" }, car.probed("mcu parking"))
        assertEquals(setOf(Thread.currentThread()), car.probeThreads("mcu parking"))
    }

    @Test
    fun registersOnceAndUnregistersOnce() {
        val car = CarSignalsHarness()
        car.use {
            car.start()
            car.start()
            assertEquals(1, car.registrations)
            val receiver = car.receivers.single()
            car.signals.stop()
            assertEquals("released on the worker, not by the caller of stop()", 0, car.unregistrations)
            car.clock.advance(0)
            assertEquals(1, car.unregistrations)
            assertSame(car.receivers.firstOrNull(), null)
            checkNotNull(receiver)
        }
        assertEquals(1, car.unregistrations)
    }

    @Test
    fun refusedRegistrationIsLoggedLeavesThePollRunningAndIsRetriedOnTheNextStart() {
        for (failure in listOf(SecurityException("no"), IllegalArgumentException("bad"), IllegalStateException("x"))) {
            CarSignalsHarness().use { car ->
                car.registerResult = { throw failure }
                car.start()
                assertEquals(1, car.probed("binder call air broadcast register").size)
                car.setting(CAN_SPEED_KEY, 9)
                car.clock.advance(1_000)
                assertEquals(9, car.signals.canSpeed.value)
                car.registerResult = {}
                car.start()
                car.broadcast(PARKING, "state" to true)
                assertEquals(true, car.signals.parking.value.value)
                assertEquals(2, car.registrations)
            }
        }
    }
}
