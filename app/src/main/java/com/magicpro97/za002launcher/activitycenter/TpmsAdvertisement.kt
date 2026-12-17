package com.magicpro97.za002launcher.activitycenter

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

internal class RawBleAdvertisement(
    val macAddress: String,
    val rssi: Int,
    val deviceName: String?,
    serviceUuids: List<UUID>,
    manufacturerData: List<Pair<Int, ByteArray>>,
    serviceData: List<Pair<UUID, ByteArray>>,
    rawBytes: ByteArray?,
    val cachedName: String? = null,
    val timestampNanos: Long? = null,
    val receivedAtMs: Long? = null,
    val sessionStartInstantMs: Long? = null,
    val callbackSource: String? = null,
    val primaryPhy: Int? = null,
    val secondaryPhy: Int? = null,
    val sid: Int? = null,
    val connectable: Boolean? = null,
    val dataStatus: Int? = null,
    val txPower: Int? = null,
    truncatedCompanyIds: Set<Int> = emptySet(),
) {
    val serviceUuids: List<UUID> = java.util.Collections.unmodifiableList(serviceUuids.toList())
    val truncatedCompanyIds: Set<Int> = java.util.Collections.unmodifiableSet(truncatedCompanyIds.toSet())
    private val msd = manufacturerData.map { (id, bytes) -> id to bytes.copyOf() }
    private val sd = serviceData.map { (id, bytes) -> id to bytes.copyOf() }
    private val raw = rawBytes?.copyOf()

    val manufacturerData get() = msd.map { (id, bytes) -> id to bytes.copyOf() }
    val serviceData get() = sd.map { (id, bytes) -> id to bytes.copyOf() }
    val rawBytes get() = raw?.copyOf()
}

internal enum class AdSource { RAW_TLV, ANDROID_FALLBACK }

internal data class AdStructure(
    val offset: Int?,
    val type: Int?,
    val len: Int?,
    val companyId: Int? = null,
    val uuid: UUID? = null,
    val uuids: List<UUID> = emptyList(),
    val payload: ByteArray,
    val truncated: Boolean = false,
    val malformed: Boolean = false,
    val source: AdSource = AdSource.RAW_TLV,
    val payloadOffset: Int? = null,
)

private fun bluetoothUuid(value: Long): UUID =
    UUID((value shl 32) or 0x1000L, 0x800000805F9B34FBuL.toLong())

private fun ByteArray.readUuid(offset: Int, width: Int): UUID = when (width) {
    2 -> bluetoothUuid(le16(offset).toLong())
    4 -> bluetoothUuid(le32(offset).toLong() and 0xFFFFFFFFL)
    else -> {
        val buffer = ByteBuffer.wrap(this, offset, width).order(ByteOrder.LITTLE_ENDIAN)
        val low = buffer.long
        UUID(buffer.long, low)
    }
}

internal fun walkAdStructures(raw: ByteArray): List<AdStructure> = buildList {
    var offset = 0
    while (offset < raw.size) {
        val length = raw.u8(offset)
        if (length == 0) break
        val end = offset + 1 + minOf(length, raw.size - offset - 1)
        val type = raw.getOrNull(offset + 1)?.toInt()?.and(255)
        val start = minOf(end, offset + 2)
        val size = end - start
        val keyWidth = when (type) {
            0xFF, 0x16 -> 2
            0x20 -> 4
            0x21 -> 16
            else -> 0
        }
        val uuidWidth = when (type) {
            0x02, 0x03, 0x14 -> 2
            0x04, 0x05, 0x1F -> 4
            0x06, 0x07, 0x15 -> 16
            else -> 0
        }
        val keyPresent = keyWidth != 0 && size >= keyWidth
        val payloadStart = if (keyPresent) start + keyWidth else start
        add(
            AdStructure(
                offset = offset, type = type, len = length,
                companyId = if (type == 0xFF && keyPresent) raw.le16(start) else null,
                uuid = if (type != 0xFF && keyPresent) raw.readUuid(start, keyWidth) else null,
                uuids = if (uuidWidth == 0) emptyList() else
                    List(size / uuidWidth) { raw.readUuid(start + it * uuidWidth, uuidWidth) },
                payload = raw.copyOfRange(payloadStart, end),
                truncated = end - offset - 1 != length,
                malformed = type == null || size < keyWidth || (uuidWidth != 0 && size % uuidWidth != 0),
                payloadOffset = payloadStart,
            ),
        )
        offset = end
    }
}

