package com.magicpro97.za002launcher.activitycenter

import com.magicpro97.za002launcher.data.gear.GearSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TpmsProtocolParserTest {

    @Test
    fun parsesElinkThingsAc00SumAndXorVariants() {
        // 1) Plaintext 0xAC 0x00 with ADD checksum
        val b2 = 178 // 178 * 0.01 + 1.22 = 3.00 V
        val b3 = 75 // 75 * 1.572 * 2 = 235.8 kPa = 2.358 Bar
        val b4 = 85 // 85 - 55 = 30 C
        val b5 = 0 // NORMAL
        val b6 = 12
        val sumChk = (b2 + b3 + b4 + b5 + b6) and 0xFF
        val sumData = byteArrayOf(
            b2.toByte(), b3.toByte(), b4.toByte(), b5.toByte(), b6.toByte(),
            sumChk.toByte(), 0x8A.toByte(), 15, 21,
        )
        val pSum = parseTpmsAdvertisement(
            companyId = 0x00AC,
            manufacturerData = sumData,
            macAddress = "80:EA:CA:10:20:30",
            rssi = -55,
            hasElinkUuid = true,
        )
        assertNotNull(pSum)
        pSum!!
        assertEquals(TPMS_PROTO_TMAS_AILINK, pSum.protocol)
        assertEquals(TpmsPacketVariant.ELINK_AC00_SUM, pSum.variant)
        assertEquals("102030", pSum.sensorId)
        assertEquals(235.8f, pSum.pressureKpa, 0.05f)
        assertEquals(2.358f, pSum.pressureBar, 0.005f)
        assertEquals(30, pSum.temperatureC)
        assertEquals(3.00f, pSum.batteryVolts ?: 0f, 0.01f)
        assertEquals(TpmsSensorStatus.NORMAL, pSum.status)

        // 2) Plaintext 0xAC 0x00 with XOR checksum
        val xb2 = 160 // 2.82 V
        val xb3 = 80 // 80 * 1.69 * 2 + 69.7 - 100 = 240.1 kPa = 2.401 Bar
        val xb4 = 90 // 35 C
        val xb5 = 1 // LEAK
        val xb6 = 10
        val xorChk = (xb2 xor xb3 xor xb4 xor xb5 xor xb6) and 0xFF
        val xorData = byteArrayOf(
            xb2.toByte(), xb3.toByte(), xb4.toByte(), xb5.toByte(), xb6.toByte(),
            xorChk.toByte(), 0x55, 20, 15,
        )
        val pXor = parseTpmsAdvertisement(
            companyId = 0x00AC,
            manufacturerData = xorData,
            macAddress = "80:EA:CA:AA:BB:CC",
            rssi = -60,
            hasElinkUuid = true,
        )
        assertNotNull(pXor)
        pXor!!
        assertEquals(TPMS_PROTO_TMAS_AILINK, pXor.protocol)
        assertEquals(TpmsPacketVariant.ELINK_AC00_XOR, pXor.variant)
        assertEquals("AABBCC", pXor.sensorId)
        assertEquals(240.1f, pXor.pressureKpa, 0.05f)
        assertEquals(2.401f, pXor.pressureBar, 0.005f)
        assertEquals(35, pXor.temperatureC)
        assertEquals(2.82f, pXor.batteryVolts ?: 0f, 0.01f)
        assertEquals(TpmsSensorStatus.LEAK, pXor.status)
    }

    @Test
    fun parsesTeaEncryptedElinkThingsAc15AndAd01RoundTrip() {
        // 1) TEA-encrypted 0xAC 0x15: b2=178 (3.00V), b3=45 (45*5.5 = 247.5 kPa = 2.475 Bar), b4=87 (32C), b5=0
        val ac15Xor = (178 xor 45 xor 87 xor 0 xor 11) and 0xFF
        val ac15Plain = byteArrayOf(
            0xAC.toByte(), 0x15, 178.toByte(), 45, 87, 0, 11, ac15Xor.toByte(), 0x8A.toByte(), 14, 20,
        )
        val ac15Cipher = encryptTeaFirst8Bytes(ac15Plain)
        val ac15Company = (ac15Cipher[0].toInt() and 0xFF) or ((ac15Cipher[1].toInt() and 0xFF) shl 8)
        val ac15Packet = parseTpmsAdvertisement(
            companyId = ac15Company,
            manufacturerData = ac15Cipher.copyOfRange(2, ac15Cipher.size),
            macAddress = "80:EA:CA:11:22:33",
            rssi = -52,
            hasElinkUuid = true,
        )
        assertNotNull("TEA encrypted 0xAC 0x15 must decrypt", ac15Packet)
        ac15Packet!!
        assertEquals(TPMS_PROTO_TMAS_AILINK, ac15Packet.protocol)
        assertEquals(TpmsPacketVariant.ELINK_TEA_AC15, ac15Packet.variant)
        assertEquals(247.5f, ac15Packet.pressureKpa, 0.05f)
        assertEquals(2.475f, ac15Packet.pressureBar, 0.005f)
        assertEquals(32, ac15Packet.temperatureC)
        assertEquals(3.00f, ac15Packet.batteryVolts ?: 0f, 0.01f)

        // 2) TEA-encrypted 0xAD 0x01: b2=30 (3.0V), rawP=2496 -> (2496-146)/10 = 235.0 kPa (2.35 Bar), b5=88 (33C), b6=1 (LEAK)
        val rawP = 2496
        val pHi = (rawP ushr 8) and 0xFF
        val pLo = rawP and 0xFF
        val ad01Xor = (30 xor pHi xor pLo xor 88 xor 1) and 0xFF
        val ad01Plain = byteArrayOf(
            0xAD.toByte(), 0x01, 30, pHi.toByte(), pLo.toByte(), 88, 1, ad01Xor.toByte(), 0x9C.toByte(), 12, 30,
        )
        val ad01Cipher = encryptTeaFirst8Bytes(ad01Plain)
        val ad01ScanRecord = byteArrayOf(
            0x02, 0x01, 0x06,
            0x03, 0x03, 0xB0.toByte(), 0xFB.toByte(),
            (ad01Cipher.size + 1).toByte(), 0xFF.toByte(),
        ) + ad01Cipher
        val ad01Packet = ad01ScanRecord.decodeTpmsScanRecord("80:EA:CA:DE:AD:01", rssi = -48)
        assertNotNull("TEA encrypted 0xAD 0x01 must decrypt", ad01Packet)
        ad01Packet!!
        assertEquals(TPMS_PROTO_TMAS_AILINK, ad01Packet.protocol)
        assertEquals(TpmsPacketVariant.ELINK_TEA_AD01, ad01Packet.variant)
        assertEquals("DEAD01", ad01Packet.sensorId)
        assertEquals(235.0f, ad01Packet.pressureKpa, 0.05f)
        assertEquals(2.35f, ad01Packet.pressureBar, 0.005f)
        assertEquals(33, ad01Packet.temperatureC)
        assertEquals(3.0f, ad01Packet.batteryVolts ?: 0f, 0.01f)
        assertEquals(TpmsSensorStatus.LEAK, ad01Packet.status)
    }

    @Test
    fun registryChecksElinkTeAEnrollmentAndAllThreeHeaders() {
        val mac = "80:EA:CA:11:22:33"
        val profiles = TpmsEnrollments(elinkIds = setOf("80EACA112233"))
        for ((header, variant) in listOf(
            listOf(0xAC, 0x15) to TpmsPacketVariant.ELINK_TEA_AC15,
            listOf(0xAC, 0x00) to TpmsPacketVariant.ELINK_TEA_AC00,
            listOf(0xAD, 0x01) to TpmsPacketVariant.ELINK_TEA_AD01,
        )) {
            val values = if (header[0] == 0xAD) listOf(30, 9, 192, 88, 1) else listOf(178, 45, 87, 0, 11)
            val plain = (header + values + values.fold(0, Int::xor) + listOf(0x8A, 14, 20))
                .map { it.toByte() }.toByteArray()
            fun snapshot(data: ByteArray, uuid: Boolean): RawBleAdvertisement {
                val uuidField = if (uuid) byteArrayOf(3, 3, 0xB0.toByte(), 0xFB.toByte()) else byteArrayOf()
                val raw = uuidField + byteArrayOf(12, 0xFF.toByte()) + encryptTeaFirst8Bytes(data)
                return RawBleAdvertisement(mac, -60, null, emptyList(), emptyList(), emptyList(), raw)
            }
            val verified = classifyTpmsAdvertisement(snapshot(plain, true)) as TpmsClassification.VerifiedReading
            assertEquals(variant, verified.packet.variant)
            assertTrue(classifyTpmsAdvertisement(snapshot(plain, false), profiles) is TpmsClassification.VerifiedReading)
            assertFalse(classifyTpmsAdvertisement(snapshot(plain, false)) is TpmsClassification.VerifiedReading)
            plain[7] = (plain[7].toInt() xor 1).toByte()
            assertFalse(classifyTpmsAdvertisement(snapshot(plain, true)) is TpmsClassification.VerifiedReading)
        }
    }

    @Test
    fun parsesTpmsIi0100SixteenBytePacket() {
        // 235_000 Pa = 235.0 kPa = 2.35 Bar = 34.08 PSI; temp = 3150 -> 31.50 C -> 32 C; batt = 85%; alarm = 1 (LEAK)
        val pa = 235_000
        val temp = 3150
        val data = byteArrayOf(
            0x80.toByte(), 0xEA.toByte(), 0xCA.toByte(),
            0x12, 0x34, 0x56, // sensor ID bytes[3..5] -> "123456"
            (pa and 0xFF).toByte(),
            ((pa ushr 8) and 0xFF).toByte(),
            ((pa ushr 16) and 0xFF).toByte(),
            ((pa ushr 24) and 0xFF).toByte(),
            (temp and 0xFF).toByte(),
            ((temp ushr 8) and 0xFF).toByte(),
            0x00, 0x00, // reserved
            85, // batteryPct = 85%
            1, // alarmFlag != 0 -> LEAK
        )
        val packet = parseTpmsAdvertisement(
            companyId = TPMS_COMPANY_TPMSII,
            manufacturerData = data,
            macAddress = "00:11:22:AA:BB:CC",
            rssi = -58,
            hasFbb0Uuid = true,
        )
        assertNotNull(packet)
        packet!!
        assertEquals(TPMS_PROTO_TPMSII, packet.protocol)
        assertEquals(TpmsPacketVariant.TPMSII_0100, packet.variant)
        assertEquals("123456", packet.sensorId)
        assertEquals(235.0f, packet.pressureKpa, 0.05f)
        assertEquals(2.35f, packet.pressureBar, 0.005f)
        assertEquals(34.08f, packet.pressurePsi, 0.1f)
        assertEquals(32, packet.temperatureC)
        assertEquals(85, packet.batteryPercent)
        assertEquals(TpmsSensorStatus.LEAK, packet.status)
    }

    @Test
    fun parsesGeneric00AcBleTpmsPacket() {
        // rawP = 2400 -> 240.0 kPa = 2.40 Bar; encoded = (2400 shl 3) = 19200 = 0x4B00 (LE: 0x00, 0x4B)
        val encoded = 2400 shl 3
        val data = byteArrayOf(
            (encoded and 0xFF).toByte(),
            ((encoded ushr 8) and 0xFF).toByte(),
            29, // 29 C
            92, // 92% battery
            0, // normal
            0,
        )
        val packet = parseTpmsAdvertisement(
            companyId = 0x00AC,
            manufacturerData = data,
            macAddress = "AA:BB:CC:99:88:77",
            rssi = -64,
        )
        assertNotNull(packet)
        packet!!
        assertEquals(TPMS_PROTO_BLE_AC, packet.protocol)
        assertEquals(TpmsPacketVariant.GENERIC_00AC, packet.variant)
        assertEquals("998877", packet.sensorId)
        assertEquals(240.0f, packet.pressureKpa, 0.1f)
        assertEquals(2.40f, packet.pressureBar, 0.01f)
        assertEquals(29, packet.temperatureC)
        assertEquals(92, packet.batteryPercent)
        assertEquals(TpmsSensorStatus.NORMAL, packet.status)
    }

    @Test
    fun rejectsMalformedAndNonTpmsBeacons() {
        // Apple iBeacon (companyId 0x004C) must be rejected
        val iBeacon = byteArrayOf(0x02, 0x15, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        assertNull(parseTpmsAdvertisement(0x004C, iBeacon, "11:22:33:44:55:66"))

        // TPMSII with invalid battery % (200) or out-of-range pressure must be rejected
        val badTpmsIi = ByteArray(16) { 0xFF.toByte() }
        assertNull(parseTpmsAdvertisement(0x0100, badTpmsIi, "11:22:33:44:55:66", hasFbb0Uuid = true))

        // Generic 0x00AC with impossible battery > 100 must be rejected
        val badAc = byteArrayOf(0x00, 0x4B, 25, 150.toByte(), 0, 0)
        assertNull(parseTpmsAdvertisement(0x00AC, badAc, "11:22:33:44:55:66"))

        // Truncated BLE scanRecord must never throw
        val truncated = byteArrayOf(0x20, 0xFF.toByte(), 0x01, 0x02)
        assertNull(truncated.decodeTpmsScanRecord("AA:BB:CC:01:02:03"))
    }

    @Test
    fun dutyCyclePolicyEnforcesZeroIdleDrawScreenOffAndParkTimeout() {
        val policy = TpmsDutyCyclePolicy(parkPauseMs = 120_000L)

        // Disabled by default -> zero scan
        assertFalse(policy.evaluate(monitoringEnabled = false, boundCount = 4, screenOff = false, gear = "D", nowMs = 0L).shouldScan)
        // Enabled but 0 sensors bound -> zero scan
        assertFalse(policy.evaluate(monitoringEnabled = true, boundCount = 0, screenOff = false, gear = "D", nowMs = 0L).shouldScan)
        // Driving -> active
        assertTrue(policy.evaluate(monitoringEnabled = true, boundCount = 2, screenOff = false, gear = "D", nowMs = 1_000L).shouldScan)
        // Screen off -> paused immediately
        val off = policy.evaluate(monitoringEnabled = true, boundCount = 2, screenOff = true, gear = "D", nowMs = 2_000L)
        assertFalse(off.shouldScan)
        assertNotNull(off.pauseReason)
        // Parked < 2 min -> still allowed
        assertTrue(policy.evaluate(monitoringEnabled = true, boundCount = 2, screenOff = false, gear = "P", nowMs = 10_000L).shouldScan)
        assertTrue(policy.evaluate(monitoringEnabled = true, boundCount = 2, screenOff = false, gear = "P", nowMs = 129_999L).shouldScan)
        // Parked >= 2 min continuously -> paused
        val parked = policy.evaluate(monitoringEnabled = true, boundCount = 2, screenOff = false, gear = "P", nowMs = 130_000L)
        assertFalse(parked.shouldScan)
        assertNotNull(parked.pauseReason)
        // Shift out of P -> resumes immediately
        assertTrue(policy.evaluate(monitoringEnabled = true, boundCount = 2, screenOff = false, gear = "D", nowMs = 135_000L).shouldScan)
    }

    /** The MCU and the Settings mirror can report R while the USB frame still says P, or while there is no USB at all. */
    @Test
    fun reverseFromAnySourceEndsTheParkPause() {
        val gears = GearSource {}
        val policy = TpmsDutyCyclePolicy(parkPauseMs = 120_000L)
        fun scans(nowMs: Long) = policy.evaluate(true, boundCount = 4, screenOff = false, gear = gears.tpmsGear(), nowMs = nowMs).shouldScan
        gears.gear = "P"
        assertTrue(scans(0L))
        assertFalse(scans(120_000L))
        gears.setMcuReverse(true)
        assertEquals("R", gears.tpmsGear())
        assertTrue(scans(121_000L))
        gears.setMcuReverse(false)
        assertEquals("P", gears.tpmsGear())
        gears.gear = null
        gears.setMirroredGear("R")
        assertEquals("R", gears.tpmsGear())
    }

    @Test
    fun wheelBindingSwapRoutingAndPersistenceRoundTrip() {
        val store = TpmsStateStore()
        assertTrue(store.bindSensor(WheelPosition.FL, "123456"))
        assertTrue(store.bindSensor(WheelPosition.FR, "AABBCC"))
        assertFalse(store.bindSensor(WheelPosition.RL, "BAD!"))

        val pkt = TpmsPacket(
            sensorId = "123456",
            macAddress = "80:EA:CA:12:34:56",
            rssi = -54,
            protocol = TPMS_PROTO_TPMSII,
            variant = TpmsPacketVariant.TPMSII_0100,
            pressureKpa = 235.0f,
            pressureBar = 2.35f,
            pressurePsi = 34.08f,
            temperatureC = 31,
            batteryPercent = 88,
            status = TpmsSensorStatus.NORMAL,
        )
        assertTrue(store.onPacket(pkt, nowMs = 5_000L))
        assertEquals(2.35f, store.wheelMap()[WheelPosition.FL]?.pressureBar ?: 0f, 0.001f)
        assertEquals(TPMS_PROTO_TPMSII, store.wheelMap()[WheelPosition.FL]?.protocol)

        store.swapWheels(WheelPosition.FL, WheelPosition.RR)
        assertNull(store.wheelMap()[WheelPosition.FL]?.sensorId)
        assertEquals("123456", store.wheelMap()[WheelPosition.RR]?.sensorId)

        val restored = store.wheelMap().encodeTpmsCache().decodeTpmsCache()
        assertEquals("123456", restored[WheelPosition.RR]?.sensorId)
        assertEquals("80:EA:CA:12:34:56", restored[WheelPosition.RR]?.macAddress)
        assertEquals(TPMS_PROTO_TPMSII, restored[WheelPosition.RR]?.protocol)
        assertEquals(88, restored[WheelPosition.RR]?.batteryPercent)
    }

    @Test
    fun formatsRawBleHexUuidsAndScanErrorsForAppLog() {
        assertEquals("", ByteArray(0).toCompactHex())
        assertEquals("00ACFF12", byteArrayOf(0x00, 0xAC.toByte(), 0xFF.toByte(), 0x12).toCompactHex())
        assertEquals("0102..(+2)", byteArrayOf(1, 2, 3, 4).toCompactHex(maxBytes = 2))

        assertEquals("FBB0", TPMS_SERVICE_UUID_FBB0.toShortBleUuidString())
        assertEquals("FBB0,FBC0", formatServiceUuidsForLog(listOf(TPMS_SERVICE_UUID_FBB0, TPMS_SERVICE_UUID_FBC0)))
        assertEquals("none", formatServiceUuidsForLog(emptyList()))

        val msd = formatManufacturerDataForLog(
            listOf(
                0x00AC to byteArrayOf(0xB2.toByte(), 0x4B, 0x55),
                0x0100 to byteArrayOf(0x12, 0x34),
            ),
        )
        assertEquals("00AC:B24B55;0100:1234", msd)
        assertEquals("none", formatManufacturerDataForLog(emptyList()))

        val sd = formatServiceDataForLog(listOf(TPMS_SERVICE_UUID_FBB0 to byteArrayOf(0xAA.toByte(), 0x55)))
        assertEquals("FBB0:AA55", sd)
        assertEquals("none", formatServiceDataForLog(emptyList()))

        assertEquals("SCAN_FAILED_ALREADY_STARTED", formatTpmsScanError(1))
        assertEquals("SCAN_FAILED_APPLICATION_REGISTRATION_FAILED", formatTpmsScanError(2))
        assertEquals("SCAN_FAILED_INTERNAL_ERROR", formatTpmsScanError(3))
        assertEquals("SCAN_FAILED_FEATURE_UNSUPPORTED", formatTpmsScanError(4))
        assertEquals("SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES", formatTpmsScanError(5))
        assertEquals("SCAN_FAILED_SCANNING_TOO_FREQUENTLY", formatTpmsScanError(6))
        assertEquals("SCAN_FAILED_UNKNOWN(99)", formatTpmsScanError(99))
    }

    private fun encryptTeaFirst8Bytes(plain: ByteArray): ByteArray {
        val out = plain.copyOf()
        var v0 = (out[0].toInt() and 0xFF) or
            ((out[1].toInt() and 0xFF) shl 8) or
            ((out[2].toInt() and 0xFF) shl 16) or
            ((out[3].toInt() and 0xFF) shl 24)
        var v1 = (out[4].toInt() and 0xFF) or
            ((out[5].toInt() and 0xFF) shl 8) or
            ((out[6].toInt() and 0xFF) shl 16) or
            ((out[7].toInt() and 0xFF) shl 24)
        val k0 = 0x41694C69
        val k1 = 0x6E6B5450
        val k2 = 0x4D5322DA
        val k3 = 0x1E407215
        val delta = -1640531527 // 0x9E3779B9
        var sum = 0
        repeat(32) {
            sum += delta
            v0 += (((v1 shl 4) + k0) xor (v1 + sum) xor ((v1 ushr 5) + k1))
            v1 += (((v0 shl 4) + k2) xor (v0 + sum) xor ((v0 ushr 5) + k3))
        }
        out[0] = (v0 and 0xFF).toByte()
        out[1] = ((v0 ushr 8) and 0xFF).toByte()
        out[2] = ((v0 ushr 16) and 0xFF).toByte()
        out[3] = ((v0 ushr 24) and 0xFF).toByte()
        out[4] = (v1 and 0xFF).toByte()
        out[5] = ((v1 ushr 8) and 0xFF).toByte()
        out[6] = ((v1 ushr 16) and 0xFF).toByte()
        out[7] = ((v1 ushr 24) and 0xFF).toByte()
        return out
    }
}
