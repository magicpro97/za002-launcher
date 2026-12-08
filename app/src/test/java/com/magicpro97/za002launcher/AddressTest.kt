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
    fun speedTextIsEmptyRatherThanADash() {
        assertEquals("0 Km/h", speedText(0))
        assertEquals("88 Km/h", speedText(88))
        assertEquals("", speedText(null))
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
            SpeedLimit(50, GOONG),
            parseGoongSpeedLimit("""{"max_speed":50,"name":"Trần Phú","distance":12}"""),
        )
        assertEquals(
            SpeedLimit(60, GOONG),
            parseGoongSpeedLimit("""{"max_speed":60,"re_speed":50}"""),
        )
        // No limit, zero limit, and a 401 body are all "no number" — the pane draws nothing.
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

    /** A real Valhalla trace_attributes reply, trimmed to the fields the app asks for. */
    @Test
    fun valhallaTakesTheEdgeUnderTheFix() {
        val reply = """
            {"units":"kilometers","edges":[
              {"speed_limit":50,"names":["Phố Thượng Đình"]},
              {"speed_limit":60,"names":["Đường Cầu Giấy"]}]}
        """.trimIndent()
        // The last edge is the one under the fix.
        assertEquals(SpeedLimit(60, VALHALLA), parseValhallaSpeedLimit(reply))
        // A null limit on the last edge falls back to the edge before it.
        assertEquals(
            SpeedLimit(40, VALHALLA),
            parseValhallaSpeedLimit("""{"edges":[{"speed_limit":40},{"speed_limit":null}]}"""),
        )
        // No edge, all-null edges and junk are all "no number".
        assertNull(parseValhallaSpeedLimit("""{"edges":[]}"""))
        assertNull(parseValhallaSpeedLimit("""{"edges":[{"speed_limit":null}]}"""))
        assertNull(parseValhallaSpeedLimit("""{"error_code":444,"error":"snap failed"}"""))
        assertNull(parseValhallaSpeedLimit("not json"))
        assertEquals(2, valhallaEdgeCount(reply))
        assertEquals(0, valhallaEdgeCount("""{"error_code":444}"""))
    }

    @Test
    fun tomtomTakesTheLastLimitAndKeepsRecommendedLabelled() {
        // Real reply shape, captured from api.tomtom.com/snapToRoads/1 for Quan Hoa, Hanoi.
        assertEquals(
            SpeedLimit(30, TOMTOM),
            parseTomTomSpeedLimit(
                """{"route":[{"properties":{"id":"x","speedLimits":
                   {"value":30,"unit":"kmph","type":"Maximum"},
                   "address":{"roadName":"Phố Quan Hoa"}}}]}""",
            ),
        )
        // Two elements (Đinh Tiên Hoàng then Trần Nguyên Hãn): the road under the fix is the last one.
        assertEquals(
            SpeedLimit(30, TOMTOM),
            parseTomTomSpeedLimit(
                """{"route":[
                   {"properties":{"speedLimits":{"value":50,"unit":"kmph","type":"Maximum"}}},
                   {"properties":{"speedLimits":{"value":30,"unit":"kmph","type":"Maximum"}}}]}""",
            ),
        )
        // A null limit on the last element falls back to the one before it.
        assertEquals(
            SpeedLimit(50, TOMTOM),
            parseTomTomSpeedLimit(
                """{"route":[
                   {"properties":{"speedLimits":{"value":50,"unit":"kmph","type":"Maximum"}}},
                   {"properties":{"speedLimits":null}}]}""",
            ),
        )
        // Only a Recommended limit: shown, but labelled so the log says which kind it is.
        assertEquals(
            SpeedLimit(70, TOMTOM_RECOMMENDED),
            parseTomTomSpeedLimit(
                """{"route":[{"properties":{"speedLimits":
                   {"value":70,"unit":"kmph","type":"Recommended"}}}]}""",
            ),
        )
        // No route, no limit, an mph value and junk are all "no number".
        assertNull(parseTomTomSpeedLimit("""{"route":[]}"""))
        assertNull(parseTomTomSpeedLimit("""{"route":[{"properties":{"speedLimits":null}}]}"""))
        assertNull(parseTomTomSpeedLimit("""{"route":[{"properties":{}}]}"""))
        assertNull(
            parseTomTomSpeedLimit(
                """{"route":[{"properties":{"speedLimits":{"value":45,"unit":"mph","type":"Maximum"}}}]}""",
            ),
        )
        assertNull(parseTomTomSpeedLimit("""{"detailedError":{"code":"INVALID_REQUEST"}}"""))
        assertNull(parseTomTomSpeedLimit("not json"))
    }

    /** TomTom leads the chain only when its key exists; otherwise free Valhalla does. */
    @Test
    fun sourceOrderFollowsTheAvailableKeys() {
        val directory = Files.createTempDirectory("speed-order").toFile()
        try {
            val log = AppLog(directory)
            assertEquals(
                listOf(TOMTOM, VALHALLA),
                speedLimitSources(goongKey = "", tomtomKey = "key", log = log).map { it.id },
            )
            assertEquals(
                listOf(VALHALLA, GOONG),
                speedLimitSources(goongKey = "key", tomtomKey = "", log = log).map { it.id },
            )
            assertEquals(
                listOf(TOMTOM, VALHALLA, GOONG),
                speedLimitSources(goongKey = "key", tomtomKey = "key", log = log).map { it.id },
            )
            assertEquals(
                listOf(VALHALLA),
                speedLimitSources(goongKey = "", tomtomKey = "", log = log).map { it.id },
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun shapeIsTwoPointsAboutTwentyMetresApart() {
        // No trace, no bearing: a point 20 m south of the fix, then the fix itself.
        val shape = traceShape(21.0305, 105.8010, null, emptyList())
        assertEquals(2, shape.size)
        assertEquals(21.0305, shape[1].lat, 0.000001)
        assertEquals(105.8010, shape[1].lon, 0.000001)
        assertEquals(20.0, metersBetween(shape[0], shape[1]), 0.5)
        // A live previous fix is used as-is, oldest first.
        val previous = LatLng(21.0300, 105.8005)
        assertEquals(listOf(previous, LatLng(21.0305, 105.8010)), traceShape(21.0305, 105.8010, 90.0, listOf(previous)))
        // Without one, the synthetic point follows the bearing's reverse.
        val east = traceShape(21.0305, 105.8010, 90.0, emptyList())
        assertTrue("heading east, the earlier point is to the west", east[0].lon < east[1].lon)
    }

    @Test
    fun speedLimitLineIsEmptyRatherThanADash() {
        assertEquals("Giới hạn 50", speedLimitText(50))
        assertEquals("", speedLimitText(null))
    }
}
