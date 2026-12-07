package com.magicpro97.za002launcher

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.provider.Settings
import android.carsource.IMcuManager
import androidx.core.content.ContextCompat
import com.hcn.autocan.aidl.IAirCallBack
import com.hcn.autocan.aidl.IAirCtrlServices
import com.hcn.autocan.hiworld.gm.air.AIR
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale

/** What the car pane prints for climate; null means no verified reading, so the pane shows a dash. */
internal data class ClimateState(
    val acOn: Boolean? = null,
    val leftTemp: String? = null,
    val rightTemp: String? = null,
    val fanLevel: Int? = null,
)

private const val AUTOCAN_PACKAGE = "com.hcn.autocan"
private const val AUTOCAN_ACTION = "com.hcn.autocan.CanService"
private const val RETRY_MIN_MS = 1_000L
private const val RETRY_MAX_MS = 30_000L
private const val SPEED_CORRECTION = "speed_correction_value"
private const val SPEED_UNIT = "preferred_speed_unit"
private const val MCU_ACTION = "android.carsource.IMcuManager"
private const val BATTERY_KEY = "car_battery_volume"
private const val BATTERY_POLL_MS = 15_000L

/**
 * Read-only vehicle signals: climate over AutoCan's exported AIDL service, speed over GPS.
 *
 * Listens only. Nothing here writes to the car - airCtrl is never sent - the service is bound when
 * the home starts and released on destroy. A build without AutoCan (the emulator) resolves no
 * service and returns, so the pane keeps its dashes and nothing is retried or logged.
 *
 * ponytail: gear, doors, trunk, outdoor temperature and every light but the headlight have no
 * broadcast, provider or AIDL on this unit - they live only inside AutoCan's own CAN decoder - so
 * they are not modelled here.
 */
internal class CarSignals(private val context: Context) {

    private val _climate = MutableStateFlow(ClimateState())
    val climate: StateFlow<ClimateState> = _climate.asStateFlow()

    /** Battery percent from a real source, or null when neither one answers (the pane shows a dash). */
    private val _battery = MutableStateFlow<Int?>(null)
    val battery: StateFlow<Int?> = _battery.asStateFlow()

    private val handler = Handler(Looper.getMainLooper())
    private var bound = false
    private var retryMs = RETRY_MIN_MS
    private var service: IAirCtrlServices? = null

    // The vendor MCU battery service. Bound best-effort; a normal app's call fails (uid system is
    // required), and the emulator has no such service, so both paths fall back to the settings key.
    private var mcuBound = false
    private var mcu: IMcuManager? = null

    private val batteryPoll = Runnable { readBattery() }

    private val callback = object : IAirCallBack.Stub() {
        override fun CallBackEvent(air: AIR?) {
            if (air != null) _climate.value = air.climate()
        }
    }

