package com.magicpro97.za002launcher.activitycenter

import androidx.compose.runtime.Immutable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** Advertised BLE Service UUIDs for ElinkThings/TMAS and Sysgration/TPMSII sensors. */
internal val TPMS_SERVICE_UUID_FBB0: UUID = UUID.fromString("0000FBB0-0000-1000-8000-00805F9B34FB")
internal val TPMS_SERVICE_UUID_FBC0: UUID = UUID.fromString("0000FBC0-0000-1000-8000-00805F9B34FB")

internal const val TPMS_COMPANY_TPMSII = 0x0100
internal const val TPMS_COMPANY_ELINK_LE = 0x00AC
internal const val TPMS_COMPANY_GENERIC_AC00 = 0xAC00

internal const val TPMS_PROTO_TMAS_AILINK = "TMAS/AiLink"
internal const val TPMS_PROTO_TPMSII = "TPMSII/BLE"
internal const val TPMS_PROTO_BLE_AC = "BLE-AC"

internal const val TPMS_LOW_PRESSURE_BAR = 1.8f
internal const val TPMS_HIGH_PRESSURE_BAR = 3.2f
internal const val TPMS_HIGH_TEMP_C = 65
internal const val TPMS_LOW_BATTERY_V = 2.4f
internal const val TPMS_LOW_BATTERY_PCT = 20

private const val KPA_TO_PSI = 0.14503774f
private const val PSI_TO_BAR = 0.06894757f

/** Exact 128-bit TEA key words verified from `libtpms-lib.so` (`decrypt_8byte`). */
private const val TEA_KEY_0 = 0x41694C69 // "iLiA"
private const val TEA_KEY_1 = 0x6E6B5450 // "PTkn"
private const val TEA_KEY_2 = 0x4D5322DA
private const val TEA_KEY_3 = 0x1E407215
private const val TEA_DECRYPT_INIT_SUM = -957401312 // 0xC6EF3720
private const val TEA_NEG_DELTA = 0x61C88647 // -0x9E3779B9

enum class WheelPosition(val code: String, val labelVi: String) {
    FL("FL", "Trước trái"),
    FR("FR", "Trước phải"),
    RL("RL", "Sau trái"),
    RR("RR", "Sau phải"),
}

enum class TpmsPressureUnit(val label: String) {
    BAR("Bar"),
    KPA("kPa"),
    PSI("PSI"),
}

/** Sensor status codes matching `Config.DeviceState` + alarm flags from TPMSII / BLE-AC. */
enum class TpmsSensorStatus(val code: Int, val labelVi: String, val isAlert: Boolean) {
    NORMAL(0, "Bình thường", false),
    LEAK(1, "Xì hơi", true),
    INFLATE(2, "Đang bơm", false),
    START(3, "Khởi động", false),
    POWER_ON(4, "Bật nguồn", false),
    WAKE_UP(5, "Hoạt động", false),
    TEMP_ERROR(6, "Quá nhiệt lốp", true),
    BATTERY_ERROR(7, "Pin cảm biến yếu", true),
    UNKNOWN(8, "Không rõ", false),
    SLEEP(9, "Đang ngủ", false),
}

enum class TpmsPacketVariant {
    ELINK_AC00_SUM,
    ELINK_AC00_XOR,
    ELINK_TEA_AC15,
    ELINK_TEA_AC00,
    ELINK_TEA_AD01,
    TPMSII_0100,
    GENERIC_00AC,
    WODHMIEY,
    DJTPMS,
    BR_KY,
    BEKUBEE,
    MICHELIN,
    TESLA,
    FOBO,
    BTHOME,
}

/** Parsed BLE advertisement AD record (`ParseBluetoothAdData` equivalent with strict bounds checks). */
data class BleAdRecord(
    val serviceUuids: List<UUID>,
    val manufacturerEntries: List<Pair<Int, ByteArray>>,
    val localName: String?,
) {
    fun hasFbb0Uuid(): Boolean = serviceUuids.any { it == TPMS_SERVICE_UUID_FBB0 }
    fun hasTpmsServiceUuid(): Boolean =
        serviceUuids.any { it == TPMS_SERVICE_UUID_FBB0 || it == TPMS_SERVICE_UUID_FBC0 }
}

