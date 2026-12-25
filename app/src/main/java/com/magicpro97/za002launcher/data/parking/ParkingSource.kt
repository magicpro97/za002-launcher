package com.magicpro97.za002launcher.data.parking

import android.content.Intent
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.parking.mcuFlag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val ACTION_MCU_PARKING = "android.mcu.device.action.PARKING"

/** Parking brake telltale from the MCU broadcast, used while no USB frame carries it. */
internal class ParkingSource(private val probe: (String) -> Unit) {
    private val _reading = MutableStateFlow(Reading<Boolean>(null, null))
    val reading: StateFlow<Reading<Boolean>> = _reading.asStateFlow()

    fun onBroadcast(intent: Intent) {
        val park = intent.readMcuFlag()
        if (park != null) {
            _reading.value = Reading(park, Source.BROADCAST)
            probe("mcu parking=$park")
        }
    }

    fun clear() { _reading.value = Reading(null, null) }
}

/** Extract boolean state from an HCN MCU broadcast intent (may carry boolean or int 0/1 extra). */
private fun Intent.readMcuFlag(): Boolean? {
    val e = extras ?: return null
    for (key in e.keySet()) {
        @Suppress("DEPRECATION")
        mcuFlag(e.get(key))?.let { return it }
    }
    return null
}
