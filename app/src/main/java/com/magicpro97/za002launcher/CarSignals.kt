package com.magicpro97.za002launcher

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.provider.Settings
import android.util.Log
import android.carsource.IMcuManager
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import com.hcn.autocan.aidl.IAirCallBack
import com.hcn.autocan.aidl.IAirCtrlServices
import com.hcn.autocan.hiworld.gm.air.AIR
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/** What the car pane prints for climate; null means no verified reading, so the pane shows a dash. */
@Immutable
internal data class ClimateState(
    val acOn: Boolean? = null,
    val leftTemp: String? = null,
    val rightTemp: String? = null,
    val fanLevel: Int? = null,
    val airFlow: Int? = null,
)

/**
 * One frame as one string, so the cached frame is a single pref and the round trip is testable off
 * device. `?` is "no verified reading" - the same dash the pane prints.
 */
internal fun encodeClimate(s: ClimateState): String =
    listOf(s.acOn?.toString(), s.leftTemp, s.rightTemp, s.fanLevel?.toString(), s.airFlow?.toString())
        .joinToString("|") { it ?: "?" }

/** A cached frame, or an empty one when nothing was ever pushed or the string is not five fields. */
internal fun decodeClimate(v: String?): ClimateState {
    val f = v?.split("|") ?: return ClimateState()
    if (f.size != 5) return ClimateState()
    fun int(i: Int) = f[i].takeIf { it != "?" }?.toIntOrNull()
    fun str(i: Int) = f[i].takeIf { it != "?" }
    return ClimateState(f[0].toBooleanStrictOrNull(), str(1), str(2), int(3), int(4))
}

/** Where the last pushed frame lives; pushes are change-driven, so it stays true until the next one. */
private const val LAST_PREFS = "car_climate_last"
private const val LAST_KEY = "frame"

internal const val CAR_LOG = "Za002Car"

/** AutoCan's package and the one service that answers both bind actions; the probe binds too. */
internal const val AUTOCAN_PACKAGE = "com.hcn.autocan"
internal const val AUTOCAN_SERVICE = "com.hcn.autocan.service.CanService"
/** The AIDL descriptor of the vendor MCU battery binder (`android.carsource.IMcuManager`). */
internal const val MCU_IFACE = "android.carsource.IMcuManager"
private const val AUTOCAN_ACTION = "com.hcn.autocan.CanService"
private const val RETRY_MIN_MS = 1_000L
private const val RETRY_MAX_MS = 30_000L
private const val SPEED_CORRECTION = "speed_correction_value"
private const val SPEED_UNIT = "preferred_speed_unit"
private const val MCU_ACTION = "android.carsource.IMcuManager"
private const val BATTERY_KEY = "car_battery_volume"
internal const val CAN_SPEED_KEY = "car_speed_value"
private const val GEAR_KEY = "key_can_gear"
private const val POLL_MS = 1_000L

/**
 * Opens the vendor's car screen. On this build `XZM_VF3_Decoder` pushes an AIR frame to a bound
 * caller only while `CanApp.air_show` is true; that flag is false at static init and is written only
 * by `CanActivity.onResume`/`onPause`, so opening this screen once is the only way the launcher gets
 * real L/R temperatures, AC, fan and wind path. It sends no control: the screen is the vendor's own.
 */
internal fun openVendorCanScreen(context: Context): String {
    // Its launcher activity *is* CanActivity (the manifest gives it MAIN/LAUNCHER), so ask for it by
    // package instead of hard-coding a class name the vendor may move.
    val intent = context.packageManager.getLaunchIntentForPackage(AUTOCAN_PACKAGE)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ?: return "no CanActivity on this build"
    return try {
        context.startActivity(intent)
        "start CanActivity ok"
    } catch (e: Throwable) {
        "start CanActivity ${e.javaClass.simpleName}: ${e.message}"
    }
}

/**
 * Read-only vehicle signals: climate over AutoCan's exported AIDL service, the values AutoCan
 * mirrors into Settings.System (speed, gear, battery), and GPS as the speed fallback.
 *
 * Listens only. Nothing here writes to the car - airCtrl is never sent - the service is bound when
 * the home starts and released on destroy. A build without AutoCan (the emulator) resolves no
 * service: the pane keeps its dashes and the reason goes to logcat under [CAR_LOG].
 *
 * ponytail: gear, doors, trunk, outdoor temperature and every light but the headlight have no
 * broadcast, provider or AIDL on this unit - they live only inside AutoCan's own CAN decoder - so
 * they are not modelled here.
 */
