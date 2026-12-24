package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which source each tile shows, with and without a live USB frame. */
class VehicleMergeTest {
    private val fallbackClimate = ClimateState(acOn = true, leftTemp = "22.5", rightTemp = "24.0", fanLevel = 3, airFlow = 2)

    private fun merge(usb: Vf3CanFrame?, battery: Int? = 60, speed: Int? = 12, gear: String? = "P", parking: Boolean? = true) =
        mergeVehicleWithUsb(
            VehicleFallback(Reading(fallbackClimate, Source.AIDL), Reading(battery, Source.SETTINGS), speed, gear, Reading(parking, Source.BROADCAST)), usb,
        )

    private fun frame(battery: Int? = 71, gear: String? = "D", fan: Int? = 1, flow: Int? = 4) = Vf3CanFrame(
        speedKmh = 0, gear = gear, parkingBrake = false, doorMask = 5, trunkOpen = true, seatbeltWarn = true,
        climateFlow = flow, fanLevel = fan, acOn = false, ready = true, eco = true, batteryPercent = battery,
        rangeKm = null, powerPercent = 9, turnLeft = true, turnRight = false, hazard = true, highBeam = true,
        lowBeam = false, fogLight = true,
    )

    @Test fun withoutUsbEveryTileShowsItsFallback() {
        assertEquals(
            TelemetryState(climate = fallbackClimate, battery = 60, canSpeed = 12, gear = "P", parkingOn = true),
            merge(null),
        )
        assertEquals(TelemetryState(climate = fallbackClimate), merge(null, null, null, null, null))
    }

    @Test fun usbWinsAndFillsOnlyTheHolesItMayFill() {
        val live = merge(frame())
        assertEquals(
            TelemetryState(
                climate = ClimateState(acOn = false, leftTemp = "22.5", rightTemp = "24.0", fanLevel = 1, airFlow = 4),
                battery = 71, rangeKm = null, canSpeed = 0, gear = "D", parkingOn = false, doorMask = 5, doorOpen = true,
                trunkOpen = true, seatbeltWarn = true, turnLeft = true, turnRight = false, hazard = true, highBeam = true,
                lowBeam = false, fogLight = true, readyOn = true, ecoOn = true, usbCanLive = true,
            ),
            live,
        )
        val holes = merge(frame(battery = null, gear = null, fan = null, flow = null))
        assertEquals("battery falls back", 60, holes.battery)
        assertEquals("gear falls back", "P", holes.gear)
        assertEquals("a silent blower is off, not the old fan level", null, holes.climate.fanLevel)
        assertEquals(null, holes.climate.airFlow)
        assertEquals("USB standstill beats a stale mirror", 0, holes.canSpeed)
    }
}