    /** Unbind first: a dead AutoCan keeps the old ServiceConnection, so a plain bind is a no-op. */
    private val retry = Runnable { unbind(); bind() }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val remote = IAirCtrlServices.Stub.asInterface(binder)
            try {
                remote?.registerCallBack(callback)
                service = remote
                retryMs = RETRY_MIN_MS
            } catch (e: RemoteException) {
                retryLater()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            _climate.value = ClimateState()
            retryLater()
        }
    }

    private val mcuConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            mcu = IMcuManager.Stub.asInterface(binder)
            readBattery()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            mcu = null
        }
    }

    fun start() {
        handler.post {
            bind()
            bindMcu()
            readBattery()
        }
    }

    fun stop() {
        handler.removeCallbacks(retry)
        handler.removeCallbacks(batteryPoll)
        unbind()
        unbindMcu()
        _climate.value = ClimateState()
        _battery.value = null
    }

    private fun bind() {
        if (bound) return
        val intent = Intent(AUTOCAN_ACTION).setPackage(AUTOCAN_PACKAGE)
        if (context.packageManager.resolveService(intent, 0) == null) return
        bound = context.applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        if (!bound) retryLater()
    }

    private fun unbind() {
        if (!bound) return
        try {
            service?.unRegisterCallBack(callback)
        } catch (e: RemoteException) {
            // The service is already gone; unbinding is all that is left to do.
        }
        try {
            context.applicationContext.unbindService(connection)
        } catch (e: IllegalArgumentException) {
            // Not registered (the bind failed): nothing to release.
        }
        bound = false
        service = null
    }

    private fun retryLater() {
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, retryMs)
        retryMs = (retryMs * 2).coerceAtMost(RETRY_MAX_MS)
    }

    /** Best-effort bind to the vendor MCU battery service; skipped when nothing resolves it. */
    private fun bindMcu() {
        if (mcuBound) return
        val intent = Intent(MCU_ACTION)
        if (context.packageManager.resolveService(intent, 0) == null) return
        mcuBound = context.applicationContext.bindService(intent, mcuConnection, Context.BIND_AUTO_CREATE)
    }

    private fun unbindMcu() {
        if (!mcuBound) return
        try {
            context.applicationContext.unbindService(mcuConnection)
        } catch (e: IllegalArgumentException) {
            // Not registered: nothing to release.
        }
        mcuBound = false
        mcu = null
    }

    /**
     * Settings.System first (no permission), the MCU AIDL second. Both call the vendor's own key /
     * method, so nothing is invented: when neither answers the pane prints an em dash. The settings
     * read is polled because the MCU mirrors it lazily; the AIDL call is polled only when bound.
     */
    private fun readBattery() {
        val fromSettings = context.readBatteryPercent()
        val fromMcu = try {
            mcu?.getBattery()?.takeIf { it in 0..100 }
        } catch (e: SecurityException) {
            null // A normal app does not hold uid system; the vendor service refuses it.
        } catch (e: RemoteException) {
            null // The MCU service died between the bind and this call.
        }
        _battery.value = fromSettings ?: fromMcu
        handler.removeCallbacks(batteryPoll)
        handler.postDelayed(batteryPoll, BATTERY_POLL_MS)
    }
}

/** Only the values the car pane prints; the vendor sends every field on each callback. */
private fun AIR.climate() = ClimateState(
    acOn = powerFlag != 0,
    leftTemp = tempText(leftTempNum, leftTempValue),
    rightTemp = tempText(rightTempNum, rightTempValue),
    fanLevel = windLevel,
)

private fun tempText(num: String?, value: Float): String? =
    num?.trim()?.takeIf { it.isNotEmpty() } ?: value.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f", it) }

/** The speed tile is useless without fine location; the value stays a dash until it is granted. */
internal fun Context.hasFineLocation(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/**
 * Battery percent from the vendor's own settings mirror. Reading Settings.System needs no
 * permission and throws SecurityException on a locked key, so both cases fall back to null.
 */
internal fun Context.readBatteryPercent(): Int? = try {
    Settings.System.getInt(contentResolver, BATTERY_KEY, -1).takeIf { it in 0..100 }
} catch (e: SecurityException) {
    null
}

/**
 * The stock card's own conversion, BaseCarStatusCard.setSpeed: m/s to km/h truncated to int, then
 * mph when `preferred_speed_unit` is not 0, then the `speed_correction_value` percentage.
 */
internal fun Context.speedFrom(metersPerSecond: Float): Int {
    var speed = (metersPerSecond * 3.6f).toInt()
    if (Settings.System.getInt(contentResolver, SPEED_UNIT, 0) != 0) {
        speed = (speed * 0.6213711f).toInt()
    }
    val correction = Settings.System.getInt(contentResolver, SPEED_CORRECTION, 0)
    return if (correction == 0) speed else (speed * (1f + correction / 100f)).toInt()
}

/** GPS at 1 Hz with the stock card's 0.1 m minimum distance. Caller already holds fine location. */
internal fun Context.gpsSpeed(): Flow<Int> = callbackFlow {
    val manager = getSystemService(LocationManager::class.java)
    if (manager == null) {
        close()
        return@callbackFlow
    }
    val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            trySend(speedFrom(location.speed))
        }
    }
    try {
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0.1f, listener, Looper.getMainLooper())
    } catch (e: SecurityException) {
        close()
        return@callbackFlow
    }
    awaitClose { manager.removeUpdates(listener) }
}