internal class CarSignals(
    private val context: Context,
    /** Same file probe as [CarProbe]: a bind that never delivers must be visible off-device. */
    private val probe: (String) -> Unit = {},
) {

    private val _climate = MutableStateFlow(
        decodeClimate(context.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).getString(LAST_KEY, null)),
    )
    val climate: StateFlow<ClimateState> = _climate.asStateFlow()

    /** Battery percent from a real source, or null when neither one answers (the pane shows a dash). */
    private val _battery = MutableStateFlow<Int?>(null)
    val battery: StateFlow<Int?> = _battery.asStateFlow()

    /** Speed AutoCan mirrors from the CAN bus, null when the key is absent (the pane falls back to GPS). */
    private val _canSpeed = MutableStateFlow<Int?>(null)
    val canSpeed: StateFlow<Int?> = _canSpeed.asStateFlow()

    /** Gear as the vendor's own Util.setGear prints it, null for its "invaluable" (-1). */
    private val _gear = MutableStateFlow<String?>(null)
    val gear: StateFlow<String?> = _gear.asStateFlow()

    private val appContext: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var bound = false
    private var retryMs = RETRY_MIN_MS
    private var service: IAirCtrlServices? = null
    @Volatile private var lastLogged: ClimateState? = null
    @Volatile private var airReported = false
    @Volatile private var active = false

    /** Which source last set each climate field, so a poll never overwrites a fresher push. */
    private val fieldRank = java.util.concurrent.ConcurrentHashMap<CanField, Int>()

    // The vendor MCU battery service. Bound best-effort; a normal app's call fails (uid system is
    // required), and the emulator has no such service, so both paths fall back to the settings key.
    private var mcuBound = false
    private var mcu: IMcuManager? = null
    private var mcuLayerLogged = false

    private val poll = Runnable { readMirrors() }

    private val callback = object : IAirCallBack.Stub() {
        override fun CallBackEvent(air: AIR?) {
            if (air == null) return
            val next = air.climate()
            // One line per real change: logcat on the unit is where climate can actually be checked.
            if (next != lastLogged) Log.i(CAR_LOG, "air $next")
            if (!airReported) {
                airReported = true
                probe(
                    "air first callback ac=${next.acOn} left=${next.leftTemp} right=${next.rightTemp} " +
                        "fan=${next.fanLevel} flow=${next.airFlow}",
                )
            }
            lastLogged = next
            CanField.entries.forEach { fieldRank[it] = RANK_PUSH }
            _climate.value = next
            appContext.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).edit()
                .putString(LAST_KEY, encodeClimate(next)).apply()
        }
    }

    /** Unbind first: a dead AutoCan keeps the old ServiceConnection, so a plain bind is a no-op. */
    private val retry = Runnable { unbind(); bind() }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            try {
                val b = binder
                if (b == null || !binderMatches(b, AIR_IFACE, { probe(it) })) {
                    retryLater()
                    return
                }
                val remote = IAirCtrlServices.Stub.asInterface(b)
                if (remote == null) {
                    Log.w(CAR_LOG, "AutoCan bound but returned no IAirCtrlServices binder")
                    probe("air bound but no IAirCtrlServices binder")
                    retryLater()
                    return
                }
                binderCall("registerCallBack", { probe(it) }) {
                    remote.registerCallBack(callback)
                    service = remote
                    retryMs = RETRY_MIN_MS
                    Log.i(CAR_LOG, "AutoCan bound, air callback registered")
                    probe("air bound, callback registered")
                }
                if (service == null) {
                    retryLater()
                    return
                }
                // The unit's own AIDL is read here, not this file's copy: a getter this app never
                // declared is still called once and logged. Blocking binder calls, so off the main thread.
                Thread({ inspectBinder(context, b, AIR_IFACE, remote, probe) { k, v -> absorbCan(k, v, RANK_POLL) } }, "air-inspect").start()
            } catch (e: Exception) {
                probe(binderCallLine("air onServiceConnected", e))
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
            try {
                val b = binder
                if (b == null || !binderMatches(b, MCU_IFACE, { probe(it) })) return
                mcu = IMcuManager.Stub.asInterface(b)
                readMirrors()
            } catch (e: Exception) {
                probe(binderCallLine("mcu onServiceConnected", e))
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            mcu = null
        }
    }
    /**
     * The vendor's climate broadcast, the one channel that needs no binder and no signature. AutoCan
     * only sends it under `Util.isPort()` (`Util.java:301,393`), so this landscape build never sees
     * one - a unit whose car model is wired portrait does, and then this reads climate without AIDL.
     */
    private val airBroadcast = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val fields = airBroadcastFields(intent)
            if (fields.isEmpty()) return
            probe("air broadcast ${fields.entries.joinToString(" ") { "${it.key}=${it.value}" }}")
            for ((name, value) in fields) absorbCan(name, value, RANK_PUSH)
        }
    }
    private var airBroadcastOn = false

    private val startTask = Runnable {
        if (!active) return@Runnable
        bind()
        bindMcu()
        readMirrors()
        if (!airBroadcastOn) {
            airBroadcastOn = runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    airBroadcast,
                    IntentFilter("ACTION_AIR_INFO"),
                    ContextCompat.RECEIVER_EXPORTED,
                )
                true
            }.getOrElse {
                probe(binderCallLine("air broadcast register", it))
                false
            }
        }
    }

    fun start() {
        active = true
        handler.removeCallbacks(startTask)
        handler.post(startTask)
    }

    fun stop() {
        active = false
        handler.removeCallbacks(startTask)
        handler.removeCallbacks(retry)
        handler.removeCallbacks(poll)
        unbind()
        unbindMcu()
        if (airBroadcastOn) {
            try { appContext.unregisterReceiver(airBroadcast) } catch (_: Throwable) {}
            airBroadcastOn = false
        }
        fieldRank.clear()
        mcuLayerLogged = false
        _climate.value = ClimateState()
        _battery.value = null
        _canSpeed.value = null
        _gear.value = null
    }

    /**
     * One value the probe read off the vendor AIDL or a pushed key: a name that matches a climate
     * key updates the pane unless a higher-ranked source set that field last ([RANK_PUSH] beats
     * [RANK_POLL]). A name that is not a climate key, or a value that cannot be read, changes
     * nothing. Called from the probe thread, so the state flow is updated atomically.
     */
    fun absorbCan(name: String, value: String, rank: Int) {
        val field = canField(name) ?: return
        var updated = false
        _climate.update { state ->
            val current = fieldRank[field]
            if (current != null && current < rank) return@update state
            val next = applyCanField(state, field, value)
            if (next != state) {
                fieldRank[field] = rank
                updated = true
            }
            next
        }
        if (updated) {
            appContext.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).edit()
                .putString(LAST_KEY, encodeClimate(_climate.value)).apply()
        }
    }

    private fun bind() {
        if (bound) return
        // Explicit component, and the action kept: CanService.onBind reads getAction() to decide
        // which binder it hands back (DATA_CTRL_SERVICE, or IAirCtrlServices for anything else).
        val intent = Intent(AUTOCAN_ACTION).setComponent(ComponentName(AUTOCAN_PACKAGE, AUTOCAN_SERVICE))
        if (context.packageManager.resolveService(intent, 0) == null) {
            Log.i(CAR_LOG, "no AutoCan CanService on this build")
            probe("air no CanService on this build")
            return
        }
        bound = try {
            probe(procGroupsLine("$AUTOCAN_PACKAGE/$AUTOCAN_SERVICE air"))
            context.applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(CAR_LOG, "bindService refused", e)
            probe("air bind refused ${e.javaClass.name}: ${e.message}")
            false
        }
        if (!bound) retryLater()
    }

    private fun unbind() {
        if (!bound) return
        binderCall("unRegisterCallBack", { probe(it) }) { service?.unRegisterCallBack(callback) }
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
        val query = Intent(MCU_ACTION)
        val resolved = appContext.packageManager.resolveService(query, 0)?.serviceInfo
        if (resolved == null) {
            probe(canLayerLine("mcu", "empty"))
            return
        }
        val explicit = Intent(MCU_ACTION).setComponent(ComponentName(resolved.packageName, resolved.name))
        probe(procGroupsLine("$MCU_ACTION mcu"))
        mcuBound = try {
            appContext.bindService(explicit, mcuConnection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            probe(binderCallLine("mcu bindService", e))
            false
        }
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
     * Settings.System is where AutoCan puts speed, gear and battery (`Settings$System.putInt` in its
     * CanService and decoders), so a plain read needs no permission and no AIDL. Polled because the
     * mirror has no change notification. Battery's second source is the vendor MCU AIDL; a refused
     * call (a normal app does not hold uid system) is skipped and the settings value stands.
     */
    private fun readMirrors() {
        _canSpeed.value = context.readSettingsInt(CAN_SPEED_KEY)?.takeIf { it >= 0 }
        _gear.value = context.readSettingsInt(GEAR_KEY)?.let { gearText(it) }
        val fromSettings = context.readBatteryPercent()
        val fromMcu = try {
            mcu?.getBattery()?.takeIf { it in 0..100 }
        } catch (e: SecurityException) {
            mcuLayer("err")
            null // A normal app does not hold uid system; the vendor service refuses it.
        } catch (e: RemoteException) {
            null // The MCU service died between the bind and the call.
        } catch (e: IllegalArgumentException) {
            null // The binder answered as another interface: the guard skipped it, this is the last one.
        }
        if (fromMcu != null) mcuLayer("ok")
        _battery.value = fromSettings ?: fromMcu
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, POLL_MS)
    }

    /** The MCU layer's verdict, logged once: the read runs every second and must not repeat it. */
    private fun mcuLayer(result: String) {
        if (mcuLayerLogged) return
        mcuLayerLogged = true
        probe(canLayerLine("mcu", result))
    }
}

