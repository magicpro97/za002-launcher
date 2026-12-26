package com.magicpro97.za002launcher.domain.battery

import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.firstReading

/** Without the USB bus the vendor's settings mirror wins, then the MCU; else the tile is blank. */
internal fun batteryReading(settings: Int?, mcu: Int?): Reading<Int> =
    firstReading(Source.SETTINGS to settings, Source.MCU to mcu)
