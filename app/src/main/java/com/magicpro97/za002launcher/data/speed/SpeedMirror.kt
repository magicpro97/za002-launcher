package com.magicpro97.za002launcher.data.speed

import android.content.Context
import com.magicpro97.za002launcher.data.readSettingsInt
import com.magicpro97.za002launcher.domain.speed.resolveCanSpeed
internal const val CAN_SPEED_KEY = "car_speed_value"
internal const val CAN_SPEED_SHOW_KEY = "car_speed_show"

/** The speed AutoCan mirrors from the bus, null when the key is absent or only seeded. */
internal fun Context.readMirroredSpeed(): Int? =
    resolveCanSpeed(readSettingsInt(CAN_SPEED_KEY), readSettingsInt(CAN_SPEED_SHOW_KEY))