/**
 * AutoCan's gear code as the vendor's own `Util.setGear` prints it: -1 is its "invaluable" (no
 * reading), 0 N, 100 D, 101 P, 102 R, 103 S, 104 L, and 1..10 the manual gear number itself.
 */
internal fun gearText(raw: Int): String? = when (raw) {
    -1 -> null
    0 -> "N"
    100 -> "D"
    101 -> "P"
    102 -> "R"
    103 -> "S"
    104 -> "L"
    else -> raw.toString()
}

/** Only the values the car pane prints; the vendor sends every field on each callback. */
private fun AIR.climate() = ClimateState(
    acOn = powerFlag != 0,
    leftTemp = tempText(leftTempNum, leftTempValue),
    rightTemp = tempText(rightTempNum, rightTempValue),
    fanLevel = windLevel,
    airFlow = windMode,
)

private fun tempText(num: String?, value: Float): String? =
    num?.trim()?.takeIf { it.isNotEmpty() } ?: value.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f", it) }

/** The speed tile is useless without fine location; the value stays a dash until it is granted. */
internal fun Context.hasFineLocation(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/** The weather card works with a coarse fix; asked for when the home starts. */
internal fun Context.hasCoarseLocation(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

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

/**
 * The stock card's own conversion, BaseCarStatusCard.setSpeed: m/s to km/h truncated to int, then
 * mph when `preferred_speed_unit` is not 0, then the `speed_correction_value` percentage.
 */
internal fun Context.speedFrom(metersPerSecond: Float): Int {
    var speed = (metersPerSecond * 3.6f).toInt()
    if ((readSettingsInt(SPEED_UNIT) ?: 0) != 0) {
        speed = (speed * 0.6213711f).toInt()
    }
    val correction = readSettingsInt(SPEED_CORRECTION) ?: 0
    val adjusted = if (correction == 0) speed else (speed * (1f + correction / 100f)).toInt()
    return adjusted.coerceAtLeast(0)
}

/** GPS at 1 Hz with the stock card's 0.1 m minimum distance. Caller already holds fine location. */
internal fun Context.gpsSpeed(): Flow<Int> = callbackFlow {
    val manager = getSystemService(LocationManager::class.java)
    if (manager == null) {
        close()
        return@callbackFlow
    }
    // LocationListenerCompat implements API-29 abstract callbacks (onStatusChanged/ProviderEnabled/Disabled).
    val listener = LocationListenerCompat { location ->
        trySend(speedFrom(location.speed))
    }
    try {
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0.1f, listener, Looper.getMainLooper())
    } catch (e: SecurityException) {
        close()
        return@callbackFlow
    } catch (e: IllegalArgumentException) {
        close()
        return@callbackFlow
    }
    awaitClose { manager.removeUpdates(listener) }
}