/** One decoded BLE TPMS sensor advertisement packet (zero external library / `.so` dependencies). */
@Immutable
data class TpmsPacket(
    val sensorId: String,
    val macAddress: String,
    val rssi: Int,
    val protocol: String,
    val variant: TpmsPacketVariant,
    val pressureKpa: Float,
    val pressureBar: Float,
    val pressurePsi: Float,
    val temperatureC: Int,
    val batteryVolts: Float? = null,
    val batteryPercent: Int? = null,
    val status: TpmsSensorStatus = TpmsSensorStatus.NORMAL,
    val nativeFullId: String? = null,
    val rawPressure: Double? = null,
    val pressureReference: PressureReference = PressureReference.GAUGE,
)

/** Derives the canonical 6-hex sensor ID from a BLE MAC address (uppercase, colons stripped, last 6 chars). */
internal fun String.tpmsSensorIdFromMac(): String {
    val stripped = replace(":", "").trim().uppercase(Locale.US)
    return if (stripped.length >= 6) stripped.takeLast(6) else stripped
}

/** Matches valid Pingwang/TMAS/TPMSII sensor IDs: 6 hex chars `[0-9A-F]{6}` or 5 chars `[0-1][0-9A-F]{4}`. */
internal fun String.isValidTpmsSensorId(): Boolean {
    val upper = trim().uppercase(Locale.US)
    return when (upper.length) {
        5 -> (upper[0] == '0' || upper[0] == '1') && upper.substring(1).all { it.isHexDigit() }
        6 -> upper.all { it.isHexDigit() }
        else -> false
    }
}

private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'A'..'F'

internal fun Int.toTpmsStatus(): TpmsSensorStatus =
    TpmsSensorStatus.entries.firstOrNull { it.code == this } ?: TpmsSensorStatus.UNKNOWN

/** Formats pressure in the user's selected unit (`2.35` Bar or `34.1` PSI). */
internal fun Float.formatPressure(unit: TpmsPressureUnit): String = when (unit) {
    TpmsPressureUnit.KPA -> String.format(Locale.US, "%.1f", this * 100f)
    TpmsPressureUnit.BAR -> String.format(Locale.US, "%.2f", this)
    TpmsPressureUnit.PSI -> String.format(Locale.US, "%.1f", this / PSI_TO_BAR)
}

/**
 * Parses a raw BLE `scanRecord` byte array into Service UUIDs, Local Name, and all Manufacturer
 * Specific Data (`0xFF`) entries `(companyId, payload)` safely without throwing on truncated frames.
 */
internal fun ByteArray.parseBleAdRecord(): BleAdRecord {
    val uuids = ArrayList<UUID>(2)
    val manufacturers = ArrayList<Pair<Int, ByteArray>>(2)
    var localName: String? = null
    val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    while (buffer.remaining() > 2) {
        val length = buffer.get().toInt() and 0xFF
        if (length == 0) break
        val dataLen = length - 1
        if (dataLen < 0 || buffer.remaining() < length) break
        val type = buffer.get().toInt() and 0xFF
        when (type) {
            0x02, 0x03, 0x14 -> {
                var rem = dataLen
                while (rem >= 2) {
                    val shortId = buffer.short.toInt() and 0xFFFF
                    uuids.add(UUID.fromString(String.format(Locale.US, "%08X-0000-1000-8000-00805F9B34FB", shortId)))
                    rem -= 2
                }
                if (rem > 0) buffer.position(buffer.position() + rem)
            }
            0x04, 0x05 -> {
                var rem = dataLen
                while (rem >= 4) {
                    val intId = buffer.int
                    uuids.add(UUID.fromString(String.format(Locale.US, "%08X-0000-1000-8000-00805F9B34FB", intId)))
                    rem -= 4
                }
                if (rem > 0) buffer.position(buffer.position() + rem)
            }
            0x06, 0x07, 0x15 -> {
                var rem = dataLen
                while (rem >= 16) {
                    val lsb = buffer.long
                    val msb = buffer.long
                    uuids.add(UUID(msb, lsb))
                    rem -= 16
                }
                if (rem > 0) buffer.position(buffer.position() + rem)
            }
            0x08, 0x09 -> {
                val strBytes = ByteArray(dataLen)
                buffer.get(strBytes)
                localName = String(strBytes, Charsets.UTF_8)
            }
            0xFF -> {
                if (dataLen >= 2) {
                    val companyId = buffer.short.toInt() and 0xFFFF
                    val payload = ByteArray(dataLen - 2)
                    buffer.get(payload)
                    manufacturers.add(companyId to payload)
                } else {
                    buffer.position(buffer.position() + dataLen)
                }
            }
            else -> buffer.position(buffer.position() + dataLen)
        }
    }
    return BleAdRecord(
        serviceUuids = uuids,
        manufacturerEntries = manufacturers,
        localName = localName,
    )
}

