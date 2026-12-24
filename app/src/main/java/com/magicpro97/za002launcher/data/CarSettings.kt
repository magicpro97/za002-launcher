package com.magicpro97.za002launcher.data

import android.content.Context
import android.provider.Settings

private const val BATTERY_KEY = "car_battery_volume"

/** One Settings.System int, or null when the key is missing or the namespace refuses the read. */
internal fun Context.readSettingsInt(key: String): Int? = try {
    Settings.System.getInt(contentResolver, key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
} catch (e: SecurityException) {
    null
}

/**
 * Battery percent from the vendor's own settings mirror. Reading Settings.System needs no
 * permission and throws SecurityException on a locked key, so both cases fall back to null.
 */
internal fun Context.readBatteryPercent(): Int? = try {
    Settings.System.getInt(contentResolver, BATTERY_KEY, -1).takeIf { it in 0..100 }
} catch (e: SecurityException) {
    null
}

/** Where the last pushed frame lives; pushes are change-driven, so it stays true until the next one. */
private fun Context.climatePrefs() = getSharedPreferences("car_climate_last", Context.MODE_PRIVATE)

internal fun Context.readClimateFrame(): String? = climatePrefs().getString("frame", null)

internal fun Context.saveClimateFrame(frame: String) = climatePrefs().edit().putString("frame", frame).apply()
