package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationRequestPolicyTest {
    @Test fun replayAttemptsOnTheSameQuantizedLogPositions() {
        val rows = checkNotNull(javaClass.getResourceAsStream("/automotive/item43-network-replay.tsv"))
            .bufferedReader().use { reader ->
                reader.readLines().filterNot { it.startsWith("#") }.map { row ->
                    val (at, kind, lat, lon, missing) = row.split('\t')
                    Replay(at.toLong(), kind, LatLng(16.0 + lat.toInt() / 1000.0, lon.toInt() / 1000.0), missing == "1")
                }
            }
        val addressGate = LocationRequestGate(20_000, 50.0)
        val speedGate = LocationRequestGate(10_000, 45.0)
        val resolved = mutableSetOf<String>()
        val speed = SpeedLimitCache()
        val baselineAddress = rows.count { it.provider == "geocoder" }
        val baselineSpeed = rows.size - baselineAddress
        var newAddress = 0
        var newSpeed = 0
        for (row in rows) {
            val key = gridCell(row.fix.lat, row.fix.lon)
            if (row.provider == "geocoder") {
                if (key !in resolved && addressGate.admit(row.fix, row.at, true)) {
                    resolved += key
                    newAddress++
                }
            } else if (speedGate.admit(row.fix, row.at, true) && !speed.read(key, row.at).first) {
                val value = if (row.noLimit) null else SpeedLimit(50, VALHALLA)
                speed.record(key, row.at, value, 200)
                newSpeed++
            }
        }
        println("Network replay: geocoder $baselineAddress -> $newAddress; Valhalla $baselineSpeed -> $newSpeed")
        assertEquals(753, baselineAddress)
        assertEquals(610, baselineSpeed)
        assertTrue(newAddress * 2 <= baselineAddress)
        assertTrue(newSpeed * 2 <= baselineSpeed)
    }

    @Test fun parkedAfterBootstrapDoesNotRetryEvenWithGpsJitter() {
        for (gate in listOf(LocationRequestGate(20_000, 50.0), LocationRequestGate(10_000, 45.0))) {
            assertTrue(gate.admit(LatLng(16.0, 0.0), 0, false))
            repeat(120) { index ->
                assertFalse(gate.admit(LatLng(16.001, 0.001), 60_000L * (index + 1), false))
            }
            assertTrue(gate.admit(LatLng(16.001, 0.001), 8_000_000, true))
        }
    }

    @Test fun missingSpeedLimitBacksOffAndEvictsOldSegments() {
        val cache = SpeedLimitCache()
        cache.record("A", 0, null, 200)
        assertEquals(true to null, cache.read("A", 59_999))
        assertFalse(cache.read("A", 60_000).first)
        cache.record("A", 60_000, null, 200)
        assertTrue(cache.read("A", 179_999).first)
        assertFalse(cache.read("A", 180_000).first)
        repeat(256) { cache.record("segment$it", 200_000, null, 200) }
        assertFalse(cache.read("A", 0).first)
    }

    private data class Replay(val at: Long, val provider: String, val fix: LatLng, val noLimit: Boolean)
}