/**
 * Multi-protocol passive BLE TPMS auto-detector (zero `.so` / zero 3rd-party BLE deps):
 * 1. ElinkThings / AiCare / AiLink / TMAS Safetire (`0xFBB0` & `0xFBC0`, plaintext + TEA-encrypted)
 * 2. Sysgration / TPMSII / DJTPMS / Jansite / TomTop (`0x0100`, 16-byte payload)
 * 3. Generic `0x00AC` / `0xAC00` BLE TPMS (TheengsDecoder / Jansite / BR-TPMS)
 */
internal fun parseTpmsAdvertisement(
    companyId: Int,
    manufacturerData: ByteArray,
    macAddress: String,
    rssi: Int = 0,
    hasFbb0Uuid: Boolean = false,
    hasElinkUuid: Boolean = false,
): TpmsPacket? {
    // Protocol 2: Sysgration / TPMSII (`companyId == 0x0100`, 16-byte payload)
    if (companyId == TPMS_COMPANY_TPMSII) {
        parseTpmsIiPayload(manufacturerData, macAddress, rssi, hasFbb0Uuid)?.let { return it }
    }

    // Protocol 1: ElinkThings / TMAS Safetire (2-byte LE companyId + manufacturerData >= 11 bytes)
    if (manufacturerData.size + 2 >= 11 && (hasElinkUuid || companyId == TPMS_COMPANY_ELINK_LE || !isKnownNonElinkCompany(companyId))) {
        parseElinkThingsPayload(companyId, manufacturerData, macAddress, rssi)?.let { return it }
    }

    // Protocol 3: Generic 0x00AC / 0xAC00 BLE TPMS (when not already matched by ElinkThings checksum/TEA)
    if (companyId == TPMS_COMPANY_ELINK_LE || companyId == TPMS_COMPANY_GENERIC_AC00) {
        parseGenericAcPayload(manufacturerData, macAddress, rssi)?.let { return it }
    }

    return null
}

/** Convenience entry point parsing a raw BLE `scanRecord` byte array across all 3 protocols. */
internal fun ByteArray.decodeTpmsScanRecord(
    macAddress: String,
    rssi: Int = 0,
): TpmsPacket? {
    val ad = parseBleAdRecord()
    val hasFbb0 = ad.hasFbb0Uuid()
    val hasElink = ad.hasTpmsServiceUuid()
    for ((companyId, data) in ad.manufacturerEntries) {
        val decoded = parseTpmsAdvertisement(
            companyId = companyId,
            manufacturerData = data,
            macAddress = macAddress,
            rssi = rssi,
            hasFbb0Uuid = hasFbb0,
            hasElinkUuid = hasElink,
        )
        if (decoded != null) return decoded
    }
    return null
}

private fun isKnownNonElinkCompany(companyId: Int): Boolean =
    companyId == TPMS_COMPANY_TPMSII || companyId == 0x004C || companyId == 0x0006

/**
 * Protocol 1: ElinkThings / AiCare / AiLink / TMAS Safetire BLE (`0xFBB0` & `0xFBC0`).
 * Bit-exact pure-Kotlin port of `libtpms-lib.so` (no native `.so` required).
 */