internal fun RawBleAdvertisement.adStructures(): List<AdStructure> =
    rawBytes?.let(::walkAdStructures) ?: buildList {
        manufacturerData.forEach { (id, bytes) ->
            add(AdStructure(null, 0xFF, null, companyId = id, payload = bytes,
                truncated = id in truncatedCompanyIds, source = AdSource.ANDROID_FALLBACK))
        }
        serviceData.forEach { (uuid, bytes) ->
            add(AdStructure(null, null, null, uuid = uuid, payload = bytes, source = AdSource.ANDROID_FALLBACK))
        }
    }

enum class PressureReference { GAUGE, ABSOLUTE_CONVERTED }

internal sealed interface TpmsClassification {
    data class VerifiedReading(
        val packet: TpmsPacket,
        val nativeFullId: String,
        val rawPressure: Double,
        val pressureReference: PressureReference,
        val temperatureC: Double,
    ) : TpmsClassification {
        val protocolId: String get() = packet.protocol
        val sensorId: String get() = nativeFullId
        val legacyShortId: String get() = packet.sensorId
        val pressureKpa: Float get() = packet.pressureKpa
        val batteryPercent: Int? get() = packet.batteryPercent
        val batteryVolts: Float? get() = packet.batteryVolts
        val status: TpmsSensorStatus get() = packet.status
        val alarm: Boolean get() = status.isAlert
    }

    data class DiagnosticCandidate(val family: String, val reason: String, val knownSensorId: String? = null) :
        TpmsClassification

    data class KnownBackground(val family: String) : TpmsClassification
    data object Unknown : TpmsClassification
}

internal data class TpmsEnrollments(
    val elinkIds: Set<String> = emptySet(),
    val teslaIds: Set<String> = emptySet(),
    val foboIds: Set<String> = emptySet(),
    val bthomeProfiles: Map<String, PressureReference> = emptyMap(),
)

private val typeAUuids = setOf(0xABB0L, 0xAAB0L, 0xADB0L, 0xDFB0L, 0xACB0L, 0xAEB0L, 0xFA00L)
    .map(::bluetoothUuid).toSet()

