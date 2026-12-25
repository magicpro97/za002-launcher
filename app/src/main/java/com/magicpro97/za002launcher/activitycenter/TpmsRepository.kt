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
import android.hardware.usb.UsbManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.data.gear.GearSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

internal const val TPMS_DISCOVERY_SCAN_SECONDS = 30
internal const val TPMS_BT_ENABLE_TIMEOUT_MS = 6_000L
internal const val TPMS_SCANNER_SETTLE_MAX_WAIT_MS = 500L
internal const val TPMS_SCANNER_SETTLE_STEP_MS = 100L
internal const val TPMS_RAW_LOG_MAX_MACS = 30
internal const val TPMS_DUTY_SCAN_MS = 10_000L
internal const val TPMS_DUTY_SLEEP_MS = 50_000L
internal const val TPMS_PARK_PAUSE_MS = 120_000L
private const val TPMS_PARK_CHECK_INTERVAL_MS = 5_000L
private const val TPMS_CACHE_PERSIST_DEBOUNCE_MS = 1_500L

enum class TpmsAvailability {
    READY,
    NO_PERMISSION,
    LOCATION_OFF,
    BLUETOOTH_OFF,
    BLUETOOTH_ENABLING,
    SCANNER_UNAVAILABLE,
    UNSUPPORTED,
}

enum class TpmsSystemAction {
    REQUEST_ENABLE_BLUETOOTH,
}