internal fun parseElinkThingsPayload(
    companyId: Int,
    manufacturerData: ByteArray,
    macAddress: String,
    rssi: Int = 0,
): TpmsPacket? {
    val totalLen = manufacturerData.size + 2
    if (totalLen < 11) return null

    // Reconstruct raw[0..totalLen-1] = [companyId_lo, companyId_hi, ...manufacturerData]
    val b0 = companyId and 0xFF
    val b1 = (companyId ushr 8) and 0xFF
    val sensorId = macAddress.tpmsSensorIdFromMac()
    val upperMac = macAddress.uppercase(Locale.US)

    // Plaintext branch: b0 == 0xAC && b1 == 0x00
    if (b0 == 0xAC && b1 == 0x00) {
        val b2 = manufacturerData[0].toInt() and 0xFF
        val b3 = manufacturerData[1].toInt() and 0xFF
        val b4 = manufacturerData[2].toInt() and 0xFF
        val b5 = manufacturerData[3].toInt() and 0xFF
        val b6 = manufacturerData[4].toInt() and 0xFF
        val b7 = manufacturerData[5].toInt() and 0xFF
        val sumChk = (b2 + b3 + b4 + b5 + b6) and 0xFF
        val xorChk = (b2 xor b3 xor b4 xor b5 xor b6) and 0xFF

        if (b7 == sumChk) {
            val kPa = (b3 * 1.572f) * 2f
            return buildElinkPacket(
                sensorId = sensorId,
                macAddress = upperMac,
                rssi = rssi,
                variant = TpmsPacketVariant.ELINK_AC00_SUM,
                pressureKpa = kPa,
                rawPressure = b3,
                batteryV = b2 * 0.01f + 1.22f,
                tempC = b4 - 55,
                statusCode = manufacturerData[3].toInt(),
            )
        }
        if (b7 == xorChk) {
            val kPa = ((b3 * 1.69f) * 2f + 69.7f - 100f).coerceAtLeast(0f)
            return buildElinkPacket(
                sensorId = sensorId,
                macAddress = upperMac,
                rssi = rssi,
                variant = TpmsPacketVariant.ELINK_AC00_XOR,
                pressureKpa = kPa,
                rawPressure = b3,
                batteryV = b2 * 0.01f + 1.22f,
                tempC = b4 - 55,
                statusCode = manufacturerData[3].toInt(),
            )
        }
    }

    // TEA-encrypted branch on first 8 bytes (v0 = le32(raw, 0), v1 = le32(raw, 4))
    var v0 = b0 or
        (b1 shl 8) or
        ((manufacturerData[0].toInt() and 0xFF) shl 16) or
        ((manufacturerData[1].toInt() and 0xFF) shl 24)
    var v1 = (manufacturerData[2].toInt() and 0xFF) or
        ((manufacturerData[3].toInt() and 0xFF) shl 8) or
        ((manufacturerData[4].toInt() and 0xFF) shl 16) or
        ((manufacturerData[5].toInt() and 0xFF) shl 24)

    var sum = TEA_DECRYPT_INIT_SUM
    repeat(32) {
        v1 -= (((v0 shl 4) + TEA_KEY_2) xor (v0 + sum) xor ((v0 ushr 5) + TEA_KEY_3))
        v0 -= (((v1 shl 4) + TEA_KEY_0) xor (v1 + sum) xor ((v1 ushr 5) + TEA_KEY_1))
        sum += TEA_NEG_DELTA
    }

    val d0 = v0 and 0xFF
    val d1 = (v0 ushr 8) and 0xFF
    val d2 = (v0 ushr 16) and 0xFF
    val d3 = (v0 ushr 24) and 0xFF
    val d4 = v1 and 0xFF
    val d5 = (v1 ushr 8) and 0xFF
    val d6 = (v1 ushr 16) and 0xFF
    val d7 = (v1 ushr 24) and 0xFF

    val xorChk = (d2 xor d3 xor d4 xor d5 xor d6) and 0xFF
    if (d7 != xorChk) return null

    return when {
        d0 == 0xAC && d1 == 0x15 -> buildElinkPacket(
            sensorId = sensorId,
            macAddress = upperMac,
            rssi = rssi,
            variant = TpmsPacketVariant.ELINK_TEA_AC15,
            pressureKpa = d3 * 5.5f,
            rawPressure = d3,
            batteryV = d2 * 0.01f + 1.22f,
            tempC = d4 - 55,
            statusCode = d5.toByte().toInt(),
        )
        d0 == 0xAC && d1 == 0x00 -> buildElinkPacket(
            sensorId = sensorId,
            macAddress = upperMac,
            rssi = rssi,
            variant = TpmsPacketVariant.ELINK_TEA_AC00,
            pressureKpa = ((d3 * 1.69f) * 2f + 69.7f - 100f).coerceAtLeast(0f),
            rawPressure = d3,
            batteryV = d2 * 0.01f + 1.22f,
            tempC = d4 - 55,
            statusCode = d5.toByte().toInt(),
        )
        d0 == 0xAD && d1 == 0x01 -> {
            val rawP = (d3 shl 8) or d4
            val kPa = (rawP - 146).coerceAtLeast(0) / 10.0f
            buildElinkPacket(
                sensorId = sensorId,
                macAddress = upperMac,
                rssi = rssi,
                variant = TpmsPacketVariant.ELINK_TEA_AD01,
                pressureKpa = kPa,
                rawPressure = rawP,
                batteryV = d2 * 0.1f,
                tempC = d5 - 55,
                statusCode = d6.toByte().toInt(),
            )
        }
        else -> null
    }
}