internal fun classifyTpmsAdvertisement(
    ad: RawBleAdvertisement,
    enrollments: TpmsEnrollments = TpmsEnrollments(),
    structures: List<AdStructure> = ad.adStructures(),
): TpmsClassification {
    val raw = structures.firstOrNull()?.source == AdSource.RAW_TLV || ad.rawBytes != null
    val valid = structures.filter { !it.malformed && !it.truncated }
    val uuids = if (raw) valid.filter { it.type in 0x02..0x07 }.flatMap { it.uuids }.toSet()
        else ad.serviceUuids.toSet()
    val names = if (raw) valid.filter { it.type == 8 || it.type == 9 }
        .map { it.payload.toString(Charsets.UTF_8) }.toSet() else setOfNotNull(ad.deviceName)
    val identity = ad.macAddress.replace(":", "").uppercase(Locale.US)
    val matches = mutableListOf<TpmsClassification.VerifiedReading>()
    val candidates = linkedSetOf<TpmsClassification.DiagnosticCandidate>()
    val background = linkedSetOf<String>()

    fun candidate(family: String, reason: String, knownId: String? = null) {
        candidates += TpmsClassification.DiagnosticCandidate(family, reason, knownId)
    }

    fun reading(
        protocol: String, variant: TpmsPacketVariant, rawPressure: Double, pressure: Double,
        temperature: Double, volts: Double? = null, percent: Int? = null,
        native: String = identity, legacy: String = native.takeLast(6),
        reference: PressureReference = PressureReference.GAUGE,
        status: TpmsSensorStatus = TpmsSensorStatus.UNKNOWN,
    ) {
        if (rawPressure < 0 || pressure !in 0.0..600.0 || temperature !in -40.0..120.0 ||
            (volts != null && volts !in 1.5..4.3) || (percent != null && percent !in 0..100) ||
            native.isEmpty() || native.all { it == '0' } || native.all { it == 'F' }
        ) {
            candidate(protocol, "Chỉ số hoặc ID ngoài phạm vi")
            return
        }
        val kpa = pressure.toFloat()
        matches += TpmsClassification.VerifiedReading(
            TpmsPacket(legacy, ad.macAddress, ad.rssi, protocol, variant, kpa, kpa / 100,
                kpa / 6.894757f, temperature.roundToInt(), volts?.toFloat(), percent, status, native,
                rawPressure, reference),
            native, rawPressure, reference, temperature,
        )
    }

    for (field in structures) {
        val id = field.companyId
        val p = field.payload
        if (id in setOf(0x004C, 0x0075, 0x0006)) {
            if (id == 0x004C && p.size >= 2 && p.u8(0) == 2 && p.u8(1) == 0x15) {
                candidate("iBeacon", "Apple 004C:0215")
            } else {
                background += when (id) {
                    0x004C -> "Apple"
                    0x0075 -> "Samsung"
                    else -> "Microsoft"
                }
            }
            continue
        }
        if (field.truncated || field.malformed) continue

        if (id == 0x0100 || (id != null && uuids.any(typeAUuids::contains) && p.size == 16)) {
            val fullId = p.take(6).toByteArray().hex()
            val identityMatches = fullId == identity || (id == 0x0100 && fullId.startsWith("80EACA"))
            if (p.size == 16 && identityMatches && p.u8(15) in 0..1) {
                val rawPressure = p.le32(6).toDouble()
                reading(TPMS_PROTO_TPMSII, TpmsPacketVariant.TPMSII_0100, rawPressure, rawPressure / 1000,
                    p.le32(10) / 100.0, percent = p.u8(14), native = fullId,
                    status = p.u8(15).toTpmsStatus())
            } else candidate("TPMSII", "Sai độ dài, ID hoặc cờ báo động")
        }
        if (id == 0x00AC && TPMS_SERVICE_UUID_FBB0 in uuids && p.size == 15) {
            val embedded = p.copyOfRange(9, 15).reversedArray().hex()
            if (p.u8(6) in 0..1 && embedded == identity && p.u8(3) in 0..2) {
                val value = p.u8(1) + 256 * p.u8(6)
                reading("WODHMIEY", TpmsPacketVariant.WODHMIEY, value.toDouble(), value * 3.144,
                    p.u8(2) - 55.0, volts = p.u8(0) * .01 + 1.22, native = embedded,
                    status = p.u8(3).toTpmsStatus())
            } else candidate("WODHMIEY", "Sai ID hoặc cờ trạng thái")
        } else if (id != null && p.size == 9 &&
            (TPMS_SERVICE_UUID_FBB0 in uuids || TPMS_SERVICE_UUID_FBC0 in uuids || identity in enrollments.elinkIds)
        ) {
            val values = if (id == 0x00AC) (0..4).map(p::u8) else emptyList()
            val ambiguous = values.isNotEmpty() && (values.sum() and 255) == p.u8(5) &&
                values.fold(0, Int::xor) == p.u8(5)
            if (ambiguous) {
                candidate(TPMS_PROTO_TMAS_AILINK, "SUM và XOR cùng khớp")
            } else {
                parseElinkThingsPayload(id, p, ad.macAddress, ad.rssi)?.let {
                    reading(it.protocol, it.variant, it.rawPressure ?: it.pressureKpa.toDouble(), it.pressureKpa.toDouble(),
                        it.temperatureC.toDouble(), volts = it.batteryVolts?.toDouble(), status = it.status,
                        reference = it.pressureReference)
                }
            }
        }

        if (id != null && bluetoothUuid(0xFFE0) in uuids && "DJTPMS" in names) {
            val wire = byteArrayOf(id.toByte(), (id shr 8).toByte()) + p
            if (wire.size == 14 && wire.copyOfRange(8, 14).hex() == identity &&
                djtpmsCrc(wire) == wire.u8(7)) {
                val absolute = wire.be16(4).toDouble()
                reading("DJTPMS", TpmsPacketVariant.DJTPMS, absolute, (absolute - 101).coerceAtLeast(0.0),
                    wire[3].toDouble(), volts = wire.u8(2) / 10.0, reference = PressureReference.ABSOLUTE_CONVERTED)
            } else candidate("DJTPMS", "Sai độ dài, CRC hoặc MAC")
        }

        val brNames = names.intersect(setOf("BR", "KY"))
        if (id != null && bluetoothUuid(0x27A5) in uuids && brNames.isNotEmpty()) {
            if (p.size == 5 && brNames.size == 1) {
                val name = brNames.single()
                val psi = p.be16(1) / 10.0
                val gauge = (psi - if (name == "BR") 14.5 else 14.6).coerceAtLeast(0.0) * 6.894757
                reading(name, TpmsPacketVariant.BR_KY, psi, gauge, p[0].toDouble(),
                    volts = (id shr 8) / 10.0, native = identity,
                    reference = PressureReference.ABSOLUTE_CONVERTED)
            } else candidate("BR/KY", "Sai độ dài hoặc tên mâu thuẫn")
        }

        if (id != null && bluetoothUuid(0xA827) in uuids && "TPMS" in names) {
            if (p.size == 9) {
                val absolute = p.be16(2).toDouble()
                reading("Bekubee", TpmsPacketVariant.BEKUBEE, absolute, (absolute - 100).coerceAtLeast(0.0),
                    p.u8(1) - 50.0, volts = p.u8(0) * .01 + 1.22, native = p.copyOfRange(4, 7).hex(),
                    reference = PressureReference.ABSOLUTE_CONVERTED)
            } else candidate("Bekubee", "Sai độ dài")
        }

        if (id == 0x0828) {
            val frame = p.getOrNull(1)?.toInt()?.and(255)
            val length = when (frame) {
                2, 6 -> 12
                3, 4, 5 -> 14
                0x0C, 0x0F -> 17
                else -> null
            }
            if (length == null || p.size != length || p.u8(0) != 1) {
                candidate("Michelin", "Sai loại hoặc độ dài gói")
            } else if (frame == 2 || frame == 6) {
                candidate("Michelin", "Gói chỉ có thông tin cảm biến", identity)
            } else {
                val offset = when (frame) { 5 -> 12; 0x0F -> 5; else -> 4 }
                val rawPressure = p.le16(offset).toDouble()
                reading("Michelin", TpmsPacketVariant.MICHELIN, rawPressure, (rawPressure * .1 - 100).coerceAtLeast(0.0),
                    if (frame == 0x0F) p.le16(2).toShort() / 10.0 else p.u8(2) - 60.0,
                    volts = p.u8(if (frame == 0x0F) 4 else 3) / 100.0 + 1,
                    reference = PressureReference.ABSOLUTE_CONVERTED)
            }
        }

        if (id == 0x022B) {
            if (p.hex() == "01FE03") {
                candidate("Tesla/Autel", "Van đang ngủ", identity.takeIf { it in enrollments.teslaIds })
            } else if (p.size == 8 && p.u8(0) == 1 && p.u8(1) == 2 && p.u8(2) == 0x0A &&
                identity in enrollments.teslaIds) {
                val absolute = p.le16(3).toDouble()
                reading("Tesla/Autel", TpmsPacketVariant.TESLA, absolute, (absolute - 100).coerceAtLeast(0.0),
                    p.u8(5) - 50.0, volts = p.le16(6) / 1000.0, reference = PressureReference.ABSOLUTE_CONVERTED)
            } else candidate("Tesla/Autel", "Chưa xác nhận ID hoặc biến thể")
        }

        val isFoboMsd = id == 0x0127
        val isFoboA = field.uuid == bluetoothUuid(0x012A)
        val isFobo6 = field.uuid == bluetoothUuid(0x0126)
        if (isFoboMsd || isFoboA || isFobo6) {
            val voltageCode = p.firstOrNull()?.toInt()?.and(255)
            if (p.size == 4 && voltageCode != null && voltageCode < 128 &&
                voltageCode % 16 <= 9 && voltageCode / 16 <= 9 && identity in enrollments.foboIds) {
                val word = p.be16(2)
                val volts = when {
                    word shr 10 != 0 -> (word shr 10) / 10.0
                    isFoboA -> voltageCode / 16 + (voltageCode % 16) / 10.0
                    isFobo6 -> 2.0 + .02 * voltageCode
                    else -> 0.0
                }
                val pressure = (word and 1023).toDouble()
                reading("FOBO", TpmsPacketVariant.FOBO, pressure, pressure,
                    (p.u8(1) and 127) - if (isFoboMsd) 50.0 else 40.0, volts = volts)
            } else candidate("FOBO", "Sai định dạng hoặc ID chưa xác nhận")
        }

        if (field.uuid == bluetoothUuid(0xFCD2)) {
            val profile = enrollments.bthomeProfiles[identity]
            val values = if (profile == null) null else parseBthomeTireObjects(p)
            if (profile != null && values != null) {
                val absolute = values.pressure
                val pressure = if (profile == PressureReference.GAUGE) absolute else (absolute - 100).coerceAtLeast(0.0)
                reading("BTHome v2", TpmsPacketVariant.BTHOME, absolute, pressure, values.temperature,
                    percent = values.battery, reference = profile)
            } else candidate("BTHome v2", "Thiếu hồ sơ lốp hoặc gói chưa xác thực")
        }

        if (id in setOf(0x1096, 0x10A7)) candidate("PressureTech Gen2", "Biến thể thử nghiệm")
        if (id != null && p.size == 3 && names.any { it.startsWith("AI-") }) candidate("Ai TPMS", "Biến thể thử nghiệm")
        if (id != null && p.size == 9 && bluetoothUuid(0xA828) in uuids) candidate("TC.TPMS", "Biến thể thử nghiệm")
        if (id != null && "NXPTPM" in names) candidate("NXP", "Biến thể thử nghiệm")
    }

    val distinct = matches.distinct()
    return when {
        distinct.size > 1 -> TpmsClassification.DiagnosticCandidate(
            distinct.joinToString { it.packet.protocol }, "Nhiều gói TPMS có số đo hoặc ID mâu thuẫn")
        distinct.size == 1 -> distinct.single()
        candidates.size == 1 -> candidates.single()
        candidates.size > 1 -> TpmsClassification.DiagnosticCandidate(
            candidates.joinToString { it.family }, candidates.joinToString { it.reason })
        background.isNotEmpty() -> TpmsClassification.KnownBackground(background.joinToString())
        else -> TpmsClassification.Unknown
    }
}

