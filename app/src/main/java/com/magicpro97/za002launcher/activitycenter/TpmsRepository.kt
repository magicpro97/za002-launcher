package com.magicpro97.za002launcher.activitycenter

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.LiveCanBus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

internal const val TPMS_DISCOVERY_SCAN_SECONDS = 20
internal const val TPMS_DUTY_SCAN_MS = 10_000L
internal const val TPMS_DUTY_SLEEP_MS = 50_000L
internal const val TPMS_PARK_PAUSE_MS = 120_000L
private const val TPMS_PARK_CHECK_INTERVAL_MS = 5_000L
private const val TPMS_CACHE_PERSIST_DEBOUNCE_MS = 1_500L

enum class TpmsAvailability {
    READY,
    NO_PERMISSION,
    BLUETOOTH_OFF,
    UNSUPPORTED,
}

@Immutable
data class WheelReading(
    val position: WheelPosition,
    val sensorId: String? = null,
    val protocol: String? = null,
    val pressureBar: Float? = null,
    val temperatureC: Int? = null,
    val batteryVolts: Float? = null,
    val batteryPercent: Int? = null,
    val status: TpmsSensorStatus = TpmsSensorStatus.UNKNOWN,
    val updatedAtMs: Long = 0L,
) {
    val hasReading: Boolean get() = pressureBar != null

    val isAlert: Boolean
        get() {
            if (status.isAlert) return true
            val bar = pressureBar
            if (bar != null && (bar < TPMS_LOW_PRESSURE_BAR || bar > TPMS_HIGH_PRESSURE_BAR)) return true
            val temp = temperatureC
            if (temp != null && temp >= TPMS_HIGH_TEMP_C) return true
            val battV = batteryVolts
            if (battV != null && battV in 0.5f..TPMS_LOW_BATTERY_V) return true
            val battPct = batteryPercent
            if (battPct != null && battPct <= TPMS_LOW_BATTERY_PCT) return true
            return false
        }

    val alertReasonVi: String?
        get() = when {
            status == TpmsSensorStatus.LEAK -> "Xì hơi!"
            status == TpmsSensorStatus.TEMP_ERROR -> "Quá nhiệt!"
            status == TpmsSensorStatus.BATTERY_ERROR -> "Pin yếu"
            pressureBar != null && pressureBar < TPMS_LOW_PRESSURE_BAR -> "Áp suất thấp"
            pressureBar != null && pressureBar > TPMS_HIGH_PRESSURE_BAR -> "Áp suất cao"
            temperatureC != null && temperatureC >= TPMS_HIGH_TEMP_C -> "Lốp nóng"
            batteryVolts != null && batteryVolts in 0.5f..TPMS_LOW_BATTERY_V -> "Pin yếu"
            batteryPercent != null && batteryPercent <= TPMS_LOW_BATTERY_PCT -> "Pin yếu"
            else -> null
        }
}

@Immutable
data class DiscoveredTpmsSensor(
    val sensorId: String,
    val macAddress: String,
    val protocol: String,
    val pressureBar: Float,
    val temperatureC: Int,
    val batteryVolts: Float? = null,
    val batteryPercent: Int? = null,
    val rssi: Int,
    val seenAtMs: Long,
)

@Immutable
data class TpmsUiState(
    val unit: TpmsPressureUnit = TpmsPressureUnit.BAR,
    val availability: TpmsAvailability = TpmsAvailability.READY,
    val monitoringEnabled: Boolean = false,
    val monitoringPausedReason: String? = null,
    val scanning: Boolean = false,
    val scanRemainingSec: Int = 0,
    val wheels: Map<WheelPosition, WheelReading> = defaultWheelMap(),
    val discovered: List<DiscoveredTpmsSensor> = emptyList(),
) {
    val boundCount: Int get() = wheels.values.count { !it.sensorId.isNullOrBlank() }
    val hasAnyReading: Boolean get() = wheels.values.any { it.hasReading }
}

internal fun defaultWheelMap(): Map<WheelPosition, WheelReading> =
    WheelPosition.entries.associateWith { WheelReading(position = it) }

