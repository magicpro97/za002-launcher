package com.magicpro97.za002launcher.domain

/**
 * Decoded frame from the VinFast VF3 internal USB-Serial CAN adapter (19200 8N1) used by the
 * vendor TMAS launcher (`TMAS_T500_VF3_ODO_v1_5.apk`).
 *
 * Flat primitive-only data class (automatically stable under Compose Strong Skipping Mode).
 */
data class Vf3CanFrame(
    val speedKmh: Int,
    val gear: String?,
    val parkingBrake: Boolean,
    val doorMask: Int,
    val trunkOpen: Boolean,
    val seatbeltWarn: Boolean,
    val climateFlow: Int?,
    val fanLevel: Int?,
    val acOn: Boolean,
    val ready: Boolean,
    val eco: Boolean,
    val batteryPercent: Int?,
    val rangeKm: Int?,
    val powerPercent: Int?,
    val turnLeft: Boolean,
    val turnRight: Boolean,
    val hazard: Boolean,
    val highBeam: Boolean,
    val lowBeam: Boolean,
    val fogLight: Boolean,
) {
    /** True when any side door bit (`b6 & 0x0F`) is open. */
    val doorOpen: Boolean get() = doorMask != 0

    /** Left side door(s) open (bit 0 = front-left, bit 2 = rear-left). */
    val leftDoorOpen: Boolean get() = (doorMask and 0x05) != 0

    /** Right side door(s) open (bit 1 = front-right, bit 3 = rear-right). */
    val rightDoorOpen: Boolean get() = (doorMask and 0x0A) != 0
}

internal const val VF3_USB_HEADER_BYTES = 3
internal const val VF3_USB_MIN_PAYLOAD = 17
internal const val VF3_USB_MIN_FRAME = VF3_USB_HEADER_BYTES + VF3_USB_MIN_PAYLOAD // 20 bytes

internal val vf3Sync = byteArrayOf(0x2e, 0x03, 0x10)

internal fun ByteArray.hasVf3Checksum(): Boolean =
    (VF3_USB_HEADER_BYTES until VF3_USB_MIN_FRAME).sumOf { this[it].toInt() and 0xff } and 0xff == 0xec

/**
 * Pure, zero-allocation decoder for one VF3 USB-Serial CAN frame (`raw[0 until length]`).
 *
 * Matches `RendererActivity.receive()` + `MainFragment` byte offsets in `TMAS_T500_VF3_ODO_v1_5.apk`:
 * strips the 3-byte frame prefix (`raw[0..2]`) and requires `> 16` payload bytes (`length >= 20`).
 */
internal fun parseVf3CanFrame(raw: ByteArray, length: Int = raw.size): Vf3CanFrame? {
    if (length != VF3_USB_MIN_FRAME || raw.size < length ||
        vf3Sync.indices.any { raw[it] != vf3Sync[it] } || !raw.hasVf3Checksum()
    ) return null
    val off = VF3_USB_HEADER_BYTES
    val b0 = raw[off + 0].toInt() and 0xFF
    val b1 = raw[off + 1].toInt() and 0xFF
    val b2 = raw[off + 2].toInt() and 0xFF
    val b6 = raw[off + 6].toInt() and 0xFF
    val b8 = raw[off + 8].toInt() and 0xFF
    val b9 = raw[off + 9].toInt() and 0xFF
    val b10 = raw[off + 10].toInt() and 0xFF
    val b11 = raw[off + 11].toInt() and 0xFF
    val b12 = raw[off + 12].toInt() and 0xFF
    val b13 = raw[off + 13].toInt() and 0xFF
    val b14 = raw[off + 14].toInt() and 0xFF
    val b15 = raw[off + 15].toInt() and 0xFF

    val gear = when ((b0 ushr 4) and 0x0F) {
        0 -> "P"
        1 -> "R"
        2 -> "N"
        3 -> "D"
        else -> null
    }
    val rawFan = b8 and 0x0F
    val acOn = (b8 and 0x80) != 0
    val climateFlow = b9.takeIf { it in 1..7 }
    // VF3 CAN encodes fan speed as 1..4 (fresh air) or 8..5 (recirculation: 8=lv1 .. 5=lv4),
    // and 0 / 9 when off. Some VF3 BCM states also report rawFan=5 with ac=false and flow=0
    // when the climate panel is switched completely OFF; treat that as OFF as well.
    val fanLevel = when {
        rawFan == 0 || rawFan == 9 -> null
        rawFan in 1..4 -> rawFan
        rawFan == 5 && !acOn && climateFlow == null -> null
        rawFan in 5..8 -> 9 - rawFan
        else -> null
    }
    val rangeTenths = (b14 shl 8) or b13
    val rangeKm = (rangeTenths / 10).takeIf { it in 0..999 }
    val batteryPercent = b11.takeIf { it in 0..100 }
    val driverUnbuckled = (b10 and 1) != 0
    val passengerUnbuckled = (b10 and 2) != 0 && (b10 and 4) != 0

    // Verified from TMAS_T500_VF3_ODO_v1_5.apk MainFragment.updateCAR(speed, phanhtay, gear)
    // (classes10.dex 0x01638e..0x0163c8) and live VF3 driving capture:
    // byte 6 bit 7 (0x80) is ACTIVE-LOW — 0 = parking brake engaged (red P), 1 = released.
    return Vf3CanFrame(
        speedKmh = b2,
        gear = gear,
        parkingBrake = (b6 and 0x80) == 0,
        doorMask = b6 and 0x0F,
        trunkOpen = (b6 and 0x10) != 0,
        seatbeltWarn = driverUnbuckled || passengerUnbuckled,
        climateFlow = climateFlow,
        fanLevel = fanLevel,
        acOn = acOn,
        ready = (b8 and 0x20) != 0,
        eco = (b8 and 0x10) != 0,
        batteryPercent = batteryPercent,
        rangeKm = rangeKm,
        powerPercent = b15.takeIf { it in 0..100 },
        // Verified against TMAS_T500_VF3_ODO_v1_5.apk (classes10.dex):
        // RendererActivity.receive (0x01beac..0x01bf22) + MainFragment.updateLight (0x0165a2..0x01667c):
        // b1 & 0x01 = left turn signal (viewXnTrai, active-high), b1 & 0x02 = right turn signal
        // (viewXnPhai, active-high), b1 & 0x04 = hazard (blinks both), b12 & 0x04 || b1 & 0x08 = high beam.
        turnLeft = (b1 and 1) != 0,
        turnRight = (b1 and 2) != 0,
        hazard = (b1 and 4) != 0,
        highBeam = (b12 and 4) != 0 || (b1 and 8) != 0,
        lowBeam = (b12 and 1) != 0,
        fogLight = (b12 and 2) != 0,
    )
}

