package com.magicpro97.za002launcher.activitycenter

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.IBinder
import android.os.Parcel
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

internal const val MCU_SERVICE_NAME = "mcu_service"
internal const val MCU_DESCRIPTOR = "android.carsource.IMcuManager"

/**
 * Verified from `IMcuManager.Stub` (`ivicar.apk` / ZA002 firmware):
 * TRANSACTION_getBattery = 8 returns `float` volts (`12.0f` live on `za002-1`).
 * NEVER call txn #1 (`setcallback`).
 */
internal const val MCU_TRANSACTION_GET_BATTERY = 8

internal const val BATTERY_12V_MIN_VALID = 6.0f
internal const val BATTERY_12V_MAX_VALID = 18.0f
internal const val THERMAL_MIN_VALID_C = 10.0f
internal const val THERMAL_MAX_VALID_C = 115.0f
internal const val HEALTH_POLL_INTERVAL_MS = 3_000L

enum class Battery12vLevel {
    GOOD,
    NORMAL,
    LOW,
    UNKNOWN,
}

enum class ThermalLevel {
    NORMAL,
    WARM,
    HOT,
    UNKNOWN,
}

@Immutable
data class Battery12vReading(
    val volts: Float? = null,
    val level: Battery12vLevel = Battery12vLevel.UNKNOWN,
    val source: String? = null,
) {
    val formattedVolts: String
        get() = volts?.let { String.format(Locale.US, "%.1f V", it) } ?: "-- V"
}

@Immutable
data class ThermalReading(
    val tempC: Float? = null,
    val level: ThermalLevel = ThermalLevel.UNKNOWN,
    val zoneName: String? = null,
    val androidThermalStatus: Int = PowerManager.THERMAL_STATUS_NONE,
) {
    val formattedTemp: String
        get() = tempC?.let { "${it.toInt()}°C" } ?: when {
            androidThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> "Quá nhiệt"
            androidThermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> "Ấm"
            androidThermalStatus == PowerManager.THERMAL_STATUS_LIGHT -> "Bình thường"
            else -> "--°C"
        }
}

@Immutable
data class VehicleHealthSnapshot(
    val battery12v: Battery12vReading = Battery12vReading(),
    val thermal: ThermalReading = ThermalReading(),
)

/** One raw sysfs thermal zone entry (`type` + raw numeric `temp` string) for pure testing. */
data class ThermalZoneRaw(
    val type: String,
    val rawTemp: String,
)

/** One validated thermal zone reading in °C. */
data class ThermalZoneSample(
    val type: String,
    val tempC: Float,
)

/** Validates a 12V car battery reading; rejects NaN, Inf, and non-12V values (e.g. 3.7–4.2V phone dummy). */
internal fun Float?.validateBattery12v(): Float? {
    if (this == null || !isFinite()) return null
    return if (this in BATTERY_12V_MIN_VALID..BATTERY_12V_MAX_VALID) this else null
}

/** Converts Android `EXTRA_VOLTAGE` (millivolts) to volts only if in valid 12V vehicle range. */
internal fun Int.parseBatteryChangedMillivolts(): Float? {
    if (this <= 0) return null
    return (this / 1_000f).validateBattery12v()
}

/** Classifies 12V battery voltage: `>= 12.6V` green, `11.8..12.59V` normal/amber, `< 11.8V` red. */
internal fun Float?.classifyBattery12v(): Battery12vLevel {
    val v = validateBattery12v() ?: return Battery12vLevel.UNKNOWN
    return when {
        v >= 12.6f -> Battery12vLevel.GOOD
        v >= 11.8f -> Battery12vLevel.NORMAL
        else -> Battery12vLevel.LOW
    }
}

/** Normalizes a raw sysfs thermal value (millidegrees `> 200` -> `/1000f`) and validates `10..115°C`. */
internal fun String.parseThermalTempC(): Float? {
    val raw = trim().toFloatOrNull() ?: return null
    return raw.normalizeThermalTempC()
}

internal fun Float.normalizeThermalTempC(): Float? {
    if (!isFinite()) return null
    val normalized = if (abs(this) > 200f) this / 1_000f else this
    return if (normalized in THERMAL_MIN_VALID_C..THERMAL_MAX_VALID_C) normalized else null
}

/**
 * Selects the best head-unit thermal zone from valid readings, preferring SoC/CPU/board/tsens/pmic
 * zones over unrelated sensors, and falling back to the warmest valid zone if none match.
 */
internal fun List<ThermalZoneRaw>.selectPreferredThermalZone(): ThermalZoneSample? {
    val valid = mapNotNull { raw ->
        val c = raw.rawTemp.parseThermalTempC() ?: return@mapNotNull null
        ThermalZoneSample(type = raw.type.trim(), tempC = c)
    }
    if (valid.isEmpty()) return null
    val priorities = listOf("soc", "cpu", "board", "tsens", "pmic", "ap")
    for (keyword in priorities) {
        val matches = valid.filter { it.type.contains(keyword, ignoreCase = true) }
        if (matches.isNotEmpty()) {
            return matches.maxByOrNull { it.tempC }
        }
    }
    return valid.maxByOrNull { it.tempC }
}