/**
 * Pure low-power duty-cycle eligibility policy:
 * - Zero idle draw unless user enabled monitoring AND at least 1 wheel ID is bound.
 * - Pauses automatically on screen off OR when gear stays `"P"` continuously > 2 minutes.
 * - Resumes immediately when screen turns on and gear leaves `"P"`.
 */
internal class TpmsDutyCyclePolicy(
    private val parkPauseMs: Long = TPMS_PARK_PAUSE_MS,
) {
    private var parkedSinceMs: Long? = null

    @Synchronized
    fun evaluate(
        monitoringEnabled: Boolean,
        boundCount: Int,
        screenOff: Boolean,
        gear: String?,
        nowMs: Long,
    ): TpmsDutyDecision {
        if (!monitoringEnabled || boundCount <= 0) {
            parkedSinceMs = null
            return TpmsDutyDecision(shouldScan = false, pauseReason = null)
        }
        if (screenOff) {
            return TpmsDutyDecision(shouldScan = false, pauseReason = "Tạm dừng (màn hình tắt)")
        }
        if (gear == "P") {
            val started = parkedSinceMs ?: nowMs.also { parkedSinceMs = it }
            if (nowMs - started >= parkPauseMs) {
                return TpmsDutyDecision(shouldScan = false, pauseReason = "Tạm dừng (đỗ xe > 2 phút)")
            }
        } else {
            parkedSinceMs = null
        }
        return TpmsDutyDecision(shouldScan = true, pauseReason = null)
    }
}

internal data class TpmsDutyDecision(
    val shouldScan: Boolean,
    val pauseReason: String?,
)

/** Pure wheel binding / swap / packet-routing state logic for unit testing without Android BLE. */
internal class TpmsStateStore {
    private val wheels = LinkedHashMap<WheelPosition, WheelReading>().apply {
        WheelPosition.entries.forEach { put(it, WheelReading(position = it)) }
    }
    private val discovered = LinkedHashMap<String, DiscoveredTpmsSensor>()
    private var unit: TpmsPressureUnit = TpmsPressureUnit.BAR
    private var monitoringEnabled: Boolean = false

    @Synchronized
    fun unit(): TpmsPressureUnit = unit

    @Synchronized
    fun setUnit(newUnit: TpmsPressureUnit) {
        unit = newUnit
    }

    @Synchronized
    fun isMonitoringEnabled(): Boolean = monitoringEnabled

    @Synchronized
    fun setMonitoringEnabled(enabled: Boolean) {
        monitoringEnabled = enabled
    }

    @Synchronized
    fun boundCount(): Int = wheels.values.count { !it.sensorId.isNullOrBlank() }

    @Synchronized
    fun wheelMap(): Map<WheelPosition, WheelReading> = wheels.toMap()

    @Synchronized
    fun discoveredList(): List<DiscoveredTpmsSensor> =
        discovered.values.sortedByDescending { it.seenAtMs }

    @Synchronized
    fun seedFromPersisted(
        savedUnit: TpmsPressureUnit,
        savedMonitoring: Boolean,
        bindings: Map<WheelPosition, String?>,
        cachedReadings: Map<WheelPosition, WheelReading>,
    ) {
        unit = savedUnit
        monitoringEnabled = savedMonitoring
        WheelPosition.entries.forEach { pos ->
            val id = bindings[pos]?.trim()?.uppercase()?.takeIf { it.isValidTpmsSensorId() }
            val cached = cachedReadings[pos]
            wheels[pos] = if (cached != null && (id == null || cached.sensorId == id)) {
                cached.copy(position = pos, sensorId = id ?: cached.sensorId)
            } else {
                WheelReading(position = pos, sensorId = id)
            }
        }
    }

