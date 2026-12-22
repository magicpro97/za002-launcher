package com.magicpro97.za002launcher.domain

import com.magicpro97.za002launcher.data.LatLng
import com.magicpro97.za002launcher.data.SpeedLimit
import com.magicpro97.za002launcher.data.TOMTOM
import com.magicpro97.za002launcher.data.VALHALLA
import com.magicpro97.za002launcher.data.gridCell
import com.magicpro97.za002launcher.data.resolveAddress
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
            } else if (speedGate.admit(row.fix, row.at, true) && !speed.read("$VALHALLA:$key", row.at).first) {
                val value = if (row.noLimit) null else SpeedLimit(50, VALHALLA)
                speed.record("$VALHALLA:$key", row.at, value, 200)
                newSpeed++
            }
        }
        println("Network replay: geocoder $baselineAddress -> $newAddress; Valhalla $baselineSpeed -> $newSpeed")
        assertEquals(753, baselineAddress)
        assertEquals(610, baselineSpeed)
        assertTrue("Geocoder reduction >= 50%: $baselineAddress -> $newAddress", newAddress * 2 <= baselineAddress)
        assertTrue("Valhalla reduction >= 50%: $baselineSpeed -> $newSpeed", newSpeed * 2 <= baselineSpeed)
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

    @Test fun unknownSpeedRequiresTwoConsecutiveAccurateMovingGpsFixes() {
        val motion = GpsMotionFilter()
        // Initial fix + single noisy jump do not count as sustained motion.
        assertFalse(motion.update(LatLng(16.0500, 108.2000), accuracyM = 8f, gpsSpeedMs = 0f))
        assertFalse(motion.update(LatLng(16.0504, 108.2000), accuracyM = 8f, gpsSpeedMs = null))
        // Stationary / jitter returns to 0 consecutive moves.
        assertFalse(motion.update(LatLng(16.05041, 108.2000), accuracyM = 8f, gpsSpeedMs = 0.2f))
        // Two consecutive accurate moving fixes admit motion.
        assertFalse(motion.update(LatLng(16.0509, 108.2000), accuracyM = 8f, gpsSpeedMs = null))
        assertTrue(motion.update(LatLng(16.0514, 108.2000), accuracyM = 8f, gpsSpeedMs = null))
        // Poor accuracy immediately revokes motion.
        assertFalse(motion.update(LatLng(16.0520, 108.2000), accuracyM = 55f, gpsSpeedMs = 10f))
    }

    @Test fun missingSpeedLimitBacksOffRespectsRetryAfterAndIsolatesPerProviderLru() {
        val cache = SpeedLimitCache()
        // Valhalla 2xx maxspeed=null backoff: 60 s -> 120 s -> 240 s -> 480 s -> 900 s cap.
        cache.record("$VALHALLA:A", 0, null, 200)
        assertEquals(true to null, cache.read("$VALHALLA:A", 59_999))
        assertFalse(cache.read("$VALHALLA:A", 60_000).first)
        cache.record("$VALHALLA:A", 60_000, null, 200)
        assertTrue(cache.read("$VALHALLA:A", 179_999).first)
        assertFalse(cache.read("$VALHALLA:A", 180_000).first)
        cache.record("$VALHALLA:A", 180_000, null, 200)
        cache.record("$VALHALLA:A", 420_000, null, 200)
        cache.record("$VALHALLA:A", 900_000, null, 200)
        assertTrue(cache.read("$VALHALLA:A", 1_799_999).first)
        assertFalse(cache.read("$VALHALLA:A", 1_800_000).first)

        // HTTP 429 honors clamped Retry-After (15 s..300 s).
        cache.record("$VALHALLA:RL", 10_000, null, 429, retryAfterSec = 90)
        assertTrue(cache.read("$VALHALLA:RL", 99_999).first)
        assertFalse(cache.read("$VALHALLA:RL", 100_000).first)

        // Transport / 5xx backoff starts at 15 s.
        cache.record("$VALHALLA:ERR", 10_000, null, 503)
        assertTrue(cache.read("$VALHALLA:ERR", 24_999).first)
        assertFalse(cache.read("$VALHALLA:ERR", 25_000).first)

        // Per-provider 256 LRU: filling Valhalla does not evict TomTom entries.
        cache.record("$TOMTOM:KEEP", 200_000, SpeedLimit(60, TOMTOM), 200)
        repeat(256) { cache.record("$VALHALLA:segment$it", 200_000, null, 200) }
        assertFalse(cache.read("$VALHALLA:A", 200_000).first)
        assertEquals(true to SpeedLimit(60, TOMTOM), cache.read("$TOMTOM:KEEP", 200_000))
    }

    @Test fun resolveAddressPropagatesCancellationException() {
        assertThrows(CancellationException::class.java) {
            resolveAddress(apiKey = "k", useAndroidGeocoder = true) {
                throw CancellationException("lifecycle cancelled")
            }
        }
    }

    private data class Replay(val at: Long, val provider: String, val fix: LatLng, val noLimit: Boolean)
}
