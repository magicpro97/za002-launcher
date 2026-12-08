package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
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

    /** A real VietMap reverse reply (key stripped), as captured from maps.vietmap.vn/api/reverse/v3. */
    private val vietMapReply = """
        [{"lat":21.0285,"lng":105.8542,"distance":0.00030668613551526635,
        "address":"Phường Lý Thái Tổ,Quận Hoàn Kiếm,Thành Phố Hà Nội","name":"17 Trần Nguyên Hãn",
        "display":"17 Trần Nguyên Hãn Phường Lý Thái Tổ,Quận Hoàn Kiếm,Thành Phố Hà Nội",
        "boundaries":[{"type":2,"id":853259,"name":"Lý Thái Tổ","prefix":"Phường","full_name":"Phường Lý Thái Tổ"},
        {"type":1,"id":1291,"name":"Hoàn Kiếm","prefix":"Quận","full_name":"Quận Hoàn Kiếm"},
        {"type":0,"id":11,"name":"Hà Nội","prefix":"Thành Phố","full_name":"Thành Phố Hà Nội"}],
        "categories":[],"entry_points":[]}]
    """.trimIndent()

    @Test
    fun vietMapDisplayGetsItsBoundarySeparators() {
        // Street and ward arrive glued, and every comma is missing its space.
        assertEquals(
            "17 Trần Nguyên Hãn, Phường Lý Thái Tổ, Quận Hoàn Kiếm, Thành Phố Hà Nội",
            parseVietMapAddress(vietMapReply),
        )
        assertEquals(VIETMAP, resolveAddress("fake-key") { 200 to vietMapReply }.hit?.provider)
        // An empty array or a missing display is a miss, not a crash and not a blank line.
        assertNull(parseVietMapAddress("[]"))
        assertNull(parseVietMapAddress("""[{"display":""}]"""))
        assertNull(parseVietMapAddress("not json"))
    }

    @Test
    fun vietMapFallsBackToNominatimWhenItThrowsOrAnswersEmpty() {
        val asked = mutableListOf<String>()
        // Throws: the next provider must still be tried.
        val hit = resolveAddress("fake-key") { provider ->
            asked += provider
            if (provider == VIETMAP) throw IOException("connection reset") else 200 to """{"display_name":"Đường Bạch Đằng, Hải Châu, Đà Nẵng"}"""
        }
        assertEquals(AddressHit(NOMINATIM, "Đường Bạch Đằng, Hải Châu, Đà Nẵng"), hit.hit)
        assertEquals(listOf(VIETMAP, NOMINATIM), asked)

        // 200 with an empty array: empty display, so Nominatim answers.
        asked.clear()
        val empty = resolveAddress("fake-key") { provider ->
            asked += provider
            if (provider == VIETMAP) 200 to "[]" else 200 to """{"display_name":"12 Lê Lợi, Hải Châu"}"""
        }
        assertEquals(NOMINATIM, empty.hit?.provider)
        assertEquals("12 Lê Lợi, Hải Châu", empty.hit?.address)

        // Both down: no address, which the pane prints as a dash.
        assertNull(resolveAddress("fake-key") { 0 to null }.hit)
    }

    @Test
    fun missingKeySkipsVietMapEntirely() {
        assertEquals(listOf(NOMINATIM), providerOrder(""))
        assertEquals(listOf(NOMINATIM), providerOrder("   "))
        assertEquals(listOf(VIETMAP, NOMINATIM), providerOrder("fake-key"))

        val asked = mutableListOf<String>()
        val hit = resolveAddress("") { provider ->
            asked += provider
            200 to """{"display_name":"Đường Bạch Đằng, Hải Châu, Đà Nẵng"}"""
        }
        assertEquals(listOf(NOMINATIM), asked)
        assertEquals(AddressHit(NOMINATIM, "Đường Bạch Đằng, Hải Châu, Đà Nẵng"), hit.hit)
    }

    @Test
    fun cacheKeyCarriesTheAnsweringProvider() {
        val dir = Files.createTempDirectory("address-cache").toFile()
        try {
            val cache = AddressCache(dir.resolve("cells"))
            val cell = gridCell(21.0285, 105.8542)
            // Same cell, different provider: a VietMap name never masquerades as a Nominatim one.
            cache.put("$VIETMAP:$cell", "17 Trần Nguyên Hãn, Phường Lý Thái Tổ")
            assertEquals("17 Trần Nguyên Hãn, Phường Lý Thái Tổ", cache.get("$VIETMAP:$cell"))
            assertNull(cache.get("$NOMINATIM:$cell"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failureMessageNamesTheSourceThatFailed() {
        // One source down: say which, and what answered instead — the status when there is one.
        assertEquals(
            "VietMap lỗi (401) — dùng Nominatim",
            addressErrorText(AddressOutcome(AddressHit(NOMINATIM, "12 Lê Lợi"), mapOf(VIETMAP to 401))),
        )
        // Timeout (0) and an empty 200 have no status worth printing.
        assertEquals(
            "VietMap lỗi — dùng Nominatim",
            addressErrorText(AddressOutcome(AddressHit(NOMINATIM, "12 Lê Lợi"), mapOf(VIETMAP to 0))),
        )
        assertEquals(
            "VietMap lỗi — dùng Nominatim",
            addressErrorText(AddressOutcome(AddressHit(NOMINATIM, "12 Lê Lợi"), mapOf(VIETMAP to 200))),
        )
        // Both down: one plain hint, no provider noise.
        assertEquals(
            "Không lấy được địa chỉ (kiểm tra mạng hoặc API key)",
            addressErrorText(AddressOutcome(null, mapOf(VIETMAP to 0, NOMINATIM to 0))),
        )
        // Everything worked: no toast, which is the common case while driving.
        assertNull(addressErrorText(AddressOutcome(AddressHit(VIETMAP, "12 Lê Lợi"), emptyMap())))
    }

    @Test
    fun toastGateAllowsOnePerMessagePerMinute() {
        val gate = AddressToastGate()
        assertTrue("first time shows", gate.shouldShow("a", 0))
        assertFalse("same message inside the window is dropped", gate.shouldShow("a", 59_999))
        assertTrue("the window is per message, not global", gate.shouldShow("b", 30_000))
        assertFalse("the alternating message cannot flash either", gate.shouldShow("b", 60_000))
        assertTrue("a minute later the same message speaks again", gate.shouldShow("a", 60_000))
        assertTrue("and the other one as well", gate.shouldShow("b", 90_001))
    }

    @Test
    fun goongLimitIsANumberOrNothing() {
        assertEquals(
            SpeedLimit(50, null, GOONG),
            parseGoongSpeedLimit("""{"max_speed":50,"name":"Trần Phú","distance":12}"""),
        )
        // The reverse figure rides along only when the reply carries one.
        assertEquals(
            SpeedLimit(60, 50, GOONG),
            parseGoongSpeedLimit("""{"max_speed":60,"re_speed":50}"""),
        )
        // No limit, zero limit, and a 401 body are all "no number" — the pane prints a dash.
        assertNull(parseGoongSpeedLimit("{}"))
        assertNull(parseGoongSpeedLimit("""{"max_speed":0}"""))
        assertNull(parseGoongSpeedLimit("""{"errors":{"message":["Unauthorized access!"]}}"""))
        assertNull(parseGoongSpeedLimit("not json"))
    }

    @Test
    fun goongOnlyToastsOnFailure() {
        assertNull(goongErrorText(200))
        assertEquals("Goong chưa bật Speed Limit", goongErrorText(401))
        assertEquals("Goong chưa bật Speed Limit", goongErrorText(403))
        assertEquals("Goong lỗi — chưa có giới hạn tốc độ", goongErrorText(0))
        assertEquals("Goong lỗi — chưa có giới hạn tốc độ", goongErrorText(500))
    }

    @Test
    fun speedLimitLineIsADashNotAZero() {
        assertEquals("Giới hạn 50", speedLimitText(50))
        assertEquals("Giới hạn \u2014", speedLimitText(null))
    }
}
