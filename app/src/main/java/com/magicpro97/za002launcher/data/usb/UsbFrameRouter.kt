package com.magicpro97.za002launcher.data.usb

import com.magicpro97.za002launcher.data.adas.AdasInputs
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.signals.TurnSignals
import com.magicpro97.za002launcher.data.speed.UsbSpeed
import javax.inject.Inject
import javax.inject.Singleton

/** The owners a decoded USB frame is written to. */
@Singleton
internal class UsbFrameRouter @Inject constructor(
    val speed: UsbSpeed,
    val signals: TurnSignals,
    val lock: DrivingLock,
    val adas: AdasInputs,
    val gear: GearSource,
) {
    /** The reader whose frames are on the bus now. Only it may clear them; null once cleared. */
    @Volatile var writer: Any? = null

    fun clear() {
        writer = null
        adas.clear()
        lock.clear()
        speed.update(null)
        signals.update(left = false, right = false)
        gear.gear = null
    }
}
