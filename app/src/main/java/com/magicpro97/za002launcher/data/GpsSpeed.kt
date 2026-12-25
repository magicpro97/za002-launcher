package com.magicpro97.za002launcher.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import com.magicpro97.za002launcher.domain.displaySpeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

private const val SPEED_CORRECTION = "speed_correction_value"
private const val SPEED_UNIT = "preferred_speed_unit"

/** The speed tile is useless without fine location; the value stays a dash until it is granted. */
internal fun Context.hasFineLocation(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/** The weather card works with a coarse fix; asked for when the home starts. */
internal fun Context.hasCoarseLocation(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/**
 * GPS at 1 Hz with no minimum distance: with one, a car standing still is as silent as a lost signal, and
 * the tile takes silence for a loss. Caller already holds fine location;
 * a revoked one throws SecurityException inside [listenerFlow], which completes the flow empty.
 */
@SuppressLint("MissingPermission")
internal fun Context.gpsSpeed(): Flow<Int> {
    val appCtx = applicationContext
    val manager = appCtx.getSystemService(LocationManager::class.java) ?: return emptyFlow()
    // Cache unit & correction settings once per stream instead of 2 Settings.System IPC reads/sec.
    val useMph = (appCtx.readSettingsInt(SPEED_UNIT) ?: 0) != 0
    val correction = appCtx.readSettingsInt(SPEED_CORRECTION) ?: 0
    return listenerFlow<Location> { sink ->
        // LocationListenerCompat implements API-29 abstract callbacks (onStatusChanged/ProviderEnabled/Disabled).
        val listener = LocationListenerCompat { sink(it) }
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
        ({ manager.removeUpdates(listener) })
    }.map { displaySpeed(it.speed, useMph, correction) }
}