    @Synchronized
    fun bindSensor(position: WheelPosition, rawId: String): Boolean {
        val cleanId = rawId.trim().uppercase()
        if (!cleanId.isValidTpmsSensorId()) return false
        WheelPosition.entries.forEach { other ->
            if (other != position && wheels[other]?.sensorId == cleanId) {
                wheels[other] = WheelReading(position = other)
            }
        }
        val known = discovered[cleanId]
        wheels[position] = if (known != null) {
            WheelReading(
                position = position,
                sensorId = cleanId,
                protocol = known.protocol,
                pressureBar = known.pressureBar,
                temperatureC = known.temperatureC,
                batteryVolts = known.batteryVolts,
                batteryPercent = known.batteryPercent,
                status = TpmsSensorStatus.NORMAL,
                updatedAtMs = known.seenAtMs,
            )
        } else {
            val prev = wheels[position]
            if (prev?.sensorId == cleanId) prev else WheelReading(position = position, sensorId = cleanId)
        }
        return true
    }

    @Synchronized
    fun unbindWheel(position: WheelPosition) {
        wheels[position] = WheelReading(position = position)
    }

    @Synchronized
    fun swapWheels(a: WheelPosition, b: WheelPosition) {
        if (a == b) return
        val first = wheels[a] ?: WheelReading(position = a)
        val second = wheels[b] ?: WheelReading(position = b)
        wheels[a] = second.copy(position = a)
        wheels[b] = first.copy(position = b)
    }

    /** Routes a decoded BLE packet into discovered sensors and any matching bound wheel. */
    @Synchronized
    fun onPacket(packet: TpmsPacket, nowMs: Long): Boolean {
        discovered[packet.sensorId] = DiscoveredTpmsSensor(
            sensorId = packet.sensorId,
            macAddress = packet.macAddress,
            protocol = packet.protocol,
            pressureBar = packet.pressureBar,
            temperatureC = packet.temperatureC,
            batteryVolts = packet.batteryVolts,
            batteryPercent = packet.batteryPercent,
            rssi = packet.rssi,
            seenAtMs = nowMs,
        )
        var matchedWheel = false
        WheelPosition.entries.forEach { pos ->
            if (wheels[pos]?.sensorId == packet.sensorId) {
                wheels[pos] = WheelReading(
                    position = pos,
                    sensorId = packet.sensorId,
                    protocol = packet.protocol,
                    pressureBar = packet.pressureBar,
                    temperatureC = packet.temperatureC,
                    batteryVolts = packet.batteryVolts,
                    batteryPercent = packet.batteryPercent,
                    status = packet.status,
                    updatedAtMs = nowMs,
                )
                matchedWheel = true
            }
        }
        return matchedWheel
    }
}

/** Serializes last-known TPMS wheel readings to JSON for DataStore reboot persistence. */
internal fun Map<WheelPosition, WheelReading>.encodeTpmsCache(): String {
    val root = JSONObject()
    forEach { (pos, reading) ->
        if (reading.sensorId != null || reading.pressureBar != null) {
            root.put(
                pos.code,
                JSONObject().apply {
                    if (reading.sensorId != null) put("id", reading.sensorId)
                    if (reading.protocol != null) put("proto", reading.protocol)
                    if (reading.pressureBar != null) put("bar", reading.pressureBar.toDouble())
                    if (reading.temperatureC != null) put("temp", reading.temperatureC)
                    if (reading.batteryVolts != null) put("batt", reading.batteryVolts.toDouble())
                    if (reading.batteryPercent != null) put("bpct", reading.batteryPercent)
                    put("st", reading.status.code)
                    put("ts", reading.updatedAtMs)
                },
            )
        }
    }
    return root.toString()
}