private data class BthomeValues(val pressure: Double, val temperature: Double, val battery: Int)

private fun parseBthomeTireObjects(p: ByteArray): BthomeValues? {
    if (p.isEmpty() || p.u8(0) !in setOf(0x40, 0x44)) return null
    var pressure: Double? = null
    var temperature: Double? = null
    var battery: Int? = null
    var offset = 1
    val seen = mutableSetOf<Int>()
    while (offset < p.size) {
        val id = p.u8(offset++)
        if (!seen.add(id)) return null
        val length = when (id) { 0, 1 -> 1; 2 -> 2; 4 -> 3; else -> return null }
        if (length > p.size - offset) return null
        when (id) {
            1 -> battery = p.u8(offset)
            2 -> temperature = p.le16(offset).toShort() / 100.0
            4 -> pressure = (p.le16(offset) or (p.u8(offset + 2) shl 16)) * .001
        }
        offset += length
    }
    return BthomeValues(pressure ?: return null, temperature ?: return null, battery ?: return null)
}

private fun djtpmsCrc(bytes: ByteArray): Int {
    var crc = 0xDF
    for (index in 0..5) {
        crc = crc xor bytes.u8(index)
        repeat(8) { crc = ((crc shl 1) xor if ((crc and 128) != 0) 0x2F else 0) and 255 }
    }
    return crc
}

private fun ByteArray.u8(offset: Int) = this[offset].toInt() and 255
private fun ByteArray.le16(offset: Int) = u8(offset) or (u8(offset + 1) shl 8)
private fun ByteArray.be16(offset: Int) = (u8(offset) shl 8) or u8(offset + 1)
private fun ByteArray.le32(offset: Int) = le16(offset) or (le16(offset + 2) shl 16)
private fun ByteArray.hex() = toCompactHex(size)
