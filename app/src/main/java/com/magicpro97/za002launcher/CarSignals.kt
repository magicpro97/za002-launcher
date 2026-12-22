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
import android.os.HandlerThread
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
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.drivingState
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
data class ClimateState(
    val acOn: Boolean? = null,
    val leftTemp: String? = null,
    val rightTemp: String? = null,
    val fanLevel: Int? = null,
    val airFlow: Int? = null,
) {
    fun isEmpty(): Boolean =
        acOn == null && leftTemp == null && rightTemp == null && fanLevel == null && airFlow == null

    fun mergeWith(incoming: ClimateState): ClimateState = ClimateState(
        acOn = incoming.acOn ?: acOn,
        leftTemp = incoming.leftTemp ?: leftTemp,
        rightTemp = incoming.rightTemp ?: rightTemp,
        fanLevel = incoming.fanLevel ?: fanLevel,
        airFlow = incoming.airFlow ?: airFlow,
    )
}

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
internal const val CAN_SPEED_SHOW_KEY = "car_speed_show"
internal const val GEAR_KEY = "key_can_gear"
internal const val ACTION_MCU_REVSTATUS = "android.mcu.device.action.REVSTATUS"
private const val ACTION_MCU_PARKING = "android.mcu.device.action.PARKING"
private const val ACTION_START_AIR = "StartAirCondition"
private const val POLL_MS = 1_000L

/**
 * Pure gate for `Settings.System["car_speed_value"]`: on ZA002 + VF3, `AutoCan` seeds
 * `car_speed_value=0` with `car_speed_show=0` and never updates it, which used to lock the
 * speedometer to 0 and prevent GPS fallback from ever running. Treat a static `0` with
 * `speedShow == 0` as absent (`null`), while any positive CAN speed always wins.
 */
internal fun resolveCanSpeed(rawSpeed: Int?, speedShow: Int?): Int? {
    if (rawSpeed == null || rawSpeed < 0) return null
    if (rawSpeed == 0 && speedShow == 0) return null
    return rawSpeed
}

/**
 * Opens the vendor's car screen (and triggers stock HLauncher's `StartAirCondition` broadcast).
 */
