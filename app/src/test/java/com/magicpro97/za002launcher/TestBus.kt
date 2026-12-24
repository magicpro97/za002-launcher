package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.adas.AdasInputs
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.signals.TurnSignals
import com.magicpro97.za002launcher.data.speed.UsbSpeed
import com.magicpro97.za002launcher.data.usb.UsbFrameRouter

/** The owners a USB frame reaches, wired as Hilt wires them. */
internal class TestBus(probe: (String) -> Unit = {}) {
    val speed = UsbSpeed()
    val signals = TurnSignals()
    val lock = DrivingLock()
    val adas = AdasInputs()
    val gears = GearSource(probe)
    val router = UsbFrameRouter(speed, signals, lock, adas, gears)

    val reversing get() = gears.reversing
    val mcuReversing get() = gears.mcuReversing
    val reverseChanges get() = gears.reverseChanges
    var gear: String? by gears::gear
    fun setMcuReverse(active: Boolean) = gears.setMcuReverse(active)
    fun setMirroredGear(gear: String?) = gears.setMirroredGear(gear)
    fun updateMotion(speedKmh: Int?, leftSignal: Boolean, rightSignal: Boolean) {
        speed.update(speedKmh)
        signals.update(leftSignal, rightSignal)
    }
    fun clear() = router.clear()
}
