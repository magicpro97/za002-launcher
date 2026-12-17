package com.magicpro97.za002launcher.activitycenter

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class TpmsAdvertisementTest {
    @get:org.junit.Rule
    val tempFolder = org.junit.rules.TemporaryFolder()

    private fun field(type: Int, value: ByteArray): ByteArray =
        byteArrayOf((value.size + 1).toByte(), type.toByte()) + value

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ad(raw: ByteArray?, mac: String = "80:EA:CA:10:8A:78") =
        RawBleAdvertisement(mac, -50, null, emptyList(), emptyList(), emptyList(), raw)

    @Test
    fun exactVf3CorpusNeverEntersReadingStore() {
        val lines = checkNotNull(javaClass.getResourceAsStream("/tpms/vf3-20261217.log")).bufferedReader().use { it.readLines() }
        val store = TpmsStateStore()
        val results = lines.map { line ->
            fun field(name: String) = line.substringAfter("${name}=").substringBefore(' ')
            val msd = field("msd")
            val id = msd.substringBefore(':').toIntOrNull(16)
            val snapshot = RawBleAdvertisement(
                field("mac"), field("rssi").toInt(), field("name").takeUnless { it == "none" },
                emptyList(), id?.let { listOf(it to bytes(msd.substringAfter(':').substringBefore(".."))) }.orEmpty(),
                emptyList(), null, truncatedCompanyIds = setOfNotNull(id?.takeIf { "..(+3)" in msd }),
            )
            classifyTpmsAdvertisement(snapshot).also { result ->
                if (result is TpmsClassification.VerifiedReading) store.onPacket(result.packet, 500L)
            }
        }
        assertEquals(27, results.size)
        assertEquals(4, lines.count { "..(+3)" in it })
        assertEquals(3, results.count { it is TpmsClassification.DiagnosticCandidate && it.family == "iBeacon" })
        assertEquals(23, results.count { it is TpmsClassification.KnownBackground })
        assertEquals(1, results.count { it is TpmsClassification.Unknown })
        assertTrue(store.discoveredList().isEmpty())
        assertTrue(store.wheelMap().values.none { it.hasReading || it.isAlert })
    }

    @Test
    fun rawWalkerKeepsOrderAndDuplicatesAndDoesNotFallBackForPresentRaw() {
        val raw = bytes("04FF010001") + bytes("04FF020002") + bytes("04162A0103") +
            bytes("04162A0104") + bytes("0303A527") + bytes("03084149") +
            byteArrayOf(29, 0xFF.toByte(), 3, 0) + ByteArray(26) { it.toByte() } + bytes("00FFFF")
        val snapshot = ad(raw)
        raw.fill(0)
        val structures = snapshot.adStructures()
        assertEquals(7, structures.size)
        assertEquals(structures[2].uuid, structures[3].uuid)
        assertEquals(3, structures[2].payload.single().toInt())
        assertEquals(4, structures[3].payload.single().toInt())
        assertEquals(26, structures.last().payload.size)
        assertTrue(ad(bytes("07FF0A")).adStructures().single().truncated)
        assertTrue(ad(bytes("07FF0A")).adStructures().single().malformed)
        val fallback = RawBleAdvertisement("CA:FE:00:00:00:01", -40, null, emptyList(),
            listOf(0x004C to bytes("0215")), emptyList(), byteArrayOf())
        assertEquals(TpmsClassification.Unknown, classifyTpmsAdvertisement(fallback))
    }

    @Test
    fun registryDecodesProvenFramesAndRejectsCorruption() {
        fun read(raw: String, mac: String = "80:EA:CA:10:8A:78", enroll: TpmsEnrollments = TpmsEnrollments()) =
            classifyTpmsAdvertisement(ad(bytes(raw), mac), enroll) as TpmsClassification.VerifiedReading

        val tpmsii = read("13FF000180EACA108A78E36D000036F6FFFF5B01")
        assertEquals("80EACA108A78", tpmsii.nativeFullId)
        assertEquals("108A78", tpmsii.packet.sensorId)
        assertEquals(-25.06, tpmsii.temperatureC, 0.001)
        assertEquals(TpmsSensorStatus.LEAK, tpmsii.packet.status)
        val wod = read("0303B0FB12FFAC00D043520208DA001D10FF1100AF2206", "06:22:AF:00:11:FF")
        assertEquals(210.648f, wod.packet.pressureKpa, 0.001f)
        assertEquals(TpmsSensorStatus.INFLATE, wod.packet.status)
        val dj = read("0303E0FF0709444A54504D530FFF00001F1D014400CB0C3D5E4E8BE6", "0C:3D:5E:4E:8B:E6")
        assertEquals(223f, dj.packet.pressureKpa, 0.001f)
        assertTrue(classifyTpmsAdvertisement(ad(bytes("0303E0FF0709444A54504D530FFF00001F1D014400CA0C3D5E4E8BE6"),
            "0C:3D:5E:4E:8B:E6")) is TpmsClassification.DiagnosticCandidate)
        assertEquals(135.137f, read("0303A5270308425208FF281E1401558536").packet.pressureKpa, 0.01f)
        assertEquals(-20.0, read("0303A52703084B5908FF281EEC01558536").temperatureC, 0.001)
        assertEquals(67f, read("050854504D530CFF0200AF4500A7002D56A8B4030327A8").packet.pressureKpa, 0.001f)
        assertEquals(252.4f, read("11FF2808010350C8C40D0000000000000000").packet.pressureKpa, 0.001f)
        assertTrue(classifyTpmsAdvertisement(ad(bytes("0FFF2808010250C80000000000000000"))) is TpmsClassification.DiagnosticCandidate)
        val enrollment = TpmsEnrollments(teslaIds = setOf("80EACA108A78"), foboIds = setOf("80EACA108A78"),
            bthomeProfiles = mapOf("80EACA108A78" to PressureReference.GAUGE))
        assertEquals(290f, read("0BFF2B0201020A860148EA0B", enroll = enrollment).packet.pressureKpa, 0.001f)
        assertEquals(230f, read("07FF270100467CE6", enroll = enrollment).packet.pressureKpa, 0.001f)
        assertEquals(30.0, read("07162A01294600E6", enroll = enrollment).temperatureC, 0.001)
        assertEquals(230f, read("07162601294600E6", enroll = enrollment).packet.pressureKpa, 0.001f)
        val bthome = "0D16D2FC40015B02E60A04138A01"
        assertEquals(100.883f, read(bthome, enroll = enrollment).packet.pressureKpa, 0.001f)
        assertTrue(classifyTpmsAdvertisement(ad(bytes(bthome))) is TpmsClassification.DiagnosticCandidate)
        assertTrue(classifyTpmsAdvertisement(ad(bytes("0EFF96100000000000000000000000"))) is TpmsClassification.DiagnosticCandidate)
        val mixed = read("05FF4C00120213FF000180EACA108A78E36D000036F6FFFF5B01")
        assertEquals(tpmsii, mixed)
    }

    @Test
    fun diffAlignsFieldsByIdentityAcrossReorderingAndCaptureKeepsBytes() {
        val diff = TireDeflateDiff()
        val before = ad(bytes("02010605FF4C000215"))
        val during = ad(bytes("05FF4C000214020106"))
        val classification = TpmsClassification.DiagnosticCandidate("iBeacon", "Test")
        diff.record("session", TireTestPhase.BASELINE, before, 1, before.adStructures(), classification)
        diff.record("session", TireTestPhase.DEFLATE, during, 2, during.adStructures(), classification)
        diff.record("session", TireTestPhase.RESTORE, before, 3, before.adStructures(), classification)
        val result = diff.devices().single()
        assertEquals(3L, result.count)
        assertTrue(result.changes.single().contains("15 → 14 → 15 (raw 8/5/8)"))
        val frame = TpmsRawFrame(before, 1, 1, 1, before.adStructures(), classification, TireTestPhase.BASELINE)
        val hex = Regex(""""rawHex":"([0-9A-F]*)"""").find(frame.jsonLine("session", 1))!!.groupValues[1]
        assertArrayEquals(before.rawBytes, bytes(hex))
        assertTrue(frame.copy(ad = ad(null)).jsonLine("session", 1).contains(""""rawHex":null"""))
        assertTrue(frame.copy(ad = ad(byteArrayOf())).jsonLine("session", 1).contains(""""rawHex":"""""))
    }

    @Test
    fun strictRegistryRejectsIncompleteAndConflictingFamilies() {
        val tpms = bytes("000180EACA108A78E36D000036F6FFFF5B01")
        val name = field(8, bytes("4252"))
        val brUuid = field(3, bytes("A527"))
        val brMsd = field(0xFF, bytes("281E1401558536"))
        val fo = TpmsEnrollments(foboIds = setOf("80EACA108A78"))
        val positives = listOf(
            field(0xFF, tpms), name + brUuid + brMsd,
            bytes("050854504D530CFF0200AF4500A7002D56A8B4030327A8"),
        )
        assertTrue(positives.all { classifyTpmsAdvertisement(ad(it)) is TpmsClassification.VerifiedReading })
        val negatives = listOf(
            field(0xFF, tpms.copyOf(tpms.size - 1)),
            field(0xFF, tpms + byteArrayOf(0)),
            field(0xFF, tpms.copyOf().apply { this[14] = 0 }),
            field(0xFF, tpms.copyOf().apply { this[16] = 101 }),
            field(0xFF, tpms.copyOf().apply { this[8] = -1; this[11] = -1 }),
            brUuid + brMsd,
            name + brMsd,
            name + brUuid + field(0x16, bytes("A527281E1401558536")),
            bytes("050854504D530CFF0200AF4500A7002D56A8B4"),
            bytes("07FF27018A467CE6"),
            bytes("0716EE00294600E6"),
            bytes("0D16D2FC41015B02E60A04138A01"),
        )
        assertTrue(negatives.none { classifyTpmsAdvertisement(ad(it), fo) is TpmsClassification.VerifiedReading })
        val conflicting = field(0xFF, tpms) + field(0xFF, tpms.copyOf().apply { this[8] = 0 })
        assertTrue(classifyTpmsAdvertisement(ad(conflicting)) is TpmsClassification.DiagnosticCandidate)
    }

    @Test
    fun michelinFrameLayoutsAndMetadataMaintainPriorPressure() {
        val mac = "80:EA:CA:10:8A:78"
        val store = TpmsStateStore()
        for ((type, size, pressureOffset) in listOf(
            Triple(3, 14, 4), Triple(4, 14, 4), Triple(5, 14, 12), Triple(0x0C, 17, 4), Triple(0x0F, 17, 5),
        )) {
            val payload = ByteArray(size)
            payload[0] = 1
            payload[1] = type.toByte()
            if (type == 0x0F) {
                payload[2] = 0x9C.toByte()
                payload[3] = 0xFF.toByte()
                payload[4] = 200.toByte()
            } else {
                payload[2] = 80
                payload[3] = 200.toByte()
            }
            payload[pressureOffset] = 0xC4.toByte()
            payload[pressureOffset + 1] = 0x0D
            val input = field(0xFF, bytes("2808") + payload)
            val reading = classifyTpmsAdvertisement(ad(input, mac)) as TpmsClassification.VerifiedReading
            assertEquals(252.4f, reading.pressureKpa, 0.001f)
            assertEquals(if (type == 0x0F) -10.0 else 20.0, reading.temperatureC, 0.001)
            store.onPacket(reading.packet, 100)
            assertTrue(classifyTpmsAdvertisement(ad(field(0xFF, input.copyOfRange(2, input.size - 1)), mac))
                is TpmsClassification.DiagnosticCandidate)
        }
        for (type in listOf(2, 6)) {
            val metadata = bytes("280801") + byteArrayOf(type.toByte()) + ByteArray(10)
            val candidate = classifyTpmsAdvertisement(ad(field(0xFF, metadata), mac)) as TpmsClassification.DiagnosticCandidate
            assertTrue(store.markKnownSensorHeard(checkNotNull(candidate.knownSensorId), candidate.family, 200))
            assertEquals(2.524f, store.discoveredList().single().pressureBar, 0.001f)
            assertEquals(100L, store.discoveredList().single().seenAtMs)
            assertEquals(200L, store.discoveredList().single().lastHeardAtMs)
        }
    }

    @Test
    fun captureDrainsWholeLinesAndAccountsForPacketsThatExceedTheBudget() {
        val done = java.util.concurrent.CountDownLatch(1)
        var output: java.io.File? = null
        val snapshot = ad(bytes("05FF4C000215"))
        val frame = TpmsRawFrame(snapshot, 4, 0, 11, snapshot.adStructures(),
            classifyTpmsAdvertisement(snapshot), TireTestPhase.BASELINE)
        val budget = (frame.copy(seq = 1).jsonLine("x".repeat(36), 10) + "\n").toByteArray().size.toLong()
        val capture = TpmsCapture(tempFolder.newFolder(), 10, { file, _ ->
            output = file
            done.countDown()
        }, byteBudget = budget)
        repeat(3) { capture.record(frame) }
        capture.finish("bluetooth_off")
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val lines = checkNotNull(output).readLines()
        assertEquals(2, lines.size)
        val written = org.json.JSONObject(lines[0])
        val summary = org.json.JSONObject(lines[1])
        assertEquals(1L, written.getLong("seq"))
        assertEquals("05FF4C000215", written.getString("rawHex"))
        assertEquals(3, summary.getInt("received"))
        assertEquals(3, summary.getInt("serialized"))
        assertEquals(1, summary.getInt("written"))
        assertEquals(2, summary.getInt("dropped"))
        assertEquals(2, summary.getInt("missingSeqCount"))
        assertEquals("bluetooth_off", summary.getString("finishReason"))
    }

    @Test
    fun deterministicRawFuzzNeverThrows() {
        val random = Random(40)
        repeat(2_000) {
            val snapshot = ad(random.nextBytes(random.nextInt(0, 260)))
            classifyTpmsAdvertisement(snapshot)
        }
    }
}
