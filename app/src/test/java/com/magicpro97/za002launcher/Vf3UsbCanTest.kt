package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.Vf3FrameAssembler
import com.magicpro97.za002launcher.domain.Vf3Plausibility
import com.magicpro97.za002launcher.domain.parseVf3CanFrame
import com.magicpro97.za002launcher.domain.isUsbCanFrameStale
import com.magicpro97.za002launcher.domain.VF3_USB_HEADER_BYTES
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.adas.NEAR_FIELD_CONFIRM_FRAMES
import com.magicpro97.za002launcher.domain.adas.NEAR_FIELD_MAX_KMH
import com.magicpro97.za002launcher.domain.adas.NEAR_FIELD_RELEASE_MS
import com.magicpro97.za002launcher.domain.adas.NearField
import com.magicpro97.za002launcher.domain.adas.NearFieldGate
import com.magicpro97.za002launcher.domain.adas.radarSensorMask
import com.magicpro97.za002launcher.domain.drivingState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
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
        byteArrayOf(0x2e, 3, 0x10).copyInto(raw)
        for ((idx, value) in payload) {
            raw[VF3_USB_HEADER_BYTES + idx] = value.toByte()
        }
        raw[19] = (0xec - (3..18).sumOf { raw[it].toInt() and 0xff }).toByte()
        return raw
    }

    @Test
    fun slowCollectorKeepsNewestEightFramesInOrder() = runBlocking {
        val frames = vf3FrameFlow()
        val decoded = requireNotNull(parseVf3CanFrame(frame()))
        val received = async(start = CoroutineStart.UNDISPATCHED) { frames.take(8).toList() }
        // Keep the collector on this thread so it cannot drain the buffer during the burst.
        for (speed in 1..10) assertTrue(frames.tryEmit(decoded.copy(speedKmh = speed)))
        assertEquals((3..10).toList(), withTimeout(2_000) { received.await() }.map { it.speedKmh })
    }

    @Test
    fun emissionWithoutCollectorsNeverBackpressuresSerialReader() {
        val frames = vf3FrameFlow()
        val decoded = requireNotNull(parseVf3CanFrame(frame()))
        repeat(1_000) { assertTrue(frames.tryEmit(decoded)) }
        assertTrue(frames.replayCache.isEmpty())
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
    fun rejectsNoiseAndReassemblesRealFramesAcrossEverySplit() {
        val sample = "2E03103300178000008000A1030221006C026409"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val corrupt = sample.clone().apply { this[8] = 1 }
        val burst = sample.copyOfRange(4, 20) + corrupt + sample + sample
        for (split in 0..burst.size) {
            val assembler = Vf3FrameAssembler()
            val frames = mutableListOf<Vf3CanFrame>()
            val emit: (ByteArray, Int) -> Unit = { bytes, length ->
                frames += checkNotNull(parseVf3CanFrame(bytes, length))
            }
            assembler.onBytes(burst.copyOfRange(0, split), split, 100, emit)
            assembler.onBytes(burst.copyOfRange(split, burst.size), burst.size - split, 121, emit)
            assertEquals(listOf(23, 23), frames.map { it.speedKmh })
            assertTrue(frames.none { it.parkingBrake || it.doorOpen })
            assertEquals(1L, assembler.checksumRejects)
        }
    }

    @Test
    fun glitchDoesNotCommitGearBrakeDoorOrSpeed() {
        val d = checkNotNull(parseVf3CanFrame(frame(0 to 0x30, 2 to 30, 6 to 0x80)))
        val glitch = d.copy(gear = "P", speedKmh = 0, parkingBrake = true, doorMask = 2)
        val filter = Vf3Plausibility()
        assertNull(filter.accept(d, 0))
        assertEquals(d, filter.accept(d, 50))
        assertEquals(d, filter.accept(glitch, 100))
        assertEquals(d, filter.accept(d, 150))
        filter.accept(glitch, 200)
        assertEquals(glitch, filter.accept(glitch, 250))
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

    @Test
    fun handlesRealLogBurstsAllZeroNoiseHeaderLikePayloadAndPartialExpiry() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val f1 = hex("2E03103300178000008000A1030221006C026409") // D/23
        val f2 = hex("2E03103300178100008000A1030221006C026408") // D/23
        val f3 = hex("2E031033002680000080002003025F036207643F") // D/38 (0x26)
        // Payload containing embedded sync bytes 2E 03 10 inside valid checksummed frame.
        val headerLike = frame(0 to 0x30, 2 to 42, 4 to 0x2e, 5 to 0x03, 6 to 0x90, 7 to 0x10)
        // Burst: 124 zero bytes + mis-aligned 16-byte prefix from real log + f1 + headerLike + f2 + f3
        val burst = ByteArray(124) + f2.copyOfRange(4, 20) + f1 + headerLike + f2 + f3
        val assembler = Vf3FrameAssembler()
        val decoded = mutableListOf<Vf3CanFrame>()
        assembler.onBytes(burst, burst.size, 100L) { bytes, len ->
            decoded += checkNotNull(parseVf3CanFrame(bytes, len))
        }
        assertEquals(listOf(23, 42, 23, 38), decoded.map { it.speedKmh })
        assertTrue(decoded.none { it.parkingBrake || it.doorOpen })
        assertEquals(burst.size.toLong(), assembler.rxBytes)
        assertTrue(assembler.syncRejects > 0L)

        // Single-bit flip in checksum is rejected and resynced.
        val flipped = f1.clone().apply { this[19] = (this[19].toInt() xor 1).toByte() }
        val flipAsm = Vf3FrameAssembler()
        val afterFlip = mutableListOf<Vf3CanFrame>()
        val seq = flipped + f3
        flipAsm.onBytes(seq, seq.size, 200L) { b, l -> afterFlip += checkNotNull(parseVf3CanFrame(b, l)) }
        assertEquals(listOf(38), afterFlip.map { it.speedKmh })
        assertEquals(1L, flipAsm.checksumRejects)

        // Partial frame expires after 250 ms without forcing a decode.
        val partialAsm = Vf3FrameAssembler()
        val partialOut = mutableListOf<Vf3CanFrame>()
        partialAsm.onBytes(f1.copyOfRange(0, 10), 10, 100L) { b, l -> partialOut += checkNotNull(parseVf3CanFrame(b, l)) }
        assertTrue(partialAsm.hasBufferedBytes)
        partialAsm.expire(351L)
        assertFalse(partialAsm.hasBufferedBytes)
        assertEquals(1L, partialAsm.resets)
        assertTrue(partialOut.isEmpty())
    }

    @Test
    fun plausibilityHandlesSpeedRampJumpConfirmationTimeoutAndUnknownGear() {
        val filter = Vf3Plausibility()
        val base = checkNotNull(parseVf3CanFrame(frame(0 to 0x30, 2 to 30, 6 to 0x80)))
        assertNull(filter.accept(base, 0L))
        assertEquals(30, filter.accept(base, 50L)?.speedKmh)

        // Reasonable ramp (+5 km/h in 50 ms <= 8 km/h) passes immediately.
        val ramp = base.copy(speedKmh = 35)
        assertEquals(35, filter.accept(ramp, 100L)?.speedKmh)

        // Sudden jump (+40 km/h) is held as candidate, then confirmed by a second frame within 3 km/h.
        val jump1 = base.copy(speedKmh = 75)
        val held = filter.accept(jump1, 150L)
        assertEquals(35, held?.speedKmh)
        assertTrue(filter.rejects >= 1L)
        val jump2 = base.copy(speedKmh = 77)
        assertEquals(77, filter.accept(jump2, 200L)?.speedKmh)

        // Candidate older than 250 ms expires and does not confirm.
        val expiredJump = base.copy(speedKmh = 10)
        assertEquals(77, filter.accept(expiredJump, 250L)?.speedKmh)
        assertEquals(77, filter.accept(base.copy(speedKmh = 11), 600L)?.speedKmh)

        // Unknown gear nibble decodes as null and never unlocks PARKED.
        val unknown = checkNotNull(parseVf3CanFrame(frame(0 to 0xF0, 2 to 0, 6 to 0x80)))
        assertNull(unknown.gear)
    }

    @Test
    fun parkedReadyRequiresTwoAcceptedObservationsAndInvalidatesAcrossLoss() {
        val bus = TestBus()
        val p = checkNotNull(parseVf3CanFrame(frame(0 to 0, 2 to 0, 6 to 0, 8 to 0x20)))
        bus.lock.updateDriving(p, null, 100)
        assertEquals(0L, bus.lock.driving.value?.readyParkGeneration)
        bus.lock.updateDriving(p, p, 150)
        assertEquals(0L, bus.lock.driving.value?.readyParkGeneration)
        bus.lock.updateDriving(p, p, 200)
        val first = requireNotNull(bus.lock.driving.value).readyParkGeneration
        assertTrue(first > 0)
        val parked = bus.lock.parkGeneration
        bus.lock.updateDriving(p.copy(ready = false), p, 250)
        assertEquals(0L, bus.lock.driving.value?.readyParkGeneration)
        assertEquals(parked, bus.lock.parkGeneration)
        bus.lock.updateDriving(p, p, 300)
        assertEquals(0L, bus.lock.driving.value?.readyParkGeneration)
        bus.lock.updateDriving(p, p, 350)
        assertTrue(requireNotNull(bus.lock.driving.value).readyParkGeneration > first)
        bus.lock.updateDriving(p, p, 850)
        assertEquals(0L, bus.lock.driving.value?.readyParkGeneration)
        bus.lock.clear()
        assertNull(bus.lock.driving.value)
    }

    @Test
    fun pendingParkedActionsCannotSurviveTransientInterruptions() {
        val bus = TestBus()
        val park = checkNotNull(parseVf3CanFrame(frame(0 to 0, 2 to 0, 6 to 0)))
        bus.lock.updateDriving(park, park, 100)
        val first = bus.lock.parkGeneration
        bus.lock.updateDriving(park, park, 200)
        assertEquals(first, bus.lock.parkGeneration)
        bus.lock.updateDriving(park, null, 250)
        bus.lock.updateDriving(park, park, 300)
        assertTrue(bus.lock.parkGeneration > first)
        val second = bus.lock.parkGeneration
        bus.lock.updateDriving(park, park, 5300)
        assertTrue(bus.lock.parkGeneration > second)
        val third = bus.lock.parkGeneration
        bus.lock.clear()
        bus.lock.updateDriving(park, park, 5400)
        assertTrue(bus.lock.parkGeneration > third)
        val reverse = bus.gears.reverseGeneration
        bus.setMcuReverse(true)
        bus.setMcuReverse(false)
        assertTrue(bus.gears.reverseGeneration > reverse)
    }

    @Test
    fun conservativeDrivingLockTriggersOnFirstCandidateAndUnlocksOnlyAfterConfirmedPark() {
        val liveCanBus = TestBus()
        liveCanBus.clear()
        try {
            val park = checkNotNull(parseVf3CanFrame(frame(0 to 0x00, 2 to 0, 6 to 0x00)))
            val drive = checkNotNull(parseVf3CanFrame(frame(0 to 0x30, 2 to 0, 6 to 0x80)))
            val moving = checkNotNull(parseVf3CanFrame(frame(0 to 0x30, 2 to 1, 6 to 0x80)))
            val filter = Vf3Plausibility()

            // First P frame alone is unconfirmed -> still IDLING (locked).
            val f1 = filter.accept(park, 100L)
            liveCanBus.lock.updateDriving(park, f1, 100L)
            assertEquals(DrivingState.IDLING, liveCanBus.lock.driving.value.drivingState(100L, reverse = false))

            // Second consecutive P+0 frame confirms PARKED -> unlocks.
            val f2 = filter.accept(park, 150L)
            liveCanBus.lock.updateDriving(park, f2, 150L)
            assertEquals(DrivingState.PARKED, liveCanBus.lock.driving.value.drivingState(150L, reverse = false))

            // First valid non-P candidate immediately locks conservatively.
            val f3 = filter.accept(drive, 200L)
            liveCanBus.lock.updateDriving(drive, f3, 200L)
            assertEquals(DrivingState.IDLING, liveCanBus.lock.driving.value.drivingState(200L, reverse = false))

            // Positive raw speed locks immediately as MOVING.
            val f4 = filter.accept(moving, 250L)
            liveCanBus.lock.updateDriving(moving, f4, 250L)
            assertEquals(DrivingState.MOVING, liveCanBus.lock.driving.value.drivingState(250L, reverse = false))
        } finally {
            liveCanBus.clear()
        }
    }

    @Test
    fun liveCanBusMotionFlowsKeepLatestAndStopWithTheCollector() = runTest(UnconfinedTestDispatcher()) {
        val bus = TestBus()
        val speeds = mutableListOf<Int?>()
        val job = launch { bus.speed.kmh.collect { speeds += it } }
        bus.updateMotion(10, leftSignal = true, rightSignal = false)
        bus.updateMotion(10, leftSignal = true, rightSignal = false)
        bus.updateMotion(25, leftSignal = false, rightSignal = true)
        assertEquals("duplicates conflate, order kept", listOf(null, 10, 25), speeds)
        assertEquals(25, bus.speed.kmh.value)
        assertFalse(bus.signals.left.value)
        assertTrue(bus.signals.right.value)
        assertEquals("a late collector starts from the latest value", 25, bus.speed.kmh.first())
        bus.clear()
        assertEquals(listOf(null, 10, 25, null), speeds)
        assertFalse(bus.signals.right.value)
        job.cancel()
        bus.updateMotion(40, leftSignal = false, rightSignal = false)
        assertTrue(job.isCancelled)
        assertEquals("a cancelled collector receives nothing more", listOf(null, 10, 25, null), speeds)
    }

    @Test
    fun radarBytesB4AndB5DecodeToFourSensorsWithoutChangingTheCanFrame() {
        assertEquals(0, radarSensorMask(0x00))
        // One 2-bit field per sensor: left, mid-left, mid-right, right.
        assertEquals(0b0001, radarSensorMask(0x01))
        assertEquals(0b0010, radarSensorMask(0x08))
        assertEquals(0b0100, radarSensorMask(0x20))
        assertEquals(0b1000, radarSensorMask(0x40))
        // Value 3 is still just "obstacle"; every field set lights all four.
        assertEquals(0b0001, radarSensorMask(0x03))
        assertEquals(0b1111, radarSensorMask(0xFF))

        // The radar bytes ride in the frame already read; the decoded CAN frame is unchanged by them.
        val raw = frame(0 to (3 shl 4), 2 to 5, 4 to 0x0C, 5 to 0x40)
        assertEquals(parseVf3CanFrame(frame(0 to (3 shl 4), 2 to 5)), parseVf3CanFrame(raw))
        val gate = NearFieldGate()
        var field = NearField.NONE
        repeat(NEAR_FIELD_CONFIRM_FRAMES) { i ->
            field = gate.update(
                raw[VF3_USB_HEADER_BYTES + 4].toInt() and 0xFF,
                raw[VF3_USB_HEADER_BYTES + 5].toInt() and 0xFF,
                "D", 5, i * 90L,
            )
        }
        assertEquals(NearField(front = 0b0010, rear = 0b1000), field)
        assertTrue(field.frontNear && field.rearNear)
    }

    @Test
    fun nearFieldConfirmsOnTheThirdFrameAndReleasesOneSecondAfterTheLastHit() {
        assertEquals(3, NEAR_FIELD_CONFIRM_FRAMES)
        assertEquals(1_000L, NEAR_FIELD_RELEASE_MS)
        val gate = NearFieldGate()
        assertEquals(NearField.NONE, gate.update(0x04, 0, "P", 0, 0))
        assertEquals(NearField.NONE, gate.update(0x04, 0, "P", 0, 90))
        // A gap resets the streak: two frames are never enough.
        assertEquals(NearField.NONE, gate.update(0, 0, "P", 0, 180))
        assertEquals(NearField.NONE, gate.update(0x04, 0, "P", 0, 270))
        assertEquals(NearField.NONE, gate.update(0x04, 0, "P", 0, 360))
        assertEquals(NearField(front = 0b0010), gate.update(0x04, 0, "P", 0, 450))
        // Clear frames after the last hit at 450 ms: still shown until a full second has passed.
        assertTrue(gate.update(0, 0, "P", 0, 540).frontNear)
        assertTrue(gate.update(0, 0, "P", 0, 450 + NEAR_FIELD_RELEASE_MS - 1).frontNear)
        assertEquals(NearField.NONE, gate.update(0, 0, "P", 0, 450 + NEAR_FIELD_RELEASE_MS))
    }

    @Test
    fun nearFieldRunsOnlyInReverseParkOrDriveAtTenKmhOrLess() {
        assertEquals(10f, NEAR_FIELD_MAX_KMH)
        fun confirmed(gear: String?, speed: Int): NearField {
            val gate = NearFieldGate()
            var field = NearField.NONE
            repeat(NEAR_FIELD_CONFIRM_FRAMES) { i -> field = gate.update(0, 0x01, gear, speed, i * 90L) }
            return field
        }
        assertTrue(confirmed("R", 30).rearNear)
        assertTrue(confirmed("P", 0).rearNear)
        assertTrue(confirmed("D", 0).rearNear)
        assertTrue(confirmed("D", 10).rearNear)
        assertEquals(NearField.NONE, confirmed("D", 11))

        // Speeding up past the gate drops a shown chip at once, without waiting for the release.
        val gate = NearFieldGate()
        repeat(NEAR_FIELD_CONFIRM_FRAMES) { i -> gate.update(0x40, 0, "D", 8, i * 90L) }
        assertEquals(NearField.NONE, gate.update(0x40, 0, "D", 11, 300))
        // TestBus publishes the same debounced state and clears it with the rest of the telemetry.
        val bus = TestBus()
        repeat(NEAR_FIELD_CONFIRM_FRAMES) { i -> bus.adas.updateNearField(0x40, 0, "R", 0, i * 90L) }
        assertEquals(NearField(front = 0b1000), bus.adas.nearField.value)
        bus.clear()
        assertEquals(NearField.NONE, bus.adas.nearField.value)
    }
}