internal fun openVendorCanScreen(context: Context): String {
    try { context.sendBroadcast(Intent(ACTION_START_AIR)) } catch (_: Throwable) {}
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
class CarSignals internal constructor(
    context: Context,
    private val a11y: CanAccessibilityBridge,
    private val liveCanBus: LiveCanBus,
    /** Same file probe as [CarProbe]: a bind that never delivers must be visible off-device. */
    private val probe: (String) -> Unit = {},
) {

    private val _climate = MutableStateFlow(ClimateState())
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

    /** Parking brake telltale from MCU broadcast (`android.mcu.device.action.PARKING`). */
    private val _parking = MutableStateFlow<Boolean?>(null)
    val parking: StateFlow<Boolean?> = _parking.asStateFlow()

    private val appContext: Context = context.applicationContext
    private val usbCan = Vf3UsbCan(appContext, liveCanBus, probe)

    /** Live VF3 CAN frame from the ZA002 internal USB-Serial adapter (19200 8N1), null if absent. */
    val usbFrame: StateFlow<Vf3CanFrame?> = usbCan.frame

    /** Live diagnostic status of the VF3 USB-Serial CAN connection. */
    val usbStatus: StateFlow<UsbCanStatus> = usbCan.status

    /** Wakes the USB-CAN reader and optionally re-prompts for USB host permission. */
    fun reconnectUsbCan(forcePermissionPrompt: Boolean = false) {
        usbCan.requestReconnect(forcePermissionPrompt)
    }
    private val workerThread = HandlerThread("car-signals").apply { start() }
    private val handler = Handler(workerThread.looper)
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
            // CansetActivity.clearStatus() sends a blank `new AIR()` with every field zero/null.
            // Ignore empty reset frames so a cached or live climate state is not wiped.
            val blankReset = air.powerFlag == 0 && air.acFlag == 0 && air.windLevel == 0 &&
                air.windMode == 0 && air.leftTempNum.isNullOrBlank() && air.rightTempNum.isNullOrBlank() &&
                air.leftTempValue == 0f && air.rightTempValue == 0f
            if (blankReset && !_climate.value.isEmpty()) {
                probe("air blank reset frame ignored")
                return
            }
            val next = air.climate()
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
                Thread(
                    {
                        if (!active) return@Thread
                        inspectBinder(appContext, b, AIR_IFACE, remote, probe) { k, v -> absorbCan(k, v, RANK_POLL) }
                    },
                    "air-inspect",
                ).start()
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
            when (intent?.action) {
                "ACTION_AIR_INFO" -> {
                    val fields = airBroadcastFields(intent)
                    if (fields.isEmpty()) return
                    probe("air broadcast ${fields.entries.joinToString(" ") { "${it.key}=${it.value}" }}")
                    for ((name, value) in fields) absorbCan(name, value, RANK_PUSH)
                }

                ACTION_MCU_PARKING -> {
                    val park = intent.readMcuFlag()
                    if (park != null) {
                        _parking.value = park
                        probe("mcu parking=$park")
                    }
                }
            }
        }
    }
    private var airBroadcastOn = false

    private val startTask = Runnable {
        if (!active) return@Runnable
        if (_climate.value.isEmpty()) {
            val cached = decodeClimate(
                appContext.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).getString(LAST_KEY, null),
            )
            if (!cached.isEmpty()) _climate.value = cached
        }
        bind()
        bindMcu()
        readMirrors()
        if (!airBroadcastOn) {
            airBroadcastOn = runCatching {
                val filter = IntentFilter().apply {
                    addAction("ACTION_AIR_INFO")
                    addAction(ACTION_MCU_PARKING)
                }
                ContextCompat.registerReceiver(
                    appContext,
                    airBroadcast,
                    filter,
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
        usbCan.start()
        handler.removeCallbacks(startTask)
        handler.post(startTask)
    }

    fun stop() {
        active = false
        usbCan.stop()
        handler.removeCallbacks(startTask)
        handler.removeCallbacks(retry)
        handler.removeCallbacks(poll)
        handler.post {
            unbind()
            unbindMcu()
            if (airBroadcastOn) {
                try { appContext.unregisterReceiver(airBroadcast) } catch (_: Throwable) {}
                airBroadcastOn = false
            }
            workerThread.quitSafely()
        }
        fieldRank.clear()
        mcuLayerLogged = false
        liveCanBus.speedKmh = null
        liveCanBus.gear = null
        liveCanBus.leftSignal = false
        liveCanBus.rightSignal = false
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
    internal fun drivingState(now: Long): DrivingState =
        liveCanBus.driving.value.drivingState(now, liveCanBus.reversing, _canSpeed.value)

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
        if (appContext.packageManager.resolveService(intent, 0) == null) {
            Log.i(CAR_LOG, "no AutoCan CanService on this build")
            probe("air no CanService on this build")
            return
        }
        bound = try {
            probe(procGroupsLine("$AUTOCAN_PACKAGE/$AUTOCAN_SERVICE air"))
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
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
            appContext.unbindService(connection)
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

    /**
     * Best-effort bind to a manifest-declared MCU battery service.
     *
     * Do NOT bind `ServiceManager.getService("mcu_service")` here: on ZA002 (`ivicar.apk`),
     * `android.carsource.IMcuManager` transaction 1 is `setcallback(IMcuListener, int)` (calling our
     * 1-method stub throws remote `NullPointerException` on the main thread), and transaction 8
     * `getBattery()` returns 12V accessory voltage (`12.0f` V), not EV battery percent.
     */
    private fun bindMcu() {
        if (mcu != null || mcuBound) return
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
            appContext.unbindService(mcuConnection)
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
        // Keep the reverse fallback fresh even while USB supplies the other telemetry.
        val sysGear = appContext.readSettingsInt(GEAR_KEY)?.let(::gearText)
        liveCanBus.setMirroredGear(sysGear)
        _gear.value = sysGear
        // When USB-CAN is delivering live VF3 frames, skip redundant 1 Hz Settings/MCU Binder polling
        // and recheck every 2 s so Settings.System fallback resumes promptly if USB detaches or stales.
        if (usbFrame.value != null) {
            handler.removeCallbacks(poll)
            handler.postDelayed(poll, 2_000L)
            return
        }
        val rawSpeed = appContext.readSettingsInt(CAN_SPEED_KEY)
        val speedShow = appContext.readSettingsInt(CAN_SPEED_SHOW_KEY)
        _canSpeed.value = resolveCanSpeed(rawSpeed, speedShow)

        val fromSettings = appContext.readBatteryPercent()
        val fromMcu = try {
            mcu?.getBattery()?.takeIf { it in 0..100 }
        } catch (e: SecurityException) {
            mcuLayer("err")
            null // A normal app does not hold uid system; the vendor service refuses it.
        } catch (e: RemoteException) {
            null // The MCU service died between the bind and the call.
        } catch (e: Throwable) {
            // Binder can propagate remote NPE / BadParcelableException / IllegalStateException on
            // transaction mismatch; never let a vendor binder crash the launcher main thread.
            probe(binderCallLine("mcu getBattery", e))
            mcuLayer("err")
            mcu = null
            null
        }
        if (fromMcu != null) mcuLayer("ok")
        val fromA11yBat = a11y.battery.value
        _battery.value = fromSettings ?: fromMcu ?: fromA11yBat
        // Absorb any climate reading published by CanAccessibilityService on VF3 builds.
        a11y.climate.value?.let { scraped ->
            val merged = _climate.value.mergeWith(scraped)
            if (merged != _climate.value) {
                _climate.value = merged
                appContext.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).edit()
                    .putString(LAST_KEY, encodeClimate(merged)).apply()
            }
        }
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

/** Extract boolean state from an HCN MCU broadcast intent (may carry boolean or int 0/1 extra). */
private fun Intent.readMcuFlag(): Boolean? {
    val e = extras ?: return null
    for (key in e.keySet()) {
        @Suppress("DEPRECATION")
        when (val v = e.get(key)) {
            is Boolean -> return v
            is Int -> return v != 0
            is String -> when (v.trim().lowercase()) {
                "1", "true", "on" -> return true
                "0", "false", "off" -> return false
            }
        }
    }
    return null
}

/** Only the values the car pane prints; the vendor sends every field on each callback. */
private fun AIR.climate() = ClimateState(
    acOn = acFlag != 0 || powerFlag != 0,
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
    val appCtx = applicationContext
    val manager = appCtx.getSystemService(LocationManager::class.java)
    if (manager == null) {
        close()
        return@callbackFlow
    }
    // Cache unit & correction settings once per stream instead of 2 Settings.System IPC reads/sec.
    val useMph = (appCtx.readSettingsInt(SPEED_UNIT) ?: 0) != 0
    val correction = appCtx.readSettingsInt(SPEED_CORRECTION) ?: 0
    // LocationListenerCompat implements API-29 abstract callbacks (onStatusChanged/ProviderEnabled/Disabled).
    val listener = LocationListenerCompat { location ->
        var speed = (location.speed * 3.6f).toInt()
        if (useMph) speed = (speed * 0.6213711f).toInt()
        val adjusted = if (correction == 0) speed else (speed * (1f + correction / 100f)).toInt()
        trySend(adjusted.coerceAtLeast(0))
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
