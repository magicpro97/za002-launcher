package com.magicpro97.za002launcher

import android.os.RemoteException
import com.magicpro97.za002launcher.data.speed.CAN_SPEED_KEY
import com.magicpro97.za002launcher.data.speed.CAN_SPEED_SHOW_KEY
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.parseVf3CanFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Settings/MCU poll as it ran before round 29: source order, cadence and what a failure does. */
class CarSignalsPollTest {

    @Test
    fun mirrorsSpeedAndGearOncePerSecond() = CarSignalsHarness().use { car ->
        car.setting(CAN_SPEED_KEY, 0)
        car.setting(CAN_SPEED_SHOW_KEY, 0)
        car.setting(GEAR_KEY, 100)
        car.start()
        assertNull("AutoCan's seeded 0 is not a reading", car.signals.canSpeed.value)
        assertEquals("D", car.signals.gear.value)

        car.setting(CAN_SPEED_KEY, 42)
        car.setting(GEAR_KEY, 102)
        car.clock.advance(999)
        assertNull(car.signals.canSpeed.value)
        assertFalse(car.bus.reversing)
        car.clock.advance(1)
        assertEquals(42, car.signals.canSpeed.value)
        assertEquals("R", car.signals.gear.value)
        assertTrue("the mirrored R opens the reverse camera", car.bus.reversing)

        car.setting(CAN_SPEED_KEY, null)
        car.setting(GEAR_KEY, -1)
        car.clock.advance(1_000)
        assertNull("a lost CAN speed hands over to GPS", car.signals.canSpeed.value)
        assertNull(car.signals.gear.value)
        assertFalse(car.bus.reversing)
    }

    @Test
    fun liveUsbKeepsTheGearMirrorFreshAndSlowsThePollToTwoSeconds() = CarSignalsHarness().use { car ->
        car.setting(CAN_SPEED_KEY, 10)
        car.setting("car_battery_volume", 50)
        car.start()
        val frame = ByteArray(20).also {
            byteArrayOf(0x2e, 0x03, 0x10).copyInto(it)
            it[19] = 0xec.toByte()
        }
        car.usbFrame(checkNotNull(parseVf3CanFrame(frame)))
        car.setting(CAN_SPEED_KEY, 20)
        car.setting("car_battery_volume", 60)
        car.setting(GEAR_KEY, 102)
        car.clock.advance(1_000)
        assertTrue("R is mirrored before the USB shortcut", car.bus.reversing)
        assertEquals("USB speed owns the tile, the mirror is not read", 10, car.signals.canSpeed.value)
        assertEquals(50, car.signals.battery.value.value)

        car.setting(GEAR_KEY, 100)
        car.clock.advance(1_999)
        assertTrue(car.bus.reversing)
        car.clock.advance(1)
        assertFalse(car.bus.reversing)

        car.usbFrame(null)
        car.clock.advance(2_000)
        assertEquals("the fallback resumes once USB goes quiet", 20, car.signals.canSpeed.value)
        assertEquals(60, car.signals.battery.value.value)
    }

    /** The car on 26 Dec: 51% scraped once came back for 18 hours whenever USB went quiet. */
    @Test
    fun theBatteryIsBlankOnceUsbGoesQuiet() = CarSignalsHarness().use { car ->
        car.start()
        assertNull(car.signals.battery.value.value)
        val raw = "2E 03 10 03 00 00 80 00 50 80 00 20 03 03 24 02 EE 02 64 F9".split(" ").map { it.toInt(16).toByte() }
        val frame = checkNotNull(parseVf3CanFrame(raw.toByteArray()))
        assertEquals(36, frame.batteryPercent)
        car.usbFrame(frame)
        car.clock.advance(2_000)
        car.usbFrame(null)
        car.clock.advance(2_000)
        assertNull(car.signals.battery.value.value)
    }

    @Test
    fun unverifiedMcuIsNeverBoundAndSettingsIsAuthoritative() = CarSignalsHarness().use { car ->
        car.mcuInstalled = true // Presence and numeric range are not a verified traction contract.
        car.start()
        assertEquals(0, car.mcuBinds.size)
        assertNull(car.signals.battery.value.value)
        car.setting("car_battery_volume", 80)
        car.clock.advance(1_000)
        assertEquals(80, car.signals.battery.value.value)
        car.setting("car_battery_volume", 101)
        car.clock.advance(5_000)
        assertNull(car.signals.battery.value.value)
        assertEquals(0, car.mcuBinds.size)
    }

    @Test
    fun blockedMirrorReadCannotPublishAfterStop() = CarSignalsHarness().use { car ->
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        car.start()
        car.setting(GEAR_KEY, 102)
        android.provider.Settings.System.beforeRead = java.util.function.Consumer { key ->
            if (key == GEAR_KEY) {
                entered.countDown()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
        }
        val worker = kotlin.concurrent.thread { car.clock.advance(1_000) }
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            car.signals.stop()
        } finally {
            release.countDown()
            worker.join(5_000)
        }
        car.clock.advance(0)
        assertNull(car.signals.gear.value)
        assertNull(car.signals.battery.value.value)
        assertFalse(car.bus.reversing)
    }

    @Test
    fun accessibilityClimateFillsGapsAndIsCached() = CarSignalsHarness().use { car ->
        car.prefs["car_climate_last/frame"] = "true|22.5|?|3|2"
        car.start()
        assertEquals(ClimateState(true, "22.5", null, 3, 2), (car.signals.climate.value.value ?: ClimateState()))
        car.a11y.publish(ClimateState(rightTemp = "24.0", fanLevel = 4))
        car.clock.advance(1_000)
        assertEquals(ClimateState(true, "22.5", "24.0", 4, 2), (car.signals.climate.value.value ?: ClimateState()))
        assertEquals("true|22.5|24.0|4|2", car.prefs["car_climate_last/frame"])
    }

    @Test
    fun stopEndsThePollAndClearsTheReadings() {
        val car = CarSignalsHarness()
        car.use {
            car.setting(CAN_SPEED_KEY, 42)
            car.setting("car_battery_volume", 80)
            car.start()
            car.broadcast("android.mcu.device.action.PARKING", "state" to true)
            assertEquals(true, car.signals.parking.value.value)
            car.signals.stop()
            assertNull("a new start must not show the old brake", car.signals.parking.value.value)
            assertNull(car.signals.canSpeed.value)
            assertNull(car.signals.battery.value.value)
            assertNull(car.signals.gear.value)
            car.clock.advance(60_000)
            assertNull(car.signals.canSpeed.value)
            assertEquals(0, car.clock.pending())
        }
    }
}