/** Decodes cached TPMS wheel readings from JSON; returns empty map on invalid input. */
internal fun String?.decodeTpmsCache(): Map<WheelPosition, WheelReading> {
    if (isNullOrBlank()) return emptyMap()
    return runCatching {
        val root = JSONObject(this)
        buildMap {
            WheelPosition.entries.forEach { pos ->
                val obj = root.optJSONObject(pos.code) ?: return@forEach
                val id = obj.optString("id").takeIf { it.isNotBlank() }
                val proto = obj.optString("proto").takeIf { it.isNotBlank() }
                val bar = if (obj.has("bar")) obj.optDouble("bar", Double.NaN).toFloat().takeIf { it.isFinite() } else null
                val temp = if (obj.has("temp")) obj.optInt("temp") else null
                val batt = if (obj.has("batt")) obj.optDouble("batt", Double.NaN).toFloat().takeIf { it.isFinite() } else null
                val bpct = if (obj.has("bpct")) obj.optInt("bpct") else null
                val status = obj.optInt("st", TpmsSensorStatus.UNKNOWN.code).toTpmsStatus()
                val ts = obj.optLong("ts", 0L)
                put(
                    pos,
                    WheelReading(
                        position = pos,
                        sensorId = id,
                        protocol = proto,
                        pressureBar = bar,
                        temperatureC = temp,
                        batteryVolts = batt,
                        batteryPercent = bpct,
                        status = status,
                        updatedAtMs = ts,
                    ),
                )
            }
        }
    }.getOrDefault(emptyMap())
}

/** Required runtime BLE scan permissions for the current Android API level. */
internal fun requiredTpmsPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

interface TpmsRepository {
    val state: StateFlow<TpmsUiState>

    fun refreshAvailability()
    fun startBoundedScan(): Boolean
    fun stopScan()
    fun setMonitoringEnabled(enabled: Boolean)
    fun setUnit(unit: TpmsPressureUnit)
    fun bindSensor(position: WheelPosition, sensorId: String): Boolean
    fun unbindWheel(position: WheelPosition)
    fun swapWheels(a: WheelPosition, b: WheelPosition)
    fun close()
}

internal class DefaultTpmsRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : TpmsRepository {

    private val appContext = context.applicationContext
    private val dataStore = appContext.activityCenterDataStore
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val store = TpmsStateStore()
    private val dutyPolicy = TpmsDutyCyclePolicy()

    private val _state = MutableStateFlow(TpmsUiState(availability = computeAvailability()))
    override val state: StateFlow<TpmsUiState> = _state.asStateFlow()

    @Volatile private var activeScanner: BluetoothLeScanner? = null
    @Volatile private var activeCallback: ScanCallback? = null
    @Volatile private var manualDiscoveryActive = false
    @Volatile private var screenOff = false
    @Volatile private var receiversRegistered = false
    @Volatile private var pausedReason: String? = null

