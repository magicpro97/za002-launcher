package com.magicpro97.za002launcher.domain.battery

import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.firstReading

/** Without the USB bus the vendor's settings mirror wins, then the MCU, then the scraped screen. */
internal fun batteryReading(settings: Int?, mcu: Int?, accessibility: Int?): Reading<Int> =
    firstReading(Source.SETTINGS to settings, Source.MCU to mcu, Source.ACCESSIBILITY to accessibility)
