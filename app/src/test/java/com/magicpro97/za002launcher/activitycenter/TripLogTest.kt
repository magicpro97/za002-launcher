package com.magicpro97.za002launcher.activitycenter

import com.magicpro97.za002launcher.domain.DrivingSample
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class TripLogTest {
    @get:Rule val temp = TemporaryFolder()
    private val logs by lazy { temp.newFolder("logs") }
    private val reports by lazy { temp.newFolder("reports") }
    private val downloads = object : TripReports {
        override fun entries() = reports.listFiles().orEmpty().filter { it.nameWithoutExtension.toLongOrNull() != null }
            .map { TripFile(it.lastModified(), 0, it::delete) }
        override fun publish(name: String, bytes: ByteArray) = File(reports, name).writeBytes(bytes)
    }
    private val rows = List(10) { TripSample(it * 1000L, 1700000000000 + it * 1000L, "D", 36) }

    @Test fun linesAreIndependentlyReadableWithOptionalSensors() {
        val store = TripStorage(logs, downloads) { TRIP_RESERVE + 4096 }
        store.write(rows.first())
        val file = logs.listFiles()!!.single()
        assertTrue(file.name.matches(Regex("[0-9]{8}\\.jsonl")))
        assertTrue(file.readText().endsWith("\n"))
        store.write(rows[1].copy(volts = 13.8f, pressures = listOf(230, 231, 229, 0)))
        val (a, b) = file.readLines().map { JSONObject(it) }
        assertEquals(setOf("e", "t", "g", "s"), a.keys().asSequence().toSet())
        assertEquals(1000L, b.getLong("e"))
        assertEquals(rows[1].epoch, b.getLong("t"))
        assertEquals("D", b.getString("g"))
        assertEquals(36, b.getInt("s"))
        assertEquals(13.8, b.getDouble("v12"), 0.001)
        assertEquals("[230,231,229,0]", b.getJSONArray("tp").toString())
    }

    @Test fun integratesOneSecondPerSampleAndPublishesSummary() {
        val trip = requireNotNull(summarizeTrip(rows))
        val store = TripStorage(logs, downloads) { TRIP_RESERVE + 4096 }
        store.write(trip)
        val summary = JSONObject(File(reports, "1700000000000.json").readText())
        assertEquals(0.1, summary.getDouble("km"), 0.0)
        assertEquals(10 / 60.0, summary.getDouble("minutes"), 0.00001)
        assertEquals(1700000000000L, summary.getLong("start"))
        assertEquals(1700000010000L, summary.getLong("end"))
        assertEquals(0L, summary.getLong("startElapsed"))
        assertEquals(10000L, summary.getLong("endElapsed"))
        assertEquals(36, summary.getInt("maxSpeed"))
        assertEquals(36.0, summary.getDouble("avgSpeed"), 0.0)
        assertEquals(0, summary.getInt("canDrops"))
        assertTrue(summary.has("appVersion"))
        assertTrue(summary.has("v12Min") && summary.isNull("v12Min"))
        assertEquals("[0,0,0,0]", summary.getJSONArray("tpMax").toString())
    }

    @Test fun extremaIgnoreMissingSensorsAndGapsDoNotAddDistance() {
        val samples = listOf(
            rows[0].copy(volts = 13.8f, pressures = listOf(230, 0, 225, 0)),
            rows[5],
            rows[9].copy(elapsed = 11000, speed = 108, volts = 11.8f, pressures = listOf(220, 210, 0, 0)),
        )
        val json = requireNotNull(summarizeTrip(samples)).json(196)
        assertEquals(0.05, json.getDouble("km"), 0.0)
        assertEquals(1, json.getInt("canDrops"))
        assertEquals(11.8, json.getDouble("v12Min"), 0.001)
        assertEquals(13.8, json.getDouble("v12Max"), 0.001)
        assertEquals("[220,210,225,0]", json.getJSONArray("tpMin").toString())
        assertEquals("[230,210,225,0]", json.getJSONArray("tpMax").toString())
        assertEquals(196, json.getInt("appVersion"))
    }

    private val tracker = TripTracker()
    private var logged = 0
    private fun tick(t: Long, gear: String = "D", speed: Int = 36, frameTime: Long = t) =
        tracker.tick(t, DrivingSample(gear, speed, gear == "P", frameTime)) {
            logged++
            TripSample(t, t, it.gear, it.speedKmh)
        }

    @Test fun thresholdIsAppliedBeforeRoundingAndTimeoutIsStrict() {
        repeat(5) { tick(it * 1000L, speed = if (it == 0) 35 else 36) }
        assertNull(tick(64001, frameTime = 4000))
        assertFalse(tracker.active)
        repeat(5) { tick(65000 + it * 1000L) }
        assertNull(tick(129000, frameTime = 69000))
        assertTrue(tracker.active)
        val trip = requireNotNull(tick(129001, frameTime = 69000))
        assertEquals(0.05, trip.km, 0.0)
        assertEquals(1, trip.canDrops)
        assertEquals(10, logged)
    }

    @Test fun parkMustBeContinuousAndShortParkIsNotADrop() {
        repeat(5) { tick(it * 1000L) }
        for (i in 5..34) assertNull(tick(i * 1000L, "P", 0))
        tick(35000, "P", 1)
        for (i in 36..65) assertNull(tick(i * 1000L, "P", 0))
        assertEquals(0, requireNotNull(tick(66000, "P", 0)).canDrops)
        assertEquals(6, logged)
        assertFalse(tracker.active)
    }

    @Test fun reconnectCountsEachOutageOnceAndSplitsAfterSixtySeconds() {
        repeat(5) { tick(it * 1000L) }
        for (i in 5..15) tick(i * 1000L, frameTime = 4000)
        tick(16000)
        val trip = requireNotNull(tick(77000))
        assertEquals(2, trip.canDrops)
        assertEquals(6L, trip.seconds)
        assertTrue(tracker.active)
    }

    @Test fun pruneOldestAcrossBothFoldersAndPreserveUnrelatedFiles() {
        val old = File(reports, "123.json").apply { writeText("12345"); setLastModified(10000) }
        val newer = File(logs, "20260101.jsonl").apply { writeText("12345") }
        val unrelated = File(reports, "other.json").apply { writeText("safe") }
        val store = TripStorage(logs, downloads) { TRIP_RESERVE + 1 - old.length() }
        assertEquals(5L, tripBytesToFree(TRIP_RESERVE - 4, 0, 1, true))
        assertTrue(store.prune(1, true))
        assertFalse(old.exists())
        assertTrue(newer.exists() && unrelated.exists())
    }

    @Test fun logCapOnlyDeletesLogsAndAccountsForPendingAppend() {
        val report = File(reports, "123.json").apply { writeText("abc"); setLastModified(10000) }
        val log = File(logs, "20260101.jsonl")
        RandomAccessFile(log, "rw").use { it.setLength(TRIP_LIMIT) }
        val store = TripStorage(logs, downloads) { TRIP_RESERVE + 4096 }
        assertTrue(store.prune(1, true))
        assertFalse(log.exists())
        assertTrue(report.exists())
    }
}
