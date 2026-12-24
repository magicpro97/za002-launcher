package com.magicpro97.za002launcher.domain.gear

import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source

/** USB gear supersedes the Settings mirror; a positive MCU reverse is independent of both. */
internal data class ReverseInputs(
    val usbGear: String? = null,
    val mirroredGear: String? = null,
    val mcuReverse: Boolean = false,
) {
    val active: Boolean get() = mcuReverse || (usbGear ?: mirroredGear) == "R"

    /** The gear these inputs amount to and who decided it; R here is exactly [active]. */
    val reading: Reading<String> get() = when {
        mcuReverse -> Reading("R", Source.MCU)
        usbGear != null -> Reading(usbGear, Source.USB)
        else -> Reading(mirroredGear, Source.SETTINGS.takeIf { mirroredGear != null })
    }

    override fun toString() = "usb=${usbGear ?: "-"} settings=${mirroredGear ?: "-"} mcu=$mcuReverse"
}