/**
 * Classifies head-unit temperature combining sysfs °C (`< 60°C` green, `60..75°C` orange, `> 75°C` red)
 * with Android 10 `PowerManager.getCurrentThermalStatus()` (`NONE`..`SHUTDOWN`).
 */
internal fun classifyThermalLevel(tempC: Float?, androidThermalStatus: Int): ThermalLevel {
    val tempLevel = when {
        tempC == null -> ThermalLevel.UNKNOWN
        tempC > 75f -> ThermalLevel.HOT
        tempC >= 60f -> ThermalLevel.WARM
        else -> ThermalLevel.NORMAL
    }
    val osLevel = when {
        androidThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.HOT
        androidThermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.WARM
        androidThermalStatus == PowerManager.THERMAL_STATUS_LIGHT ||
            androidThermalStatus == PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NORMAL
        else -> ThermalLevel.UNKNOWN
    }
    return when {
        tempLevel == ThermalLevel.HOT || osLevel == ThermalLevel.HOT -> ThermalLevel.HOT
        tempLevel == ThermalLevel.WARM || osLevel == ThermalLevel.WARM -> ThermalLevel.WARM
        tempLevel == ThermalLevel.NORMAL -> ThermalLevel.NORMAL
        tempC == null && androidThermalStatus >= PowerManager.THERMAL_STATUS_NONE -> osLevel
        else -> ThermalLevel.UNKNOWN
    }
}

/** Reads 12V battery voltage and head-unit temperature on demand (polled ONLY while Activity Center is open). */
interface VehicleHealthRepository {
    suspend fun readSnapshot(): VehicleHealthSnapshot
}

internal class DefaultVehicleHealthRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : VehicleHealthRepository {

    private val appContext = context.applicationContext

    override suspend fun readSnapshot(): VehicleHealthSnapshot = withContext(ioDispatcher) {
        val batteryIntent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        VehicleHealthSnapshot(
            battery12v = readBattery12v(batteryIntent),
            thermal = readThermal(batteryIntent),
        )
    }

    private fun readBattery12v(batteryIntent: Intent?): Battery12vReading {
        val mcuVolts = readMcuBatteryVoltage()
        if (mcuVolts != null) {
            return Battery12vReading(
                volts = mcuVolts,
                level = mcuVolts.classifyBattery12v(),
                source = "MCU",
            )
        }
        val extraMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val fallbackVolts = extraMv.parseBatteryChangedMillivolts()
        return if (fallbackVolts != null) {
            Battery12vReading(
                volts = fallbackVolts,
                level = fallbackVolts.classifyBattery12v(),
                source = "SYS",
            )
        } else {
            Battery12vReading()
        }
    }

    /**
     * Queries `android.carsource.IMcuManager` txn #8 (`getBattery`) via raw `IBinder.transact`.
     * Strict `Parcel.obtain()` / `recycle()` in `finally`; never invokes txn #1 (`setcallback`).
     */
    private fun readMcuBatteryVoltage(): Float? = try {
        val smClass = Class.forName("android.os.ServiceManager")
        val getService = smClass.getMethod("getService", String::class.java)
        val binder = getService.invoke(null, MCU_SERVICE_NAME) as? IBinder ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MCU_DESCRIPTOR)
            val ok = binder.transact(MCU_TRANSACTION_GET_BATTERY, data, reply, 0)
            if (!ok) return null
            reply.readException()
            reply.readFloat().validateBattery12v()
        } finally {
            reply.recycle()
            data.recycle()
        }
    } catch (_: Throwable) {
        null
    }

    private fun readThermal(batteryIntent: Intent?): ThermalReading {
        val androidStatus = runCatching {
            appContext.getSystemService(PowerManager::class.java)?.currentThermalStatus
                ?: PowerManager.THERMAL_STATUS_NONE
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)

        val sysfsZone = readSysfsThermalZones().selectPreferredThermalZone()
        if (sysfsZone != null) {
            return ThermalReading(
                tempC = sysfsZone.tempC,
                level = classifyThermalLevel(sysfsZone.tempC, androidStatus),
                zoneName = sysfsZone.type,
                androidThermalStatus = androidStatus,
            )
        }

        val rawTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val fallbackC = if (rawTenths != Int.MIN_VALUE) {
            (rawTenths / 10f).normalizeThermalTempC()
        } else {
            null
        }
        return ThermalReading(
            tempC = fallbackC,
            level = classifyThermalLevel(fallbackC, androidStatus),
            zoneName = if (fallbackC != null) "battery" else null,
            androidThermalStatus = androidStatus,
        )
    }

    private fun readSysfsThermalZones(): List<ThermalZoneRaw> {
        val thermalDir = File("/sys/class/thermal")
        val entries = runCatching {
            thermalDir.listFiles { file -> file.name.startsWith("thermal_zone") }
        }.getOrNull() ?: return emptyList()

        return entries.mapNotNull { zoneDir ->
            try {
                val typeFile = File(zoneDir, "type")
                val tempFile = File(zoneDir, "temp")
                val tempStr = tempFile.readText().trim()
                if (tempStr.isEmpty()) return@mapNotNull null
                val typeStr = runCatching { typeFile.readText().trim() }.getOrDefault(zoneDir.name)
                ThermalZoneRaw(type = typeStr, rawTemp = tempStr)
            } catch (_: SecurityException) {
                null
            } catch (_: Throwable) {
                null
            }
        }
    }
}
