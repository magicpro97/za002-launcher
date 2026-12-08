package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

/** Guards the address cache grid, the address miss rule, the speed line and the session pick. */
class AddressTest {

    @Test
    fun fixesWithinOneCellShareACacheKey() {
        // ~45 m apart: same 0.001° cell, so one Nominatim request covers both.
        val a = gridCell(16.0500, 108.2000)
        val b = gridCell(16.0504, 108.2004)
        assertEquals(a, b)
        // ~170 m north: another cell, so it must fetch again.
        assertNotEquals(a, gridCell(16.0515, 108.2000))
        // Negative coordinates must not collapse onto cell 0 by truncation towards zero.
        assertNotEquals(gridCell(-0.0009, 0.0), gridCell(0.0009, 0.0))
    }

    @Test
    fun addressCacheMissesThenHits() {
        val dir = Files.createTempDirectory("address-cache").toFile()
        try {
            val cache = AddressCache(dir.resolve("cells"))
            val cell = gridCell(16.05, 108.20)
            assertNull("empty cache is a miss", cache.get(cell))
            cache.put(cell, "Đường Bạch Đằng, Hải Châu, Đà Nẵng")
            assertEquals("Đường Bạch Đằng, Hải Châu, Đà Nẵng", cache.get(cell))
            // A different cell stays a miss: the grid, not the directory, is the key.
            assertNull(cache.get(gridCell(16.0515, 108.20)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun speedTextPrintsADashNotAZero() {
        assertEquals("0 Km/h", speedText(0))
        assertEquals("88 Km/h", speedText(88))
        assertEquals("\u2014 Km/h", speedText(null))
    }

    @Test
    fun sessionPickPrefersThePlayingOne() {
        assertNull(pickSession(emptyList()))
        val only = SessionInfo(0, "Spotify", "Track", playing = false, lastActive = 5)
        assertEquals(only, pickSession(listOf(only)))
        // Paused Spotify moved last, but the radio is the one making sound: radio wins.
        val spotify = SessionInfo(0, "Spotify", "Track", playing = false, lastActive = 900)
        val radio = SessionInfo(1, "Radio", null, playing = true, lastActive = 100)
        assertEquals(radio, pickSession(listOf(spotify, radio)))
        // Nothing playing: the most recently active session is the best guess.
        val older = SessionInfo(0, "Spotify", "A", playing = false, lastActive = 100)
        val newer = SessionInfo(1, "YouTube Music", "B", playing = false, lastActive = 900)
        assertEquals(newer, pickSession(listOf(older, newer)))
    }
}
