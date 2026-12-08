package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the probe's pure parts: the Settings dump parser, the change diff (no repeated values),
 * the line formats and the frame hex. The observer/AIDL wiring is exercised on the emulator.
 */
class CarProbeTest {

    @Test
    fun deltaKeepsOnlyChangedAndNewKeys() {
        val before = mapOf("car_door_reminder" to "0", "key_can_gear" to "101", "gone" to "1")
        val after = mapOf("car_door_reminder" to "1", "key_can_gear" to "101", "fresh" to "7")
        assertEquals(
            mapOf("car_door_reminder" to "1", "fresh" to "7"),
            settingsDelta(before, after),
        )
        assertTrue(settingsDelta(emptyMap(), emptyMap()).isEmpty())
    }

    @Test
    fun settingsLineNamesNamespaceAndCutsTheValue() {
        val long = "t".repeat(PROBE_VALUE_MAX + 20)
        val line = probeSettingsLine("system", "car_door_reminder", long)
        assertEquals("settings ns=system key=car_door_reminder value=${"t".repeat(PROBE_VALUE_MAX)}", line)
        assertTrue(probeSettingsLine("global", "k", "v").startsWith("settings ns=global key=k value=v"))
    }

    @Test
    fun headerCarriesVersionAndBoot() {
        assertEquals(
            "chunk begin version=0.1 boot=2026-12-08T03:00:00Z",
            probeHeaderLine("0.1", "2026-12-08T03:00:00Z"),
        )
    }

    @Test
    fun byteFrameIsHexWithLengthAndGap() {
        val bytes = byteArrayOf(0x02, 0x0F, -1)
        assertEquals("020fff", hexFrame(bytes))
        assertEquals("frame kind=byte len=3 sinceMs=-1 data=020fff", probeFrameLine("byte", 3, -1, hexFrame(bytes)))
        assertEquals("frame kind=string len=2 sinceMs=2000 data=OK", probeFrameLine("string", 2, 2000, "OK"))
    }

    @Test
    fun longFrameIsCutAndMarked() {
        val huge = ByteArray(PROBE_FRAME_MAX) { 0x41 }
        val hex = hexFrame(huge)
        assertEquals(PROBE_FRAME_MAX + 3, hex.length)
        assertTrue(hex.endsWith("..."))
    }

    @Test
    fun onlyCarRelevantPropsSurviveTheFilter() {
        val dump = "persist.vendor.cem.cardoor1=1\npersist.sys.timezone=Asia/Ho_Chi_Minh\n" +
            "[init.svc.zygote]: [running]\n[ro.build.version.sdk]: [36]\nmalformed\n"
        assertEquals(
            listOf(
                "persist.vendor.cem.cardoor1=1",
                "persist.sys.timezone=Asia/Ho_Chi_Minh",
                "init.svc.zygote=running",
            ),
            selectProps(dump),
        )
        assertTrue(selectProps(null).isEmpty())
    }

    @Test
    fun probeLinesNameTheSourceAndCutTheUrl() {
        assertEquals("app net=wifi", appNetLine(wifi = true, cellular = false))
        assertEquals("app net=mobile", appNetLine(wifi = false, cellular = true))
        assertEquals("app net=none", appNetLine(wifi = false, cellular = false))
        assertEquals("app http status=200 latencyMs=630", appHttpLine(200, 630))
        assertEquals(
            "weather perm coarse=true fine=false providersAllowed=gps,network locationEnabled=1",
            weatherPermLine(coarse = true, fine = false, providers = "gps,network", locationEnabled = true),
        )
        assertEquals(
            "weather ok city=Đà Nẵng temp=27°C source=network latencyMs=812",
            weatherOkLine("Đà Nẵng", "27°C", "network", 812),
        )
    }

    @Test
    fun failuresCarryTheExceptionAndTheCutUrl() {
        val url = "https://api.open-meteo.com/v1/forecast?" + "x".repeat(200)
        val weather = weatherFailLine(java.net.UnknownHostException("api.open-meteo.com"), url)
        assertTrue(weather.startsWith("weather failed java.net.UnknownHostException: api.open-meteo.com url="))
        assertEquals(
            "weather failed java.net.UnknownHostException: api.open-meteo.com url=".length + 120,
            weather.length,
        )
        val http = appHttpFailLine(java.net.SocketTimeoutException("timeout"), url)
        assertTrue(http.startsWith("app http failed java.net.SocketTimeoutException: timeout url="))
        assertEquals("app http failed java.net.SocketTimeoutException: timeout url=".length + 120, http.length)
    }