@Immutable
data class WheelReading(
    val position: WheelPosition,
    val sensorId: String? = null,
    val macAddress: String? = null,
    val protocol: String? = null,
    val pressureBar: Float? = null,
    val temperatureC: Int? = null,
    val batteryVolts: Float? = null,
    val batteryPercent: Int? = null,
    val status: TpmsSensorStatus = TpmsSensorStatus.UNKNOWN,
    val updatedAtMs: Long = 0L,
    val nativeFullId: String? = null,
    val verifiedThisRun: Boolean = false,
) {
    val hasReading: Boolean get() = pressureBar != null

    internal val canAlert: Boolean get() = verifiedThisRun && !sensorId.isNullOrBlank() &&
        System.currentTimeMillis() - updatedAtMs in 0..120_000L

    val isAlert: Boolean
        get() {
            if (!canAlert) return false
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
            !canAlert -> null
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
    val nativeFullId: String? = null,
    val lastHeardAtMs: Long = seenAtMs,
)

@Immutable
data class TpmsUiState(
    val unit: TpmsPressureUnit = TpmsPressureUnit.BAR,
    val availability: TpmsAvailability = TpmsAvailability.READY,
    val monitoringEnabled: Boolean = false,
    val monitoringPausedReason: String? = null,
    val scanning: Boolean = false,
    val scanRemainingSec: Int = 0,
    val rawBleDeviceCount: Int = 0,
    val lastScanError: String? = null,
    val lastScanCompletedEmpty: Boolean = false,
    val wheels: Map<WheelPosition, WheelReading> = defaultWheelMap(),
    val discovered: List<DiscoveredTpmsSensor> = emptyList(),
    val diagnosticsEnabled: Boolean = false,
    val diagnosticDevices: List<TpmsDiagnosticDevice> = emptyList(),
    val tireTestPhase: TireTestPhase = TireTestPhase.BASELINE,
    val capturePath: String? = null,
    val scanCompleted: Boolean = false,
) {
    val boundCount: Int get() = wheels.values.count { !it.sensorId.isNullOrBlank() }
    val hasAnyReading: Boolean get() = wheels.values.any { it.hasReading }
}

internal fun defaultWheelMap(): Map<WheelPosition, WheelReading> =
    WheelPosition.entries.associateWith { WheelReading(position = it) }

/**
 * Debug-only visual test hook for emulator UI screenshot verification.
 * Always ignored in release builds (`BuildConfig.DEBUG == false`).
 */
@Singleton
internal class TpmsDebugOverride @Inject constructor() {
    @Volatile var state: TpmsUiState? = null
}

/** Pure preflight availability evaluator across Android 10 (API 29–30) and API 31+. */
internal fun evaluateTpmsAvailability(
    hasBleFeature: Boolean,
    hasAdapter: Boolean,
    hasScanPermission: Boolean,
    sdkInt: Int,
    isLocationEnabled: Boolean,
    isBluetoothEnabled: Boolean,
    isBluetoothEnabling: Boolean,
    hasLeScanner: Boolean,
): TpmsAvailability {
    if (!hasBleFeature || !hasAdapter) return TpmsAvailability.UNSUPPORTED
    if (!hasScanPermission) return TpmsAvailability.NO_PERMISSION
    if (sdkInt < Build.VERSION_CODES.S && !isLocationEnabled) return TpmsAvailability.LOCATION_OFF
    if (isBluetoothEnabling && !isBluetoothEnabled) return TpmsAvailability.BLUETOOTH_ENABLING
    if (!isBluetoothEnabled) return TpmsAvailability.BLUETOOTH_OFF
    if (!hasLeScanner) return TpmsAvailability.SCANNER_UNAVAILABLE
    return TpmsAvailability.READY
}

/** Validates standard uppercase colon-separated BLE MAC addresses (`AA:BB:CC:DD:EE:FF`). */
internal fun String.isValidBleMac(): Boolean {
    if (length != 17) return false
    for (i in indices) {
        val c = this[i]
        if (i % 3 == 2) {
            if (c != ':') return false
        } else {
            val hex = c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'
            if (!hex) return false
        }
    }
    return true
}

/** Hardware scan filter strategy: discovery uses `filters = null`, background uses MACs or FBB0/FBC0 only. */
internal sealed interface TpmsFilterPlan {
    /** Discovery scan: `filters = null`, decoding everything in software to bypass UIS8581A APCF bugs. */
    data object Unfiltered : TpmsFilterPlan

    /** Background duty-cycle: filter directly by bound sensor MAC addresses when all bound MACs are known. */
    data class BoundMacs(val macAddresses: List<String>) : TpmsFilterPlan

    /** Background duty-cycle fallback: strictly 2 Service UUIDs (`FBB0`, `FBC0`), zero empty manufacturerData filters. */
    data class ServiceUuids(val uuids: List<UUID>) : TpmsFilterPlan
    data class VerifiedProtocols(val bindings: List<WheelReading>) : TpmsFilterPlan
}

internal fun resolveTpmsFilterPlan(
    isDiscovery: Boolean,
    boundCount: Int,
    boundMacAddresses: List<String>,
): TpmsFilterPlan {
    if (isDiscovery) return TpmsFilterPlan.Unfiltered
    val validMacs = boundMacAddresses
        .map { it.trim().uppercase(Locale.US) }
        .filter { it.isValidBleMac() }
        .distinct()
    return if (boundCount > 0 && validMacs.size >= boundCount) {
        TpmsFilterPlan.BoundMacs(validMacs)
    } else {
        TpmsFilterPlan.ServiceUuids(listOf(TPMS_SERVICE_UUID_FBB0, TPMS_SERVICE_UUID_FBC0))
    }
}

internal fun bluetoothStateName(state: Int): String = when (state) {
    BluetoothAdapter.STATE_OFF -> "OFF"
    BluetoothAdapter.STATE_TURNING_ON -> "TURNING_ON"
    BluetoothAdapter.STATE_ON -> "ON"
    BluetoothAdapter.STATE_TURNING_OFF -> "TURNING_OFF"
    else -> "ERROR($state)"
}

/** Read-only USB device descriptor metadata (never opens or claims any USB device). */
internal data class UsbDeviceMeta(
    val vendorId: Int,
    val productId: Int,
    val deviceClass: Int,
    val productName: String?,
    val manufacturerName: String?,
)

internal fun formatUsbDevicesForLog(devices: List<UsbDeviceMeta>): String {
    if (devices.isEmpty()) return "none"
    return devices.joinToString(", ") { dev ->
        val rawLabel = (dev.productName ?: dev.manufacturerName).orEmpty().trim()
            .replace(Regex("\\s+"), "_")
            .take(32)
        val label = rawLabel.ifEmpty { "cls=${dev.deviceClass}" }
        String.format(Locale.US, "%04X:%04X %s", dev.vendorId and 0xFFFF, dev.productId and 0xFFFF, label)
    }
}

/** Rate-limited raw BLE observation tracker for a single discovery scan session. */
internal class TpmsDiscoverySessionTracker(
    private val startedAtMs: Long,
    private val maxLoggedMacs: Int = TPMS_RAW_LOG_MAX_MACS,
) {
    private val seenMacs = LinkedHashSet<String>()
    private val loggedMacs = HashSet<String>()
    private val matchedSensors = LinkedHashSet<String>()
    private var packetCount = 0

    @get:Synchronized
    val rawDeviceCount: Int
        get() = seenMacs.size

    @get:Synchronized
    val rawPacketCount: Int
        get() = packetCount

    @get:Synchronized
    val tpmsSensorCount: Int
        get() = matchedSensors.size

    /**
     * Records one BLE advertisement packet and returns `true` iff this MAC should be emitted to
     * `AppLog` (at most once per MAC and capped at [maxLoggedMacs] per discovery session).
     */
    @Synchronized
    fun recordPacket(macAddress: String, sensorId: String?): RecordOutcome {
        val normMac = macAddress.trim().uppercase(Locale.US)
        packetCount++
        val isNewMac = seenMacs.add(normMac)
        if (!sensorId.isNullOrBlank()) {
            matchedSensors.add(sensorId)
        }
        val shouldLog = loggedMacs.size < maxLoggedMacs && loggedMacs.add(normMac)
        return RecordOutcome(
            isNewMac = isNewMac,
            shouldLogRaw = shouldLog,
            rawDeviceCount = seenMacs.size,
        )
    }

    @Synchronized
    fun formatSummary(nowMs: Long): String {
        val durSec = ((nowMs - startedAtMs).coerceAtLeast(0L) + 500L) / 1_000L
        return "tpms scan summary durSec=$durSec rawDevices=${seenMacs.size} rawPackets=$packetCount tpmsSensors=${matchedSensors.size}"
    }

    data class RecordOutcome(
        val isNewMac: Boolean,
        val shouldLogRaw: Boolean,
        val rawDeviceCount: Int,
    )
}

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
    fun boundMacAddresses(): List<String> = wheels.values
        .mapNotNull { r -> r.macAddress?.takeIf { !r.sensorId.isNullOrBlank() && it.isValidBleMac() } }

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
                macAddress = known.macAddress,
                protocol = known.protocol,
                pressureBar = known.pressureBar,
                temperatureC = known.temperatureC,
                batteryVolts = known.batteryVolts,
                batteryPercent = known.batteryPercent,
                status = TpmsSensorStatus.NORMAL,
                updatedAtMs = known.seenAtMs,
                nativeFullId = known.nativeFullId,
                verifiedThisRun = true,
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

    @Synchronized
    fun markKnownSensorHeard(nativeFullId: String, protocol: String, nowMs: Long): Boolean {
        val entry = discovered.entries.firstOrNull { it.value.nativeFullId == nativeFullId && it.value.protocol == protocol }
            ?: return false
        entry.setValue(entry.value.copy(lastHeardAtMs = nowMs))
        return true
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
            nativeFullId = packet.nativeFullId,
        )
        var matchedWheel = false
        WheelPosition.entries.forEach { pos ->
            val binding = wheels[pos]
            if (binding?.sensorId == packet.sensorId &&
                (binding.nativeFullId == null || binding.nativeFullId == packet.nativeFullId) &&
                (binding.protocol == null || binding.protocol == packet.protocol)
            ) {
                wheels[pos] = WheelReading(
                    position = pos,
                    sensorId = packet.sensorId,
                    macAddress = packet.macAddress,
                    protocol = packet.protocol,
                    pressureBar = packet.pressureBar,
                    temperatureC = packet.temperatureC,
                    batteryVolts = packet.batteryVolts,
                    batteryPercent = packet.batteryPercent,
                    status = packet.status,
                    updatedAtMs = nowMs,
                    nativeFullId = packet.nativeFullId,
                    verifiedThisRun = true,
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
                    if (reading.macAddress != null) put("mac", reading.macAddress)
                    if (reading.protocol != null) put("proto", reading.protocol)
                    if (reading.pressureBar != null) put("bar", reading.pressureBar.toDouble())
                    if (reading.temperatureC != null) put("temp", reading.temperatureC)
                    if (reading.batteryVolts != null) put("batt", reading.batteryVolts.toDouble())
                    if (reading.batteryPercent != null) put("bpct", reading.batteryPercent)
                    put("st", reading.status.code)
                    put("ts", reading.updatedAtMs)
                    reading.nativeFullId?.let { put("native", it) }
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
                val mac = obj.optString("mac").takeIf { it.isNotBlank() }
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
                        macAddress = mac,
                        protocol = proto,
                        pressureBar = bar,
                        temperatureC = temp,
                        batteryVolts = batt,
                        batteryPercent = bpct,
                        status = status,
                        updatedAtMs = ts,
                        nativeFullId = obj.optString("native").takeIf { it.isNotBlank() },
                    ),
                )
            }
        }
    }.getOrDefault(emptyMap())
}