    private var discoveryTimerJob: Job? = null
    private var dutyCycleJob: Job? = null
    private var persistCacheJob: Job? = null

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (btState != BluetoothAdapter.STATE_ON) {
                        stopHardwareScan()
                        manualDiscoveryActive = false
                        discoveryTimerJob?.cancel()
                    } else {
                        syncDutyCycle()
                    }
                    refreshAvailability()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    screenOff = true
                    if (!manualDiscoveryActive) {
                        stopHardwareScan()
                    }
                    evaluateDutyPolicyNow()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOff = false
                    evaluateDutyPolicyNow()
                    syncDutyCycle()
                }
            }
        }
    }

    init {
        scope.launch {
            val prefs = dataStore.data
                .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
                .first()
            val savedUnit = if (prefs[KEY_UNIT] == TpmsPressureUnit.PSI.name) {
                TpmsPressureUnit.PSI
            } else {
                TpmsPressureUnit.BAR
            }
            val savedMonitoring = prefs[KEY_MONITORING_ENABLED] ?: false
            val bindings = mapOf(
                WheelPosition.FL to prefs[KEY_ID_FL],
                WheelPosition.FR to prefs[KEY_ID_FR],
                WheelPosition.RL to prefs[KEY_ID_RL],
                WheelPosition.RR to prefs[KEY_ID_RR],
            )
            val cached = prefs[KEY_CACHE_JSON].decodeTpmsCache()
            store.seedFromPersisted(savedUnit, savedMonitoring, bindings, cached)
            emitState()
            syncDutyCycle()
        }
    }

    override fun refreshAvailability() {
        emitState()
        syncDutyCycle()
    }

    override fun startBoundedScan(): Boolean {
        val avail = computeAvailability()
        if (avail != TpmsAvailability.READY) {
            emitState(availabilityOverride = avail)
            return false
        }
        discoveryTimerJob?.cancel()
        stopHardwareScan()
        manualDiscoveryActive = true
        registerReceiversIfNeeded()

        if (!startHardwareScan(ScanSettings.SCAN_MODE_BALANCED)) {
            manualDiscoveryActive = false
            emitState()
            return false
        }

        emitState(scanning = true, remainingSec = TPMS_DISCOVERY_SCAN_SECONDS)
        discoveryTimerJob = scope.launch {
            for (sec in TPMS_DISCOVERY_SCAN_SECONDS - 1 downTo 0) {
                delay(1_000L)
                if (!manualDiscoveryActive) return@launch
                if (sec == 0) {
                    manualDiscoveryActive = false
                    stopHardwareScan()
                    emitState(scanning = false, remainingSec = 0)
                    syncDutyCycle()
                } else {
                    emitState(scanning = true, remainingSec = sec)
                }
            }
        }
        return true
    }

    override fun stopScan() {
        manualDiscoveryActive = false
        discoveryTimerJob?.cancel()
        discoveryTimerJob = null
        stopHardwareScan()
        if (!store.isMonitoringEnabled() || store.boundCount() == 0) {
            unregisterReceiversIfNeeded()
        }
        emitState(scanning = false, remainingSec = 0)
    }

    override fun setMonitoringEnabled(enabled: Boolean) {
        store.setMonitoringEnabled(enabled)
        scope.launch {
            try { dataStore.edit { it[KEY_MONITORING_ENABLED] = enabled } } catch (_: Throwable) {}
        }
        if (!enabled) {
            dutyCycleJob?.cancel()
            dutyCycleJob = null
            pausedReason = null
            if (!manualDiscoveryActive) {
                stopHardwareScan()
                unregisterReceiversIfNeeded()
            }
        } else {
            syncDutyCycle()
        }
        emitState()
    }

    override fun setUnit(unit: TpmsPressureUnit) {
        store.setUnit(unit)
        emitState()
        scope.launch {
            try { dataStore.edit { it[KEY_UNIT] = unit.name } } catch (_: Throwable) {}
        }
    }

    override fun bindSensor(position: WheelPosition, sensorId: String): Boolean {
        val ok = store.bindSensor(position, sensorId)
        if (!ok) return false
        emitState()
        persistBindingsAndCacheNow()
        syncDutyCycle()
        return true
    }

    override fun unbindWheel(position: WheelPosition) {
        store.unbindWheel(position)
        emitState()
        persistBindingsAndCacheNow()
        syncDutyCycle()
    }

    override fun swapWheels(a: WheelPosition, b: WheelPosition) {
        store.swapWheels(a, b)
        emitState()
        persistBindingsAndCacheNow()
    }

    override fun close() {
        manualDiscoveryActive = false
        discoveryTimerJob?.cancel()
        discoveryTimerJob = null
        dutyCycleJob?.cancel()
        dutyCycleJob = null
        stopHardwareScan()
        unregisterReceiversIfNeeded()
    }

    private fun syncDutyCycle() {
        val shouldExist = store.isMonitoringEnabled() && store.boundCount() > 0 &&
            computeAvailability() == TpmsAvailability.READY
        if (!shouldExist) {
            dutyCycleJob?.cancel()
            dutyCycleJob = null
            pausedReason = null
            if (!manualDiscoveryActive) {
                stopHardwareScan()
                unregisterReceiversIfNeeded()
            }
            emitState()
            return
        }
        registerReceiversIfNeeded()
        if (dutyCycleJob?.isActive == true) return
        dutyCycleJob = scope.launch {
            while (isActive) {
                if (manualDiscoveryActive) {
                    delay(1_000L)
                    continue
                }
                val decision = evaluateDutyPolicyNow()
                if (!decision.shouldScan || computeAvailability() != TpmsAvailability.READY) {
                    stopHardwareScan()
                    delay(TPMS_PARK_CHECK_INTERVAL_MS)
                    continue
                }
                // Duty-cycled LOW_POWER window: 10s passive scan, then 50s sleep.
                val started = startHardwareScan(ScanSettings.SCAN_MODE_LOW_POWER)
                if (started) {
                    delay(TPMS_DUTY_SCAN_MS)
                    if (!manualDiscoveryActive) {
                        stopHardwareScan()
                    }
                }
                var slept = 0L
                while (slept < TPMS_DUTY_SLEEP_MS && isActive && !manualDiscoveryActive) {
                    val step = minOf(TPMS_PARK_CHECK_INTERVAL_MS, TPMS_DUTY_SLEEP_MS - slept)
                    delay(step)
                    slept += step
                    evaluateDutyPolicyNow()
                }
            }
        }
    }

    private fun evaluateDutyPolicyNow(): TpmsDutyDecision {
        val decision = dutyPolicy.evaluate(
            monitoringEnabled = store.isMonitoringEnabled(),
            boundCount = store.boundCount(),
            screenOff = screenOff,
            gear = LiveCanBus.gear,
            nowMs = SystemClock.elapsedRealtime(),
        )
        if (pausedReason != decision.pauseReason) {
            pausedReason = decision.pauseReason
            emitState()
        }
        return decision
    }

    @SuppressLint("MissingPermission")
    private fun startHardwareScan(scanMode: Int): Boolean {
        stopHardwareScan()
        val adapter = bluetoothAdapter() ?: return false
        val enabled = try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!enabled) return false

        val scanner = try {
            adapter.bluetoothLeScanner
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalStateException) {
            null
        } ?: return false

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach(::handleScanResult)
            }

            override fun onScanFailed(errorCode: Int) {
                stopHardwareScan()
                if (manualDiscoveryActive) {
                    manualDiscoveryActive = false
                    discoveryTimerJob?.cancel()
                    emitState(scanning = false, remainingSec = 0)
                }
            }
        }

        // Strictly hardware-offloaded ScanFilters so Bluetooth controller discards non-TPMS beacons
        // (phones, watches, headsets) without waking the UIS8581A CPU.
        val filters = buildHardwareScanFilters()
        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .build()

        val started = try {
            scanner.startScan(filters, settings, callback)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        } catch (_: Throwable) {
            false
        }
        if (!started) return false

        activeScanner = scanner
        activeCallback = callback
        return true
    }

    @SuppressLint("MissingPermission")
    private fun stopHardwareScan() {
        val scanner = activeScanner
        val callback = activeCallback
        activeScanner = null
        activeCallback = null
        if (scanner != null && callback != null) {
            try {
                if (bluetoothAdapter()?.isEnabled == true) {
                    scanner.stopScan(callback)
                }
            } catch (_: SecurityException) {
            } catch (_: IllegalStateException) {
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildHardwareScanFilters(): List<ScanFilter> = listOf(
        ScanFilter.Builder().setServiceUuid(ParcelUuid(TPMS_SERVICE_UUID_FBB0)).build(),
        ScanFilter.Builder().setServiceUuid(ParcelUuid(TPMS_SERVICE_UUID_FBC0)).build(),
        ScanFilter.Builder().setManufacturerData(TPMS_COMPANY_TPMSII, ByteArray(0)).build(),
        ScanFilter.Builder().setManufacturerData(TPMS_COMPANY_ELINK_LE, ByteArray(0)).build(),
        ScanFilter.Builder().setManufacturerData(TPMS_COMPANY_GENERIC_AC00, ByteArray(0)).build(),
    )

    private fun handleScanResult(result: ScanResult) {
        val mac = result.device?.address ?: return
        val record = result.scanRecord ?: return
        val uuids = record.serviceUuids
        val hasFbb0 = uuids?.any { it.uuid == TPMS_SERVICE_UUID_FBB0 } == true
        val hasElink = hasFbb0 || uuids?.any { it.uuid == TPMS_SERVICE_UUID_FBC0 } == true

        val msd = record.manufacturerSpecificData
        var decoded: TpmsPacket? = null
        if (msd != null && msd.size() > 0) {
            for (i in 0 until msd.size()) {
                val companyId = msd.keyAt(i)
                val bytes = msd.valueAt(i) ?: continue
                decoded = parseTpmsAdvertisement(
                    companyId = companyId,
                    manufacturerData = bytes,
                    macAddress = mac,
                    rssi = result.rssi,
                    hasFbb0Uuid = hasFbb0,
                    hasElinkUuid = hasElink,
                )
                if (decoded != null) break
            }
        }
        if (decoded == null) {
            val rawBytes = record.bytes
            if (rawBytes != null) {
                decoded = rawBytes.decodeTpmsScanRecord(macAddress = mac, rssi = result.rssi)
            }
        }
        val packet = decoded ?: return
        val updatedWheel = store.onPacket(packet, System.currentTimeMillis())
        emitState()
        if (updatedWheel) {
            scheduleCachePersist()
        }
    }

    private fun scheduleCachePersist() {
        persistCacheJob?.cancel()
        persistCacheJob = scope.launch {
            delay(TPMS_CACHE_PERSIST_DEBOUNCE_MS)
            val encoded = store.wheelMap().encodeTpmsCache()
            try { dataStore.edit { it[KEY_CACHE_JSON] = encoded } } catch (_: Throwable) {}
        }
    }

    private fun persistBindingsAndCacheNow() {
        val map = store.wheelMap()
        val encoded = map.encodeTpmsCache()
        scope.launch {
            try {
                dataStore.edit { prefs ->
                    WheelPosition.entries.forEach { pos ->
                        val key = keyForWheel(pos)
                        val id = map[pos]?.sensorId
                        if (id.isNullOrBlank()) prefs.remove(key) else prefs[key] = id
                    }
                    prefs[KEY_CACHE_JSON] = encoded
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun registerReceiversIfNeeded() {
        if (receiversRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val ok = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                systemStateReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
            true
        }.getOrDefault(false)
        receiversRegistered = ok
    }

    private fun unregisterReceiversIfNeeded() {
        if (!receiversRegistered) return
        try { appContext.unregisterReceiver(systemStateReceiver) } catch (_: Throwable) {}
        receiversRegistered = false
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        runCatching { appContext.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()

    private fun hasScanPermission(): Boolean =
        requiredTpmsPermissions().all { perm ->
            ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
        }

    private fun computeAvailability(): TpmsAvailability {
        if (!appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return TpmsAvailability.UNSUPPORTED
        }
        val adapter = bluetoothAdapter() ?: return TpmsAvailability.UNSUPPORTED
        if (!hasScanPermission()) return TpmsAvailability.NO_PERMISSION
        val enabled = try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!enabled) return TpmsAvailability.BLUETOOTH_OFF
        return TpmsAvailability.READY
    }

    private fun emitState(
        scanning: Boolean = manualDiscoveryActive,
        remainingSec: Int = _state.value.scanRemainingSec,
        availabilityOverride: TpmsAvailability? = null,
    ) {
        _state.value = TpmsUiState(
            unit = store.unit(),
            availability = availabilityOverride ?: computeAvailability(),
            monitoringEnabled = store.isMonitoringEnabled(),
            monitoringPausedReason = pausedReason,
            scanning = scanning,
            scanRemainingSec = if (scanning) remainingSec else 0,
            wheels = store.wheelMap(),
            discovered = store.discoveredList(),
        )
    }

    private fun keyForWheel(pos: WheelPosition) = when (pos) {
        WheelPosition.FL -> KEY_ID_FL
        WheelPosition.FR -> KEY_ID_FR
        WheelPosition.RL -> KEY_ID_RL
        WheelPosition.RR -> KEY_ID_RR
    }

    private companion object {
        val KEY_UNIT = stringPreferencesKey("tpms_unit")
        val KEY_MONITORING_ENABLED = booleanPreferencesKey("tpms_monitoring_enabled")
        val KEY_ID_FL = stringPreferencesKey("tpms_id_fl")
        val KEY_ID_FR = stringPreferencesKey("tpms_id_fr")
        val KEY_ID_RL = stringPreferencesKey("tpms_id_rl")
        val KEY_ID_RR = stringPreferencesKey("tpms_id_rr")
        val KEY_CACHE_JSON = stringPreferencesKey("tpms_cache_json")
    }
}