private fun buildElinkPacket(
    sensorId: String,
    macAddress: String,
    rssi: Int,
    variant: TpmsPacketVariant,
    pressureKpa: Float,
    rawPressure: Int,
    batteryV: Float,
    tempC: Int,
    statusCode: Int,
): TpmsPacket? {
    if (!pressureKpa.isFinite() || pressureKpa !in 0f..1500f) return null
    if (tempC !in -40..125) return null
    return TpmsPacket(
        sensorId = sensorId,
        macAddress = macAddress,
        rssi = rssi,
        protocol = TPMS_PROTO_TMAS_AILINK,
        variant = variant,
        pressureKpa = pressureKpa,
        pressureBar = pressureKpa / 100f,
        pressurePsi = pressureKpa * KPA_TO_PSI,
        temperatureC = tempC,
        batteryVolts = batteryV,
        status = statusCode.toTpmsStatus(),
        rawPressure = rawPressure.toDouble(),
    )
}

/**
 * Protocol 2: Sysgration / TPMSII / DJTPMS / Jansite / TomTop (`companyId == 0x0100`, 16 bytes).
 */
internal fun parseTpmsIiPayload(
    bytes: ByteArray,
    macAddress: String,
    rssi: Int = 0,
    hasFbb0Uuid: Boolean = false,
): TpmsPacket? {
    if (bytes.size != 16 && !(hasFbb0Uuid && bytes.size >= 16)) return null
    val rawPa = bytes.readUInt32Le(6)
    val pressureKpa = rawPa / 1000.0f
    if (!pressureKpa.isFinite() || pressureKpa !in 0f..1500f) return null

    val rawTemp = bytes.readInt16Le(10)
    val tempFloat = rawTemp / 100.0f
    if (!tempFloat.isFinite() || tempFloat !in -40f..125f) return null

    val batteryPct = bytes[14].toInt() and 0xFF
    if (batteryPct !in 0..100) return null

    val alarmFlag = bytes[15].toInt() and 0xFF
    val status = if (alarmFlag != 0) TpmsSensorStatus.LEAK else TpmsSensorStatus.NORMAL

    val idB3 = bytes[3].toInt() and 0xFF
    val idB4 = bytes[4].toInt() and 0xFF
    val idB5 = bytes[5].toInt() and 0xFF
    val sensorId = if (idB3 != 0 || idB4 != 0 || idB5 != 0) {
        String.format(Locale.US, "%02X%02X%02X", idB3, idB4, idB5)
    } else {
        macAddress.tpmsSensorIdFromMac()
    }

    return TpmsPacket(
        sensorId = sensorId,
        macAddress = macAddress.uppercase(Locale.US),
        rssi = rssi,
        protocol = TPMS_PROTO_TPMSII,
        variant = TpmsPacketVariant.TPMSII_0100,
        pressureKpa = pressureKpa,
        pressureBar = pressureKpa / 100f,
        pressurePsi = pressureKpa * KPA_TO_PSI,
        temperatureC = tempFloat.roundToInt(),
        batteryPercent = batteryPct,
        status = status,
    )
}

/**
 * Protocol 3: Generic `0x00AC` / `0xAC00` BLE TPMS (TheengsDecoder / Jansite / BR-TPMS variant).
 */
internal fun parseGenericAcPayload(
    bytes: ByteArray,
    macAddress: String,
    rssi: Int = 0,
): TpmsPacket? {
    if (bytes.size < 6) return null
    val rawP = ((bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)) ushr 3
    val pressureKpa = rawP * 0.1f
    if (!pressureKpa.isFinite() || pressureKpa !in 10f..1200f) return null

    val tempC = bytes[2].toInt() // signed int8 °C
    if (tempC !in -40..125) return null

    val batteryPct = bytes[3].toInt() and 0xFF
    if (batteryPct !in 0..100) return null

    val alarmFlag = bytes[4].toInt() and 0xFF
    val status = if (alarmFlag != 0) TpmsSensorStatus.LEAK else TpmsSensorStatus.NORMAL

    return TpmsPacket(
        sensorId = macAddress.tpmsSensorIdFromMac(),
        macAddress = macAddress.uppercase(Locale.US),
        rssi = rssi,
        protocol = TPMS_PROTO_BLE_AC,
        variant = TpmsPacketVariant.GENERIC_00AC,
        pressureKpa = pressureKpa,
        pressureBar = pressureKpa / 100f,
        pressurePsi = pressureKpa * KPA_TO_PSI,
        temperatureC = tempC,
        batteryPercent = batteryPct,
        status = status,
    )
}