/** One bounded candidate. A bad checksum can contain the beginning of the next frame. */
internal class Vf3FrameAssembler {
    private val packet = ByteArray(VF3_USB_MIN_FRAME)
    private var size = 0
    private var lastByteAt = 0L
    var rxBytes = 0L
        private set
    var checksumRejects = 0L
        private set
    var syncRejects = 0L
        private set
    var resets = 0L
        private set
    val hasBufferedBytes get() = size != 0

    fun reset() {
        if (size != 0) resets++
        size = 0
    }

    fun expire(nowMs: Long) {
        if (nowMs - lastByteAt > 250L) reset()
    }

    fun onBytes(data: ByteArray, length: Int, nowMs: Long, onFrame: (ByteArray, Int) -> Unit) {
        expire(nowMs)
        if (length <= 0) return
        val count = minOf(data.size, length)
        rxBytes += count
        lastByteAt = nowMs
        for (i in 0 until count) {
            val byte = data[i]
            if (size < vf3Sync.size && byte != vf3Sync[size]) {
                syncRejects++
                size = 0
                if (byte != vf3Sync[0]) continue
            }
            packet[size++] = byte
            if (size != packet.size) continue
            if (packet.hasVf3Checksum()) {
                onFrame(packet, size)
                size = 0
            } else {
                checksumRejects++
                val start = (1 until size).firstOrNull { offset ->
                    (0 until minOf(size - offset, vf3Sync.size)).all { packet[offset + it] == vf3Sync[it] }
                }
                if (start == null) size = 0
                else {
                    packet.copyInto(packet, endIndex = size, startIndex = start)
                    size -= start
                }
            }
        }
    }
}

internal class Vf3Plausibility {
    private var previous: Vf3CanFrame? = null
    private var stable: Vf3CanFrame? = null
    private var lastAt = 0L
    var rejects = 0L
        private set

    fun reset() {
        previous = null
        stable = null
        lastAt = 0
    }

    fun accept(raw: Vf3CanFrame, now: Long): Vf3CanFrame? {
        val delta = now - lastAt
        val prior = previous?.takeIf { delta in 0..250 }
        val old = stable
        previous = raw
        lastAt = now
        if (old == null && prior == null) return null
        val base = old ?: checkNotNull(prior)
        fun <T> confirmed(value: T, before: T, candidate: T?): T =
            if (value == candidate) value else before
        val speed = raw.speedKmh.takeIf {
            kotlin.math.abs(it - base.speedKmh) <= maxOf(8.0, 0.025 * delta.coerceIn(0, 250)) ||
                (prior != null && kotlin.math.abs(it - prior.speedKmh) <= 3)
        } ?: base.speedKmh
        val accepted = raw.copy(
            speedKmh = speed,
            gear = confirmed(raw.gear, base.gear.takeUnless { old == null }, prior?.gear),
            parkingBrake = confirmed(raw.parkingBrake, base.parkingBrake, prior?.parkingBrake),
            doorMask = confirmed(raw.doorMask, base.doorMask, prior?.doorMask),
            trunkOpen = confirmed(raw.trunkOpen, base.trunkOpen, prior?.trunkOpen),
        )
        if (accepted != raw) rejects++
        stable = accepted
        return accepted
    }
}

internal class ReverseCanLogBudget {
    private var previous: Int? = null
    private var remaining = 25

    fun transition(gear: String?, raw: ByteArray, length: Int): String? {
        if (gear != "R") {
            previous = null
            remaining = 25
            return null
        }
        if (length < 20 || raw.size < 20 || remaining == 0) return null
        val next = raw[VF3_USB_HEADER_BYTES + 3].toInt() and 0xff
        if (next == previous) return null
        val from = previous?.toString(16)?.padStart(2, '0') ?: "--"
        previous = next
        remaining--
        val hex = (0 until 20).joinToString(" ") { "%02X".format(raw[it].toInt() and 0xff) }
        return "usb can R b3=$from->${next.toString(16).padStart(2, '0')} raw=$hex"
    }
}