/** Required runtime BLE scan permissions for the given Android API level. */
internal fun requiredTpmsPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> =
    if (sdkInt >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

/** Raw BLE advertisement payload abstracted from Android `ScanResult` for JVM unit testing. */
internal interface TpmsScanListener {
    fun onAdvertisement(ad: RawBleAdvertisement)
    fun onScanFailed(errorCode: Int)
}

internal sealed interface TpmsScanStartResult {
    data object Started : TpmsScanStartResult
    data object BluetoothOff : TpmsScanStartResult
    data object ScannerUnavailable : TpmsScanStartResult
    data class Exception(val errorClass: String, val message: String?) : TpmsScanStartResult
}

internal interface TpmsHardwareBridge {
    val sdkInt: Int
    fun hasBleFeature(): Boolean
    fun hasAdapter(): Boolean
    fun hasScanPermission(): Boolean
    fun hasFineLocationPermission(): Boolean
    fun isLocationEnabled(): Boolean
    fun isBluetoothEnabled(): Boolean
    fun hasLeScanner(): Boolean
    fun requestBackgroundBluetoothEnable(): Boolean
    fun registerOneShotBluetoothStateListener(onStateChanged: (Int) -> Unit): () -> Unit
    fun registerSystemStateListeners(
        onBluetoothStateChanged: (Int) -> Unit,
        onLocationProvidersChanged: () -> Unit,
        onScreenOff: () -> Unit,
        onScreenOn: () -> Unit,
    ): Boolean
    fun unregisterSystemStateListeners()
    fun startBleScan(scanMode: Int, filterPlan: TpmsFilterPlan, listener: TpmsScanListener): TpmsScanStartResult
    fun stopBleScan()
    fun readUsbDevicesMetadata(): List<UsbDeviceMeta>
}

internal data class PersistedTpmsData(
    val unit: TpmsPressureUnit = TpmsPressureUnit.BAR,
    val monitoringEnabled: Boolean = false,
    val bindings: Map<WheelPosition, String?> = emptyMap(),
    val cachedReadings: Map<WheelPosition, WheelReading> = emptyMap(),
    val bthomeProfiles: Map<String, PressureReference> = emptyMap(),
    val passiveProfiles: Map<String, String> = emptyMap(),
)

internal interface TpmsPersistence {
    suspend fun load(): PersistedTpmsData
    suspend fun saveMonitoringEnabled(enabled: Boolean)
    suspend fun saveUnit(unit: TpmsPressureUnit)
    suspend fun saveBthomeProfiles(profiles: Map<String, PressureReference>) {}
    suspend fun savePassiveProfiles(profiles: Map<String, String>) {}
    suspend fun saveCache(encodedJson: String)
    suspend fun saveBindingsAndCache(bindings: Map<WheelPosition, String?>, encodedJson: String)
}

interface TpmsRepository {
    val state: StateFlow<TpmsUiState>
    val systemActions: SharedFlow<TpmsSystemAction>

    fun refreshAvailability()
    fun enableBluetoothAndScan(): Boolean
    fun startBoundedScan(): Boolean
    fun stopScan()
    fun setDiagnosticsEnabled(enabled: Boolean) {}
    fun markTireTestPhase(phase: TireTestPhase) {}
    fun enrollBthomeTire(mac: String, profile: PressureReference) {}
    fun enrollPassiveTire(mac: String, protocol: String) {}
    fun setMonitoringEnabled(enabled: Boolean)
    fun setUnit(unit: TpmsPressureUnit)
    fun bindSensor(position: WheelPosition, sensorId: String): Boolean
    fun unbindWheel(position: WheelPosition)
    fun swapWheels(a: WheelPosition, b: WheelPosition)
    fun close()
}

/** The USB gear, unless any source says the car is reversing: MCU and Settings can know that first, or alone. */
internal fun GearSource.tpmsGear(): String? = if (reversing) "R" else gear

internal class DefaultTpmsRepository internal constructor(
    private val hardware: TpmsHardwareBridge,
    private val persistence: TpmsPersistence,
    private val appLog: AppLog,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val elapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val gearProvider: () -> String? = { null },
    private val captureDirectory: java.io.File? = null,
    private val debugOverride: TpmsDebugOverride? = null,
) : TpmsRepository {

    constructor(
        context: Context,
        appLog: AppLog,
        gearSource: GearSource,
        debugOverride: TpmsDebugOverride,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        hardware = AndroidTpmsHardwareBridge(context.applicationContext),
        persistence = DataStoreTpmsPersistence(context.applicationContext),
        captureDirectory = java.io.File(context.cacheDir, "tpms-capture"),
        appLog = appLog,
        ioDispatcher = ioDispatcher,
        gearProvider = gearSource::tpmsGear,
        debugOverride = debugOverride,
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    // Confirmed settings writes are serialized and finish independently of scan shutdown.
    private val settingsDispatcher = ioDispatcher
    private var pendingSettingsWrite: Job? = null
    @Volatile private var closed = false
    private var scanGeneration = 0L
    private var diagnosticsEnabled = false
    private var enrollments = TpmsEnrollments()
    private var passiveProfiles = emptyMap<String, String>()

    @Synchronized
    override fun enrollPassiveTire(mac: String, protocol: String) {
        if (closed || !mac.isValidBleMac() || protocol !in setOf("Tesla/Autel", "FOBO")) return
        if (diff.devices().none { it.mac == mac && it.classification == protocol }) return
        val profiles = passiveProfiles + (mac.replace(":", "").uppercase(Locale.US) to protocol)
        setPassiveProfiles(profiles)
        saveSetting { savePassiveProfiles(profiles) }
    }

    private fun setPassiveProfiles(profiles: Map<String, String>) {
        passiveProfiles = profiles
        enrollments = enrollments.copy(
            teslaIds = profiles.filterValues { it == "Tesla/Autel" }.keys,
            foboIds = profiles.filterValues { it == "FOBO" }.keys,
        )
    }

    @Synchronized
    override fun enrollBthomeTire(mac: String, profile: PressureReference) {
        if (closed || !mac.isValidBleMac()) return
        if (diff.devices().none { it.mac == mac && it.classification == "BTHome v2" }) return
        val profiles = enrollments.bthomeProfiles + (mac.replace(":", "").uppercase(Locale.US) to profile)
        enrollments = enrollments.copy(bthomeProfiles = profiles)
        saveSetting { saveBthomeProfiles(profiles) }
    }
    private var tireTestPhase = TireTestPhase.BASELINE
    private var diff = TireDeflateDiff()
    private var discoveryId = ""
    private var scanStartedElapsedMs: Long? = null
    private var scanCompleted = false
    private var capture: TpmsCapture? = null
    private var capturePath: String? = null

    @Synchronized
    override fun setDiagnosticsEnabled(enabled: Boolean) {
        if (closed || manualDiscoveryActive) return
        diagnosticsEnabled = enabled
        emitState()
    }

    @Synchronized
    override fun markTireTestPhase(phase: TireTestPhase) {
        if (closed || !manualDiscoveryActive || !diagnosticsEnabled) return
        tireTestPhase = phase
        emitState()
    }

    private fun finishCapture(reason: String) {
        capture?.finish(reason)
        capture = null
    }
    private val store = TpmsStateStore()
    private val dutyPolicy = TpmsDutyCyclePolicy()

    private val _systemActions = MutableSharedFlow<TpmsSystemAction>(extraBufferCapacity = 4)
    override val systemActions: SharedFlow<TpmsSystemAction> = _systemActions.asSharedFlow()

    @Volatile private var manualDiscoveryActive = false
    @Volatile private var hardwareScanActive = false
    @Volatile private var bluetoothEnabling = false
    @Volatile private var screenOff = false
    @Volatile private var receiversRegistered = false
    @Volatile private var pausedReason: String? = null
    @Volatile private var lastScanError: String? = null
    @Volatile private var lastScanCompletedEmpty = false
    @Volatile private var rawBleDeviceCount = 0
    @Volatile private var sessionTracker: TpmsDiscoverySessionTracker? = null

    private val _state = MutableStateFlow(TpmsUiState(availability = computeAvailability()))
    override val state: StateFlow<TpmsUiState> = _state.asStateFlow()

    private var discoveryTimerJob: Job? = null
    private var btEnableJob: Job? = null
    private var dutyCycleJob: Job? = null
    private var persistCacheJob: Job? = null

    init {
        scope.launch {
            val saved = runCatching { persistence.load() }.getOrDefault(PersistedTpmsData())
            synchronized(this@DefaultTpmsRepository) {
                if (closed) return@launch
                enrollments = enrollments.copy(bthomeProfiles = saved.bthomeProfiles + enrollments.bthomeProfiles)
                setPassiveProfiles(saved.passiveProfiles + passiveProfiles)
                store.seedFromPersisted(saved.unit, saved.monitoringEnabled, saved.bindings, saved.cachedReadings)
                emitState()
                syncDutyCycle()
            }
        }
    }

    @Synchronized
    override fun refreshAvailability() {
        if (closed) return
        val availability = computeAvailability()
        if (manualDiscoveryActive && availability in setOf(TpmsAvailability.NO_PERMISSION, TpmsAvailability.LOCATION_OFF)) {
            lastScanError = "Quét bị ngắt do quyền hoặc vị trí"
            finishCapture("access_revoked")
            stopScan()
            return
        }
        emitState(availabilityOverride = availability)
        syncDutyCycle()
    }

    @Synchronized
    override fun enableBluetoothAndScan(): Boolean {
        if (closed) return false
        val avail = computeAvailability()
        when (avail) {
            TpmsAvailability.READY -> return startBoundedScan()
            TpmsAvailability.BLUETOOTH_ENABLING -> return true
            TpmsAvailability.UNSUPPORTED,
            TpmsAvailability.NO_PERMISSION,
            TpmsAvailability.LOCATION_OFF,
            TpmsAvailability.SCANNER_UNAVAILABLE,
            -> {
                emitState(availabilityOverride = avail)
                return false
            }
            TpmsAvailability.BLUETOOTH_OFF -> Unit
        }

        lastScanError = null
        lastScanCompletedEmpty = false

        if (hardware.sdkInt > Build.VERSION_CODES.R) {
            appLog.writeProbe("tpms bt auto-enable requested=false sdk=${hardware.sdkInt} fallback=ACTION_REQUEST_ENABLE")
            _systemActions.tryEmit(TpmsSystemAction.REQUEST_ENABLE_BLUETOOTH)
            emitState()
            return false
        }

        btEnableJob?.cancel()
        btEnableJob = scope.launch {
            var unregister: (() -> Unit)? = null
            try {
                var reachedOn = false
                bluetoothEnabling = true
                emitState(availabilityOverride = TpmsAvailability.BLUETOOTH_ENABLING)

                val enabledOutcome = withTimeoutOrNull(TPMS_BT_ENABLE_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        val settled = AtomicBoolean(false)
                        fun complete(value: Boolean) {
                            if (settled.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(value)
                            }
                        }

                        var sawTurningOn = false
                        val unregistered = AtomicBoolean(false)
                        val unregisterListener = synchronized(this@DefaultTpmsRepository) {
                            if (closed || !cont.isActive) return@suspendCancellableCoroutine
                            hardware.registerOneShotBluetoothStateListener { btState ->
                                if (closed || !cont.isActive) return@registerOneShotBluetoothStateListener
                                appLog.writeProbe("tpms bt state=${bluetoothStateName(btState)} during_scan=false")
                                when (btState) {
                                    BluetoothAdapter.STATE_TURNING_ON -> sawTurningOn = true
                                    BluetoothAdapter.STATE_ON -> complete(true)
                                    BluetoothAdapter.STATE_OFF -> if (sawTurningOn) complete(false)
                                }
                            }
                        }
                        val unreg = {
                            if (unregistered.compareAndSet(false, true)) unregisterListener()
                        }
                        unregister = unreg
                        cont.invokeOnCancellation { unreg() }

                        val requested = synchronized(this@DefaultTpmsRepository) {
                            !closed && cont.isActive && hardware.requestBackgroundBluetoothEnable()
                        }
                        appLog.writeProbe("tpms bt auto-enable requested=$requested")
                        if (!requested) {
                            complete(false)
                        } else if (hardware.isBluetoothEnabled()) {
                            complete(true)
                        }
                    }
                }
                reachedOn = enabledOutcome == true || hardware.isBluetoothEnabled()

                if (reachedOn) {
                    // Wait briefly for Android 10's BluetoothLeScanner binder to finish binding after STATE_ON.
                    var waited = 0L
                    while (!hardware.hasLeScanner() && waited < TPMS_SCANNER_SETTLE_MAX_WAIT_MS && isActive) {
                        delay(TPMS_SCANNER_SETTLE_STEP_MS)
                        waited += TPMS_SCANNER_SETTLE_STEP_MS
                    }
                    bluetoothEnabling = false
                    if (isActive) {
                        startBoundedScan()
                    }
                } else {
                    bluetoothEnabling = false
                    appLog.writeProbe("tpms bt auto-enable timeout=${enabledOutcome == null} fallback=ACTION_REQUEST_ENABLE")
                    synchronized(this@DefaultTpmsRepository) {
                        if (!closed) _systemActions.tryEmit(TpmsSystemAction.REQUEST_ENABLE_BLUETOOTH)
                    }
                    emitState()
                }
            } finally {
                unregister?.invoke()
                if (bluetoothEnabling) {
                    bluetoothEnabling = false
                    emitState()
                }
            }
        }
        return true
    }

    @Synchronized
    override fun startBoundedScan(): Boolean {
        if (closed) return false
        val avail = computeAvailability()
        if (avail != TpmsAvailability.READY) {
            appLog.writeProbe("tpms scan blocked avail=$avail")
            emitState(availabilityOverride = avail)
            return false
        }
        discoveryTimerJob?.cancel()
        discoveryTimerJob = null
        stopHardwareScan()

        capture?.finish("replaced")
        capture = null
        scanStartedElapsedMs = null
        scanCompleted = false
        discoveryId = UUID.randomUUID().toString()
        tireTestPhase = TireTestPhase.BASELINE
        diff = TireDeflateDiff()
        rawBleDeviceCount = 0
        lastScanError = null
        lastScanCompletedEmpty = false
        manualDiscoveryActive = true
        registerReceiversIfNeeded()

        logUsbDevicesMetadata()
        val sessionId = discoveryId
        if (diagnosticsEnabled && captureDirectory != null) {
            capturePath = null
            capture = TpmsCapture(captureDirectory, clockMs(), { file, summary ->
                appLog.writeProbe("tpms capture $summary")
                synchronized(this) {
                    if (!closed && discoveryId == sessionId) {
                        capturePath = file?.absolutePath
                        emitState()
                    }
                }
            })
        }
        sessionTracker = TpmsDiscoverySessionTracker(startedAtMs = elapsedMs())
        if (!startHardwareScan(scanMode = ScanSettings.SCAN_MODE_LOW_LATENCY, isDiscovery = true, isRestart = false)) {
            finishCapture("start_failed")
            manualDiscoveryActive = false
            sessionTracker = null
            emitState(scanning = false, remainingSec = 0)
            syncDutyCycle()
            return false
        }

        val started = elapsedMs()
        scanStartedElapsedMs = started
        val diagnostic = diagnosticsEnabled
        emitState(scanning = true, remainingSec = if (diagnostic) 0 else TPMS_DISCOVERY_SCAN_SECONDS)
        if (!diagnostic) discoveryTimerJob = scope.launch {
            val deadline = started + TPMS_DISCOVERY_SCAN_SECONDS * 1_000L
            while (isActive) {
                delay((deadline - elapsedMs()).coerceIn(1L, 1_000L))
                synchronized(this@DefaultTpmsRepository) {
                    if (closed || !manualDiscoveryActive || discoveryId != sessionId) return@launch
                    if (!hardware.hasScanPermission()) {
                        refreshAvailability()
                        return@launch
                    }
                    val remaining = deadline - elapsedMs()
                    if (remaining <= 0) {
                        val tracker = sessionTracker
                        tracker?.let(::finishDiscoveryLogSummary)
                        sessionTracker = null
                        manualDiscoveryActive = false
                        scanCompleted = true
                        finishCapture("completed")
                        stopHardwareScan()
                        lastScanCompletedEmpty = tracker?.tpmsSensorCount == 0
                        emitState(scanning = false, remainingSec = 0)
                        syncDutyCycle()
                        return@launch
                    }
                    emitState(scanning = true, remainingSec = ((remaining + 999) / 1000).toInt())
                }
            }
        }
        return true
    }

    @Synchronized
    override fun stopScan() {
        if (closed) return
        val wasDiscovery = manualDiscoveryActive
        finishCapture("stopped")
        val tracker = sessionTracker
        manualDiscoveryActive = false
        discoveryTimerJob?.cancel()
        discoveryTimerJob = null
        btEnableJob?.cancel()
        btEnableJob = null
        bluetoothEnabling = false
        stopHardwareScan()
        if (wasDiscovery && tracker != null) {
            rawBleDeviceCount = tracker.rawDeviceCount
            finishDiscoveryLogSummary(tracker)
        }
        sessionTracker = null
        if (!store.isMonitoringEnabled() || store.boundCount() == 0) {
            unregisterReceiversIfNeeded()
        }
        emitState(scanning = false, remainingSec = 0)
        syncDutyCycle()
    }

    @Synchronized
    override fun setMonitoringEnabled(enabled: Boolean) {
        if (closed) return
        store.setMonitoringEnabled(enabled)
        saveSetting { saveMonitoringEnabled(enabled) }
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

    @Synchronized
    override fun setUnit(unit: TpmsPressureUnit) {
        if (closed) return
        store.setUnit(unit)
        emitState()
        saveSetting { saveUnit(unit) }
    }

    @Synchronized
    override fun bindSensor(position: WheelPosition, sensorId: String): Boolean {
        if (closed) return false
        val ok = store.bindSensor(position, sensorId)
        if (!ok) return false
        emitState()
        persistBindingsAndCacheNow()
        syncDutyCycle()
        return true
    }

    @Synchronized
    override fun unbindWheel(position: WheelPosition) {
        if (closed) return
        store.unbindWheel(position)
        emitState()
        persistBindingsAndCacheNow()
        syncDutyCycle()
    }

    @Synchronized
    override fun swapWheels(a: WheelPosition, b: WheelPosition) {
        if (closed) return
        store.swapWheels(a, b)
        emitState()
        persistBindingsAndCacheNow()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        finishCapture("closed")
        scope.cancel()
        manualDiscoveryActive = false
        bluetoothEnabling = false
        btEnableJob?.cancel()
        btEnableJob = null
        discoveryTimerJob?.cancel()
        discoveryTimerJob = null
        dutyCycleJob?.cancel()
        dutyCycleJob = null
        persistCacheJob?.cancel()
        persistCacheJob = null
        sessionTracker = null
        try {
            stopHardwareScan()
        } finally {
            unregisterReceiversIfNeeded()
        }
        _state.value = _state.value.copy(scanning = false, scanRemainingSec = 0)
    }

    @Synchronized
    private fun syncDutyCycle() {
        if (closed) return
        val wantsMonitoring = store.isMonitoringEnabled() && store.boundCount() > 0
        val shouldExist = wantsMonitoring && computeAvailability() == TpmsAvailability.READY
        if (wantsMonitoring) registerReceiversIfNeeded()
        if (!shouldExist) {
            dutyCycleJob?.cancel()
            dutyCycleJob = null
            pausedReason = null
            if (!manualDiscoveryActive) {
                stopHardwareScan()
                if (!wantsMonitoring) unregisterReceiversIfNeeded()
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
                val dutyScan = synchronized(this@DefaultTpmsRepository) {
                    if (!isActive || closed) return@launch
                    if (manualDiscoveryActive) return@synchronized null
                    val decision = evaluateDutyPolicyNow()
                    if (!decision.shouldScan || computeAvailability() != TpmsAvailability.READY) {
                        stopHardwareScan()
                        return@synchronized null
                    }
                    if (startHardwareScan(ScanSettings.SCAN_MODE_LOW_POWER, isDiscovery = false, isRestart = false)) {
                        scanGeneration
                    } else {
                        null
                    }
                }
                if (dutyScan == null) {
                    delay(TPMS_PARK_CHECK_INTERVAL_MS)
                    continue
                }
                delay(TPMS_DUTY_SCAN_MS)
                synchronized(this@DefaultTpmsRepository) {
                    if (!closed && isActive && scanGeneration == dutyScan) stopHardwareScan()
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
            gear = gearProvider(),
            nowMs = elapsedMs(),
        )
        if (pausedReason != decision.pauseReason) {
            pausedReason = decision.pauseReason
            emitState()
        }
        return decision
    }

    @Synchronized
    private fun startHardwareScan(
        scanMode: Int,
        isDiscovery: Boolean,
        isRestart: Boolean,
    ): Boolean {
        if (closed) return false
        stopHardwareScan()
        val generation = scanGeneration
        val bound = store.wheelMap().values.filter { it.sensorId != null && it.protocol != null }
        val filterPlan = if (isDiscovery) TpmsFilterPlan.Unfiltered else {
            if (bound.isEmpty()) return false
            TpmsFilterPlan.VerifiedProtocols(bound)
        }
        val modeName = if (isDiscovery) "discovery" else "duty"
        val filterDesc = when (filterPlan) {
            TpmsFilterPlan.Unfiltered -> "none"
            is TpmsFilterPlan.BoundMacs -> "macs:${filterPlan.macAddresses.size}"
            is TpmsFilterPlan.VerifiedProtocols -> "protocols:${filterPlan.bindings.mapNotNull { it.protocol }.distinct().joinToString()}"
            is TpmsFilterPlan.ServiceUuids ->
                "uuids:${filterPlan.uuids.joinToString(",") { it.toShortBleUuidString() }}"
        }
        val scanModeName = when (scanMode) {
            ScanSettings.SCAN_MODE_LOW_LATENCY -> "LOW_LATENCY"
            ScanSettings.SCAN_MODE_BALANCED -> "BALANCED"
            ScanSettings.SCAN_MODE_LOW_POWER -> "LOW_POWER"
            else -> scanMode.toString()
        }
        if (!isRestart) {
            appLog.writeProbe(
                "tpms scan start mode=$modeName filters=$filterDesc scanMode=$scanModeName " +
                    "btOn=${hardware.isBluetoothEnabled()} locOn=${hardware.isLocationEnabled()} " +
                    "finePerm=${hardware.hasFineLocationPermission()}",
            )
        }

        val listener = object : TpmsScanListener {
            override fun onAdvertisement(ad: RawBleAdvertisement) {
                synchronized(this@DefaultTpmsRepository) {
                    if (!closed && scanGeneration == generation) {
                        if (hardware.hasScanPermission()) handleAdvertisement(ad) else refreshAvailability()
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) = synchronized(this@DefaultTpmsRepository) {
                if (closed || scanGeneration != generation) return@synchronized
                val errName = formatTpmsScanError(errorCode)
                appLog.writeProbe("tpms scan failed errorCode=$errorCode name=$errName mode=$modeName")
                stopHardwareScan()
                if (manualDiscoveryActive) {
                    sessionTracker?.let {
                        rawBleDeviceCount = it.rawDeviceCount
                        finishDiscoveryLogSummary(it)
                    }
                    sessionTracker = null
                    manualDiscoveryActive = false
                    discoveryTimerJob?.cancel()
                    discoveryTimerJob = null
                    finishCapture("scan_failed")
                    lastScanError = "$errName ($errorCode)"
                    emitState(scanning = false, remainingSec = 0)
                    syncDutyCycle()
                }
            }
        }

        return when (val result = hardware.startBleScan(scanMode, filterPlan, listener)) {
            TpmsScanStartResult.Started -> {
                val stillCurrent = scanGeneration == generation
                hardwareScanActive = stillCurrent
                if (!stillCurrent) hardware.stopBleScan()
                stillCurrent
            }
            TpmsScanStartResult.BluetoothOff -> {
                appLog.writeProbe("tpms scan failed reason=bluetooth_off mode=$modeName")
                if (isDiscovery) lastScanError = "Bluetooth đã tắt trước khi khởi chạy quét"
                false
            }
            TpmsScanStartResult.ScannerUnavailable -> {
                appLog.writeProbe("tpms scan failed reason=scanner_unavailable mode=$modeName")
                if (isDiscovery) lastScanError = "Bộ quét BLE chưa sẵn sàng"
                false
            }
            is TpmsScanStartResult.Exception -> {
                appLog.writeProbe("tpms scan failed reason=exception err=${result.errorClass}:${result.message} mode=$modeName")
                if (isDiscovery) lastScanError = "Lỗi khởi chạy quét BLE (${result.errorClass})"
                false
            }
        }
    }

    @Synchronized
    private fun stopHardwareScan() {
        ++scanGeneration
        hardwareScanActive = false
        hardware.stopBleScan()
    }

    private fun handleAdvertisement(ad: RawBleAdvertisement) {
        val mac = ad.macAddress
        val structures = ad.adStructures()
        val elinkBindings = store.wheelMap().values
            .filter { it.sensorId != null && it.protocol == TPMS_PROTO_TMAS_AILINK }
            .mapNotNull { it.nativeFullId ?: it.macAddress?.replace(":", "") }
            .toSet()
        val classification = classifyTpmsAdvertisement(ad, enrollments.copy(elinkIds = elinkBindings), structures)
        val decoded = (classification as? TpmsClassification.VerifiedReading)?.packet
        val tracker = sessionTracker
        var countChanged = false
        if (manualDiscoveryActive && tracker != null) {
            val outcome = tracker.recordPacket(macAddress = mac, sensorId = decoded?.sensorId)
            rawBleDeviceCount = outcome.rawDeviceCount
            val received = ad.receivedAtMs ?: clockMs()
            if (diagnosticsEnabled || classification is TpmsClassification.DiagnosticCandidate) {
                diff.record(discoveryId, tireTestPhase, ad, received, structures, classification)
            }
            capture?.record(TpmsRawFrame(ad, scanGeneration, 0L, received, structures, classification, tireTestPhase))
            countChanged = outcome.isNewMac || diagnosticsEnabled
        }

        if (decoded != null) {
            val updatedWheel = store.onPacket(decoded, clockMs())
            emitState()
            if (updatedWheel) {
                scheduleCachePersist()
            }
        } else if (
            (classification is TpmsClassification.DiagnosticCandidate &&
                classification.knownSensorId?.let { store.markKnownSensorHeard(it, classification.family, clockMs()) } == true) ||
            countChanged
        ) {
            emitState()
        }
    }

    private fun logUsbDevicesMetadata() {
        val devices = runCatching { hardware.readUsbDevicesMetadata() }.getOrElse { emptyList() }
        appLog.writeProbe("tpms usb devices=[${formatUsbDevicesForLog(devices)}]")
    }

    private fun finishDiscoveryLogSummary(tracker: TpmsDiscoverySessionTracker) {
        appLog.writeProbe(tracker.formatSummary(elapsedMs()))
    }

    private fun scheduleCachePersist() {
        persistCacheJob?.cancel()
        persistCacheJob = scope.launch {
            delay(TPMS_CACHE_PERSIST_DEBOUNCE_MS)
            val encoded = store.wheelMap().encodeTpmsCache()
            try { persistence.saveCache(encoded) } catch (_: Throwable) {}
        }
    }

    private fun persistBindingsAndCacheNow() {
        val map = store.wheelMap()
        val bindings = WheelPosition.entries.associateWith { map[it]?.sensorId }
        val encoded = map.encodeTpmsCache()
        persistCacheJob?.cancel()
        saveSetting { saveBindingsAndCache(bindings, encoded) }
    }

    private fun saveSetting(write: suspend TpmsPersistence.() -> Unit) {
        val previous = pendingSettingsWrite
        val destination = persistence
        pendingSettingsWrite = CoroutineScope(settingsDispatcher).launch {
            previous?.join()
            runCatching { destination.write() }
        }
    }

    @Synchronized
    private fun registerReceiversIfNeeded() {
        if (closed || receiversRegistered) return
        receiversRegistered = hardware.registerSystemStateListeners(
            onBluetoothStateChanged = ::onSystemBluetoothStateChanged,
            onLocationProvidersChanged = { refreshAvailability() },
            onScreenOff = { synchronized(this) {
                if (closed) return@synchronized
                screenOff = true
                if (!manualDiscoveryActive) {
                    stopHardwareScan()
                }
                evaluateDutyPolicyNow()
            } },
            onScreenOn = { synchronized(this) {
                if (closed) return@synchronized
                screenOff = false
                evaluateDutyPolicyNow()
                syncDutyCycle()
            } },
        )
    }

    @Synchronized
    private fun onSystemBluetoothStateChanged(btState: Int) {
        if (closed) return
        val stateName = bluetoothStateName(btState)
        val duringScan = manualDiscoveryActive || hardwareScanActive
        appLog.writeProbe("tpms bt state=$stateName during_scan=$duringScan")
        if (btState == BluetoothAdapter.STATE_OFF || btState == BluetoothAdapter.STATE_TURNING_OFF) {
            val wasManual = manualDiscoveryActive
            if (wasManual) {
                sessionTracker?.let {
                    rawBleDeviceCount = it.rawDeviceCount
                    finishDiscoveryLogSummary(it)
                }
                sessionTracker = null
            }
            stopHardwareScan()
            manualDiscoveryActive = false
            discoveryTimerJob?.cancel()
            discoveryTimerJob = null
            if (wasManual) {
                val seconds = scanStartedElapsedMs?.let { (elapsedMs() - it).coerceAtLeast(0) / 1000 } ?: 0
                finishCapture("bluetooth_off")
                appLog.writeProbe("tpms scan interrupted bluetooth=$stateName elapsedSec=$seconds generation=$scanGeneration")
                lastScanError = "Quét bị ngắt (BT đã tắt sau $seconds giây)"
            }
        }
        refreshAvailability()
    }

    @Synchronized
    private fun unregisterReceiversIfNeeded() {
        if (!receiversRegistered) return
        hardware.unregisterSystemStateListeners()
        receiversRegistered = false
    }

    private fun computeAvailability(): TpmsAvailability = evaluateTpmsAvailability(
        hasBleFeature = hardware.hasBleFeature(),
        hasAdapter = hardware.hasAdapter(),
        hasScanPermission = hardware.hasScanPermission(),
        sdkInt = hardware.sdkInt,
        isLocationEnabled = hardware.isLocationEnabled(),
        isBluetoothEnabled = hardware.isBluetoothEnabled(),
        isBluetoothEnabling = bluetoothEnabling,
        hasLeScanner = hardware.hasLeScanner(),
    )

    @Synchronized
    private fun emitState(
        scanning: Boolean = manualDiscoveryActive,
        remainingSec: Int = _state.value.scanRemainingSec,
        availabilityOverride: TpmsAvailability? = null,
    ) {
        if (closed) return
        if (BuildConfig.DEBUG) {
            debugOverride?.state?.let {
                _state.value = it
                return
            }
        }
        _state.value = TpmsUiState(
            unit = store.unit(),
            availability = availabilityOverride ?: computeAvailability(),
            monitoringEnabled = store.isMonitoringEnabled(),
            monitoringPausedReason = pausedReason,
            scanning = scanning,
            scanRemainingSec = if (scanning) remainingSec else 0,
            rawBleDeviceCount = rawBleDeviceCount,
            lastScanError = lastScanError,
            lastScanCompletedEmpty = lastScanCompletedEmpty,
            wheels = store.wheelMap(),
            discovered = store.discoveredList(),
            diagnosticsEnabled = diagnosticsEnabled,
            diagnosticDevices = diff.devices(),
            tireTestPhase = tireTestPhase,
            capturePath = capturePath,
            scanCompleted = scanCompleted,
        )
    }
}

private class AndroidTpmsHardwareBridge(
    private val appContext: Context,
) : TpmsHardwareBridge {

    override val sdkInt: Int get() = Build.VERSION.SDK_INT

    @Volatile private var activeScanner: BluetoothLeScanner? = null
    @Volatile private var activeCallback: ScanCallback? = null
    @Volatile private var systemReceiver: BroadcastReceiver? = null

    private fun bluetoothAdapter(): BluetoothAdapter? =
        runCatching { appContext.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()

    override fun hasBleFeature(): Boolean =
        appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    override fun hasAdapter(): Boolean = bluetoothAdapter() != null

    override fun hasScanPermission(): Boolean =
        requiredTpmsPermissions(sdkInt).all { perm ->
            ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
        }

    override fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    override fun isLocationEnabled(): Boolean {
        val lm = appContext.getSystemService(LocationManager::class.java) ?: return false
        return runCatching { LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(false)
    }

    override fun isBluetoothEnabled(): Boolean =
        runCatching { bluetoothAdapter()?.isEnabled == true }.getOrDefault(false)

    override fun hasLeScanner(): Boolean =
        runCatching { bluetoothAdapter()?.bluetoothLeScanner != null }.getOrDefault(false)

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    override fun requestBackgroundBluetoothEnable(): Boolean {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) return false
        val adapter = bluetoothAdapter() ?: return false
        return runCatching { adapter.enable() }.getOrDefault(false)
    }

    override fun registerOneShotBluetoothStateListener(onStateChanged: (Int) -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    onStateChanged(state)
                }
            }
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED,
            )
            true
        }.getOrDefault(false)
        val unregistered = AtomicBoolean(!registered)
        return {
            if (unregistered.compareAndSet(false, true)) {
                try {
                    appContext.unregisterReceiver(receiver)
                } catch (_: Throwable) {
                }
            }
        }
    }

    override fun registerSystemStateListeners(
        onBluetoothStateChanged: (Int) -> Unit,
        onLocationProvidersChanged: () -> Unit,
        onScreenOff: () -> Unit,
        onScreenOn: () -> Unit,
    ): Boolean {
        if (systemReceiver != null) return true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                        onBluetoothStateChanged(btState)
                    }
                    LocationManager.PROVIDERS_CHANGED_ACTION -> onLocationProvidersChanged()
                    Intent.ACTION_SCREEN_OFF -> onScreenOff()
                    Intent.ACTION_SCREEN_ON -> onScreenOn()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val ok = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
            true
        }.getOrDefault(false)
        if (ok) systemReceiver = receiver
        return ok
    }

    override fun unregisterSystemStateListeners() {
        val receiver = systemReceiver ?: return
        systemReceiver = null
        try {
            appContext.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
    }

    @SuppressLint("MissingPermission")
    override fun startBleScan(
        scanMode: Int,
        filterPlan: TpmsFilterPlan,
        listener: TpmsScanListener,
    ): TpmsScanStartResult {
        stopBleScan()
        val adapter = bluetoothAdapter() ?: return TpmsScanStartResult.ScannerUnavailable
        val enabled = runCatching { adapter.isEnabled }.getOrDefault(false)
        if (!enabled) return TpmsScanStartResult.BluetoothOff

        val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
            ?: return TpmsScanStartResult.ScannerUnavailable

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                result.toRawAdvertisement("single:$callbackType")?.let(listener::onAdvertisement)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { it.toRawAdvertisement("batch")?.let(listener::onAdvertisement) }
            }

            override fun onScanFailed(errorCode: Int) {
                listener.onScanFailed(errorCode)
            }
        }

        val filters: List<ScanFilter>? = when (filterPlan) {
            TpmsFilterPlan.Unfiltered -> null
            is TpmsFilterPlan.BoundMacs -> filterPlan.macAddresses.map { mac ->
                ScanFilter.Builder().setDeviceAddress(mac).build()
            }
            is TpmsFilterPlan.ServiceUuids -> filterPlan.uuids.map { uuid ->
                ScanFilter.Builder().setServiceUuid(ParcelUuid(uuid)).build()
            }
            is TpmsFilterPlan.VerifiedProtocols -> filterPlan.bindings.flatMap(::scanFiltersFor)
        }
        if (filters != null && filters.isEmpty()) return TpmsScanStartResult.ScannerUnavailable
        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .build()

        return try {
            scanner.startScan(filters, settings, callback)
            activeScanner = scanner
            activeCallback = callback
            TpmsScanStartResult.Started
        } catch (t: Throwable) {
            TpmsScanStartResult.Exception(t.javaClass.simpleName, t.message)
        }
    }

    private fun scanFiltersFor(binding: WheelReading): List<ScanFilter> {
        fun manufacturer(id: Int, vararg prefix: Int): ScanFilter.Builder =
            ScanFilter.Builder().setManufacturerData(id, prefix.map { it.toByte() }.toByteArray())
        fun uuid(id: String) = ParcelUuid(UUID.fromString("0000$id-0000-1000-8000-00805F9B34FB"))
        fun service(id: String) = ScanFilter.Builder().setServiceUuid(uuid(id)).build()
        fun withMac(builder: ScanFilter.Builder): List<ScanFilter> {
            val mac = binding.macAddress?.takeIf { it.isValidBleMac() } ?: return emptyList()
            return listOf(builder.setDeviceAddress(mac).build())
        }
        return when (binding.protocol) {
            TPMS_PROTO_TPMSII -> {
                val id = binding.nativeFullId ?: return emptyList()
                if (id.length != 12) return emptyList()
                val prefix = id.chunked(2).map { it.toIntOrNull(16) ?: return emptyList() }.toIntArray()
                listOf(manufacturer(0x0100, *prefix).build())
            }
            TPMS_PROTO_TMAS_AILINK -> listOf(service("FBB0"), service("FBC0"))
            "WODHMIEY" -> listOf(service("FBB0"))
            "BR", "KY" -> listOf(service("27A5"))
            "Bekubee" -> listOf(service("A827"))
            "DJTPMS" -> listOf(service("FFE0"))
            "Michelin" -> withMac(manufacturer(0x0828, 1))
            "Tesla/Autel" -> withMac(manufacturer(0x022B, 1))
            "BTHome v2" -> withMac(ScanFilter.Builder().setServiceData(uuid("FCD2"),
                byteArrayOf(0x40), byteArrayOf(0xFB.toByte())))
            "FOBO" -> withMac(manufacturer(0x0127)) + listOf("012A", "0126").flatMap {
                withMac(ScanFilter.Builder().setServiceData(uuid(it), byteArrayOf()))
            }
            else -> emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopBleScan() {
        val scanner = activeScanner
        val callback = activeCallback
        activeScanner = null
        activeCallback = null
        if (scanner != null && callback != null) {
            try {
                if (bluetoothAdapter()?.isEnabled == true) {
                    scanner.stopScan(callback)
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** Strictly read-only USB metadata snapshot (NEVER calls openDevice/claimInterface/requestPermission). */
    override fun readUsbDevicesMetadata(): List<UsbDeviceMeta> {
        val usbManager = appContext.getSystemService(UsbManager::class.java) ?: return emptyList()
        return runCatching {
            usbManager.deviceList.values.map { dev ->
                UsbDeviceMeta(
                    vendorId = dev.vendorId,
                    productId = dev.productId,
                    deviceClass = dev.deviceClass,
                    productName = runCatching { dev.productName }.getOrNull(),
                    manufacturerName = runCatching { dev.manufacturerName }.getOrNull(),
                )
            }
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    private fun ScanResult.toRawAdvertisement(source: String): RawBleAdvertisement? {
        val mac = device?.address ?: return null
        val record = scanRecord
        val uuids = record?.serviceUuids?.map { it.uuid }.orEmpty()
        val msdEntries = buildList {
            val msd = record?.manufacturerSpecificData
            if (msd != null) {
                for (i in 0 until msd.size()) {
                    val bytes = msd.valueAt(i) ?: continue
                    add(msd.keyAt(i) to bytes)
                }
            }
        }
        val sdEntries = record?.serviceData?.entries?.mapNotNull { (parcelUuid, bytes) ->
            val uuid = parcelUuid?.uuid ?: return@mapNotNull null
            val payload = bytes ?: return@mapNotNull null
            uuid to payload
        }.orEmpty()
        return RawBleAdvertisement(
            macAddress = mac,
            rssi = rssi,
            deviceName = record?.deviceName,
            serviceUuids = uuids,
            manufacturerData = msdEntries,
            serviceData = sdEntries,
            rawBytes = record?.bytes,
            cachedName = runCatching { device?.name }.getOrNull(),
            timestampNanos = timestampNanos,
            receivedAtMs = System.currentTimeMillis(),
            callbackSource = source,
            primaryPhy = primaryPhy.takeIf { it != 0 },
            secondaryPhy = secondaryPhy.takeIf { it != 0 },
            sid = advertisingSid.takeUnless { it == ScanResult.SID_NOT_PRESENT },
            connectable = isConnectable,
            dataStatus = dataStatus,
            txPower = txPower.takeUnless { it == ScanResult.TX_POWER_NOT_PRESENT },
        )
    }
}

private class DataStoreTpmsPersistence(
    appContext: Context,
) : TpmsPersistence {
    private val dataStore = appContext.activityCenterDataStore

    override suspend fun load(): PersistedTpmsData {
        val prefs = dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()
        val savedUnit = TpmsPressureUnit.entries.firstOrNull { it.name == prefs[KEY_UNIT] } ?: TpmsPressureUnit.BAR
        val savedMonitoring = prefs[KEY_MONITORING_ENABLED] ?: false
        val bindings = mapOf(
            WheelPosition.FL to prefs[KEY_ID_FL],
            WheelPosition.FR to prefs[KEY_ID_FR],
            WheelPosition.RL to prefs[KEY_ID_RL],
            WheelPosition.RR to prefs[KEY_ID_RR],
        )
        val cached = prefs[KEY_CACHE_JSON].decodeTpmsCache()
        return PersistedTpmsData(
            unit = savedUnit,
            monitoringEnabled = savedMonitoring,
            bindings = bindings,
            cachedReadings = cached,
            bthomeProfiles = runCatching {
                val profiles = JSONObject(prefs[KEY_BTHOME_PROFILES] ?: "{}")
                profiles.keys().asSequence().mapNotNull { id ->
                    PressureReference.entries.firstOrNull { it.name == profiles.optString(id) }?.let { id to it }
                }.toMap()
            }.getOrDefault(emptyMap()),
            passiveProfiles = runCatching {
                val profiles = JSONObject(prefs[KEY_PASSIVE_PROFILES] ?: "{}")
                profiles.keys().asSequence().associateWith { profiles.getString(it) }
            }.getOrDefault(emptyMap()),
        )
    }

    override suspend fun saveMonitoringEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_MONITORING_ENABLED] = enabled }
    }

    override suspend fun saveUnit(unit: TpmsPressureUnit) {
        dataStore.edit { it[KEY_UNIT] = unit.name }
    }

    override suspend fun savePassiveProfiles(profiles: Map<String, String>) {
        dataStore.edit { it[KEY_PASSIVE_PROFILES] = JSONObject(profiles).toString() }
    }

    override suspend fun saveBthomeProfiles(profiles: Map<String, PressureReference>) {
        dataStore.edit { it[KEY_BTHOME_PROFILES] = JSONObject(profiles.mapValues { entry -> entry.value.name }).toString() }
    }

    override suspend fun saveCache(encodedJson: String) {
        dataStore.edit { it[KEY_CACHE_JSON] = encodedJson }
    }

    override suspend fun saveBindingsAndCache(bindings: Map<WheelPosition, String?>, encodedJson: String) {
        dataStore.edit { prefs ->
            WheelPosition.entries.forEach { pos ->
                val key = keyForWheel(pos)
                val id = bindings[pos]
                if (id.isNullOrBlank()) prefs.remove(key) else prefs[key] = id
            }
            prefs[KEY_CACHE_JSON] = encodedJson
        }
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
        val KEY_BTHOME_PROFILES = stringPreferencesKey("tpms_bthome_profiles")
        val KEY_PASSIVE_PROFILES = stringPreferencesKey("tpms_passive_profiles")
    }
}
