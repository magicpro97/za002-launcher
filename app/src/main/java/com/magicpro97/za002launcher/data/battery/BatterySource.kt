package com.magicpro97.za002launcher.data.battery

import android.content.Context
import com.magicpro97.za002launcher.data.readBatteryPercent
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.battery.batteryReading

/** Verified Settings mirror only. No supported traction-percent MCU contract is documented.
 * A descriptor, numeric range, or matching method name is insufficient: ZA002's actual
 * IMcuManager.getBattery returns 12V accessory voltage and has different transaction layout.
 * A future documented contract must be reviewed independently before adding a Binder path. */
internal class BatterySource(private val context: Context) {
    fun read(): Reading<Int> = batteryReading(context.readBatteryPercent(), null)
}