private fun ByteArray.readUInt32Le(offset: Int): Long =
    (this[offset].toLong() and 0xFFL) or
        ((this[offset + 1].toLong() and 0xFFL) shl 8) or
        ((this[offset + 2].toLong() and 0xFFL) shl 16) or
        ((this[offset + 3].toLong() and 0xFFL) shl 24)

private fun ByteArray.readInt16Le(offset: Int): Int {
    val raw = (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)
    return raw.toShort().toInt()
}

private const val BT_BASE_UUID_SUFFIX = "-0000-1000-8000-00805F9B34FB"
private val HEX_CHARS = "0123456789ABCDEF".toCharArray()

/** Formats a byte array into compact uppercase hex for diagnostic `AppLog` lines (pure-JVM). */
internal fun ByteArray.toCompactHex(maxBytes: Int = 32): String {
    if (isEmpty()) return ""
    val limit = size.coerceAtMost(maxBytes.coerceAtLeast(0))
    val sb = StringBuilder(limit * 2 + 8)
    for (i in 0 until limit) {
        val v = this[i].toInt() and 0xFF
        sb.append(HEX_CHARS[v ushr 4])
        sb.append(HEX_CHARS[v and 0x0F])
    }
    if (size > limit) {
        sb.append("..(+").append(size - limit).append(')')
    }
    return sb.toString()
}

/** Shortens standard 16-bit Bluetooth SIG UUIDs (`0000XXXX-0000-1000-8000-00805F9B34FB`) to `XXXX`. */
internal fun UUID.toShortBleUuidString(): String {
    val upper = toString().uppercase(Locale.US)
    return if (upper.startsWith("0000") && upper.endsWith(BT_BASE_UUID_SUFFIX)) {
        upper.substring(4, 8)
    } else {
        upper
    }
}

/** Formats advertised BLE Service UUIDs for compact `AppLog` diagnostics. */
internal fun formatServiceUuidsForLog(uuids: List<UUID>): String {
    if (uuids.isEmpty()) return "none"
    return uuids.joinToString(",") { it.toShortBleUuidString() }
}

/** Formats BLE Manufacturer Specific Data entries as `<companyIdHex>:<payloadHex>` for `AppLog`. */
internal fun formatManufacturerDataForLog(
    entries: List<Pair<Int, ByteArray>>,
    maxEntries: Int = 4,
    maxBytesPerEntry: Int = 24,
): String {
    if (entries.isEmpty()) return "none"
    return entries.take(maxEntries).joinToString(";") { (companyId, payload) ->
        String.format(Locale.US, "%04X:%s", companyId and 0xFFFF, payload.toCompactHex(maxBytesPerEntry))
    }
}

/** Formats BLE Service Data entries as `<uuid>:<payloadHex>` for `AppLog`. */
internal fun formatServiceDataForLog(
    entries: List<Pair<UUID, ByteArray>>,
    maxEntries: Int = 4,
    maxBytesPerEntry: Int = 24,
): String {
    if (entries.isEmpty()) return "none"
    return entries.take(maxEntries).joinToString(";") { (uuid, payload) ->
        "${uuid.toShortBleUuidString()}:${payload.toCompactHex(maxBytesPerEntry)}"
    }
}

/** Maps Android `ScanCallback.SCAN_FAILED_*` codes to stable human-readable constant names. */
internal fun formatTpmsScanError(errorCode: Int): String = when (errorCode) {
    1 -> "SCAN_FAILED_ALREADY_STARTED"
    2 -> "SCAN_FAILED_APPLICATION_REGISTRATION_FAILED"
    3 -> "SCAN_FAILED_INTERNAL_ERROR"
    4 -> "SCAN_FAILED_FEATURE_UNSUPPORTED"
    5 -> "SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES"
    6 -> "SCAN_FAILED_SCANNING_TOO_FREQUENTLY"
    else -> "SCAN_FAILED_UNKNOWN($errorCode)"
}