    @Test
    fun paneLinesSayWhatTheBuildAllows() {
        assertEquals(
            "pane features freeform=false secondaryDisplays=true embed=removed:" +
                "ActivityView.StateCallback is an abstract class a Proxy cannot implement",
            paneFeatureLine(freeform = false, secondaryDisplays = true),
        )
        assertEquals("pane A stock bounds=96,0,560,720 flags=10001000", paneStockLine(96, 0, 560, 720))
        assertEquals(
            "pane B freeform-mode bounds=96,0,560,720 reflection=ok",
            paneLaunchLine(96, 0, 560, 720, "ok", null),
        )
        assertTrue(
            paneLaunchLine(96, 0, 560, 720, "missing", "java.lang.NoSuchMethodException: setLaunchWindowingMode")
                .endsWith("reflection=missing reason=java.lang.NoSuchMethodException: setLaunchWindowingMode"),
        )
        assertEquals("pane A ok", paneAttemptLine("A", true))
        assertEquals("pane B fullscreen", paneAttemptLine("B", false))
        assertEquals(
            "pane fallback fullscreen why=both pane attempts full screen",
            paneFallbackLine("both pane attempts full screen"),
        )
    }

    @Test
    fun paneAndNetworkLinesNameTheAttempt() {
        assertEquals("pane bcast start", paneBcastLine("start"))
        assertEquals("pane nofocus try=2 from=list", paneNofocusLine("list", 2))
        assertEquals(
            "net api active=123 caps=wifi+INTERNET bindok=true",
            netApiLine("123", "wifi+INTERNET", bindOk = true),
        )
        assertEquals("net req onUnavailable", netReqLine(null))
        assertEquals("net req onAvailable=99", netReqLine(99L))
        assertEquals("net info nets=1:wifi:CONNECTED uidRxBytes=42", netInfoLine("1:wifi:CONNECTED", 42L))
        assertEquals(
            "net settings restrict_network_type0=unset net_uidfw=0 mobile_data=1 " +
                "hcn_AirplaneMode=unset data_saver_mode=unset",
            netSettingsLine(mapOf("net_uidfw" to "0", "mobile_data" to "1")),
        )
        assertEquals("weather via=bind ok=27°C", weatherViaLine("bind", "27°C"))
        assertEquals(
            "weather via=direct failed java.net.SocketException: socket failed: EPERM",
            weatherViaFailLine("direct", java.net.SocketException("socket failed: EPERM")),
        )
    }

    @Test
    fun canDecoderFollowsTheUnitsOwnType() {
        assertEquals("com.hcn.autocan.XZM.VF3.XZM_VF3_Decoder", vendorDecoder("20:Others->VF3->VF3_X1"))
        assertEquals(null, vendorDecoder("20:Others->Unknown->X"))
        assertEquals("car_speed_value", CAR_SYS_KEYS.first())
    }

    @Test
    fun netDiagSaysWhoDeniedTheSocket() {
        assertEquals(
            "netdiag uid=10123 inet=denied net=none dns=ok " +
                "tcp=fail:SocketException: socket failed: EPERM (Operation not permitted)",
            netDiagLine(
                10123, false, "none", "ok",
                "fail:SocketException: socket failed: EPERM (Operation not permitted)",
            ),
        )
        assertEquals(
            "netdiag uid=10123 inet=granted net=wifi dns=fail:UnknownHostException: api.open-meteo.com tcp=ok",
            netDiagLine(10123, true, "wifi", "fail:UnknownHostException: api.open-meteo.com", "ok"),
        )
    }

    @Test
    fun everyTapPathNamesItsRoute() {
        assertEquals(
            "pane tap com.google.android.youtube/com.google.android.youtube.HomeActivity path=list",
            paneTapLine("com.google.android.youtube", "com.google.android.youtube.HomeActivity", "list"),
        )
        assertEquals("pane tap none path=widget", paneTapLine(null, null, "widget"))
        assertEquals("pane tap com.hcn.autoradio/.Main path=rail", paneTapLine("com.hcn.autoradio", ".Main", "rail"))
        assertEquals("pane tap com.android.chrome/.Main path=column", paneTapLine("com.android.chrome", ".Main", "column"))
    }

    @Test
    fun aSilentBusSaysHowManyServicesWereTried() {
        // The unit's own case: the bind succeeded and no frame ever arrived.
        assertEquals("can silent services=17 bound=9", canSilentLine(17, 9))
    }

    @Test
    fun everyOpenLineNamesTheAppTheRouteAndTheOutcome() {
        assertEquals(
            "open com.google.android.apps.maps/.MapsActivity from=list launch=ok " +
                "resolve=com.google.android.apps.maps/.MapsActivity",
            openLine(
                "com.google.android.apps.maps", ".MapsActivity", "list", "ok",
                "com.google.android.apps.maps/.MapsActivity", null,
            ),
        )
        // A vendor package also says what the activity resolves to and whether it is exported.
        assertEquals(
            "open com.hcn.autoeq/.Main from=rail launch=ok resolve=none exported=true",
            openLine("com.hcn.autoeq", ".Main", "rail", "ok", "none", true),
        )
        // A refusal keeps the platform's own exception class and message.
        assertEquals(
            "open com.tmas.radio/.Main from=rail " +
                "launch=java.lang.SecurityException: Permission Denial: starting Intent resolve=none exported=false",
            openLine(
                "com.tmas.radio", ".Main", "rail",
                "java.lang.SecurityException: Permission Denial: starting Intent", "none", false,
            ),
        )
    }
}
