package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the VinFast VF3 USB-Serial CAN frame decoder (`TMAS_T500_VF3_ODO_v1_5.apk` wire format). */
class Vf3UsbCanTest {

    private fun frame(vararg payload: Pair<Int, Int>, totalLen: Int = 20): ByteArray {
        val raw = ByteArray(totalLen)
        for ((idx, value) in payload) {
            raw[VF3_USB_HEADER_BYTES + idx] = value.toByte()
        }
        return raw
    }

    @Test
    fun shortFramesAreRejected() {
        assertNull(parseVf3CanFrame(ByteArray(19)))
        assertNull(parseVf3CanFrame(ByteArray(0)))
        assertNull(parseVf3CanFrame(ByteArray(24), length = 19))
    }

    @Test
    fun decodesFullVf3DriveFrameMatchingTmasProtocol() {
        // 171.0 km = 1710 tenths = 0x06AE -> b13 = 0xAE (174), b14 = 0x06 (6)
        val raw = frame(
            0 to (3 shl 4),                   // gear D
            1 to (1 or 8),                    // turnLeft + highBeam
            2 to 54,                          // 54 km/h
            6 to (0x80 or 0x01 or 0x10),      // bit7=1 (parking brake RELEASED while driving) + door + trunk
            8 to (0x80 or 0x20 or 0x10 or 3), // AC + READY + ECO + fan 3
            9 to 2,                           // climateFlow 2
            10 to 1,                          // driver seatbelt unbuckled
            11 to 88,                         // 88% battery
            12 to (1 or 2),                   // lowBeam + fogLight
            13 to 0xAE,                       // range low byte
            14 to 0x06,                       // range high byte -> 1710 / 10 = 171 km
            15 to 72,                         // 72% power draw (>50 = power, <50 = regen)
        )
        val parsed = parseVf3CanFrame(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals("D", parsed.gear)
        assertEquals(54, parsed.speedKmh)
        assertFalse("bit7=1 means parking brake released while driving", parsed.parkingBrake)
        assertEquals(0x01, parsed.doorMask)
        assertTrue(parsed.doorOpen)
        assertTrue(parsed.leftDoorOpen)
        assertFalse(parsed.rightDoorOpen)
        assertTrue(parsed.trunkOpen)
        assertTrue(parsed.seatbeltWarn)
        assertTrue(parsed.acOn)
        assertTrue(parsed.ready)
        assertTrue(parsed.eco)
        assertEquals(3, parsed.fanLevel)
        assertEquals(2, parsed.climateFlow)
        assertEquals(88, parsed.batteryPercent)
        assertEquals(171, parsed.rangeKm)
        assertEquals(72, parsed.powerPercent)
        assertTrue(parsed.turnLeft)
        assertFalse(parsed.turnRight)
        assertTrue(parsed.highBeam)
        assertTrue(parsed.lowBeam)
        assertTrue(parsed.fogLight)
    }

    @Test
    fun decodesAllGearsFanMappingAndSeatbeltLogic() {
        assertEquals("P", parseVf3CanFrame(frame(0 to (0 shl 4)))?.gear)
        assertEquals("R", parseVf3CanFrame(frame(0 to (1 shl 4)))?.gear)
        assertEquals("N", parseVf3CanFrame(frame(0 to (2 shl 4)))?.gear)
        assertEquals("D", parseVf3CanFrame(frame(0 to (3 shl 4)))?.gear)
        assertNull(parseVf3CanFrame(frame(0 to (9 shl 4)))?.gear)

        assertNull(parseVf3CanFrame(frame(8 to 0))?.fanLevel)
        assertNull(parseVf3CanFrame(frame(8 to 9))?.fanLevel)
        // rawFan=5 with AC off and flow=0 is treated as blower OFF; with climate active it maps to lv4.
        assertNull(parseVf3CanFrame(frame(8 to 5, 9 to 0))?.fanLevel)
        assertEquals(4, parseVf3CanFrame(frame(8 to 5, 9 to 2))?.fanLevel)
        assertEquals(4, parseVf3CanFrame(frame(8 to (0x80 or 5), 9 to 0))?.fanLevel)
        assertEquals(1, parseVf3CanFrame(frame(8 to 8))?.fanLevel)

        // Door bitmask distinguishes left vs right vs both doors open.
        val leftOnly = parseVf3CanFrame(frame(6 to 0x01))!!
        assertTrue(leftOnly.leftDoorOpen)
        assertFalse(leftOnly.rightDoorOpen)
        val rightOnly = parseVf3CanFrame(frame(6 to 0x02))!!
        assertFalse(rightOnly.leftDoorOpen)
        assertTrue(rightOnly.rightDoorOpen)
        val both = parseVf3CanFrame(frame(6 to 0x03))!!
        assertTrue(both.leftDoorOpen)
        assertTrue(both.rightDoorOpen)
        val closed = parseVf3CanFrame(frame(6 to 0x00))!!
        assertFalse(closed.doorOpen)
        assertFalse(closed.leftDoorOpen)
        assertFalse(closed.rightDoorOpen)

        // Passenger unbuckled only warns when passenger seat is occupied (bits 1 and 2 both set).
        assertFalse(parseVf3CanFrame(frame(10 to 2))!!.seatbeltWarn)
        assertFalse(parseVf3CanFrame(frame(10 to 4))!!.seatbeltWarn)
        assertTrue(parseVf3CanFrame(frame(10 to (2 or 4)))!!.seatbeltWarn)
    }

    @Test
    fun parkingBrakeBitIsActiveLowMatchingTmasMainFragment() {
        // Real VF3 driving capture: 49 km/h in gear D with b6 bit7=1 -> parking brake OFF.
        val driving = parseVf3CanFrame(frame(0 to (3 shl 4), 2 to 49, 6 to 0x80))!!
        assertEquals(49, driving.speedKmh)
        assertEquals("D", driving.gear)
        assertFalse(driving.parkingBrake)

        // Parked with handbrake pulled: b6 bit7=0 -> parking brake ON.
        val parked = parseVf3CanFrame(frame(0 to (0 shl 4), 2 to 0, 6 to 0x00))!!
        assertEquals(0, parked.speedKmh)
        assertEquals("P", parked.gear)
        assertTrue(parked.parkingBrake)
    }

    @Test
    fun frameAssemblerHandlesSplitChunksAndInterFrameSilenceWithoutOffsetDrift() {
        val assembler = Vf3FrameAssembler()
        val emitted = mutableListOf<Vf3CanFrame>()

        // 24-byte VF3 frame (speed=49, gear=D, battery=79) split into 12 + 8 + 4 USB chunks 5 ms apart.
        val pkt1 = frame(0 to (3 shl 4), 2 to 49, 6 to 0x80, 11 to 79, totalLen = 24)
        // Second 24-byte frame (speed=52, gear=D, battery=78) arriving 35 ms later (inter-frame gap >= 25 ms).
        val pkt2 = frame(0 to (3 shl 4), 2 to 52, 6 to 0x80, 11 to 78, totalLen = 24)

        val emit: (ByteArray, Int) -> Unit = { buf, len ->
            parseVf3CanFrame(buf, len)?.let { emitted += it }
        }

        assembler.onBytes(pkt1.copyOfRange(0, 12), 12, nowMs = 100L, onFrame = emit)
        assembler.onBytes(pkt1.copyOfRange(12, 20), 8, nowMs = 105L, onFrame = emit)
        // Must NOT flush early at 20 bytes and leak the trailing 4 bytes into pkt2!
        assertEquals(0, emitted.size)
        assembler.onBytes(pkt1.copyOfRange(20, 24), 4, nowMs = 110L, onFrame = emit)

        // Next frame arrives 35 ms later -> flushes pkt1 cleanly, begins pkt2 at offset 0.
        assembler.onBytes(pkt2, 24, nowMs = 145L, onFrame = emit)
        assertEquals(1, emitted.size)
        assertEquals(49, emitted[0].speedKmh)
        assertEquals(79, emitted[0].batteryPercent)

        // Read timeout flushes pkt2 cleanly.
        assembler.onReadTimeout(emit)
        assertEquals(2, emitted.size)
        assertEquals(52, emitted[1].speedKmh)
        assertEquals(78, emitted[1].batteryPercent)
    }

    @Test
    fun turnSignalAndHazardBitsMatchTmasMainFragmentBytecode() {
        // Verified against TMAS_T500_VF3_ODO_v1_5.apk (classes10.dex):
        // b1 & 0x01 = left turn (viewXnTrai), b1 & 0x02 = right turn (viewXnPhai), b1 & 0x04 = hazard.
        val none = parseVf3CanFrame(frame(1 to 0x00))!!
        assertFalse(none.turnLeft)
        assertFalse(none.turnRight)
        assertFalse(none.hazard)

        val left = parseVf3CanFrame(frame(1 to 0x01))!!
        assertTrue(left.turnLeft)
        assertFalse(left.turnRight)
        assertFalse(left.hazard)

        val right = parseVf3CanFrame(frame(1 to 0x02))!!
        assertFalse(right.turnLeft)
        assertTrue(right.turnRight)
        assertFalse(right.hazard)

        val hazard = parseVf3CanFrame(frame(1 to 0x04))!!
        assertFalse(hazard.turnLeft)
        assertFalse(hazard.turnRight)
        assertTrue(hazard.hazard)
    }

    @Test
    fun usbCanStaleWatchdogDetectsSilentLink() {
        assertFalse(isUsbCanFrameStale(lastFrameAtMs = 0L, nowMs = 10_000L))
        assertFalse(isUsbCanFrameStale(lastFrameAtMs = 10_000L, nowMs = 14_999L))
        assertTrue(isUsbCanFrameStale(lastFrameAtMs = 10_000L, nowMs = 15_000L))
    }
}
