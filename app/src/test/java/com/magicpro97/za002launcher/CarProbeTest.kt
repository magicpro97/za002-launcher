package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AIR_IFACE
import com.magicpro97.za002launcher.data.PROBE_FRAME_MAX
import com.magicpro97.za002launcher.data.PROBE_VALUE_MAX
import com.magicpro97.za002launcher.data.binderCall
import com.magicpro97.za002launcher.data.binderIfaceLine
import com.magicpro97.za002launcher.data.canCallErrLine
import com.magicpro97.za002launcher.data.canCallLine
import com.magicpro97.za002launcher.data.canLayerLine
import com.magicpro97.za002launcher.data.canMethodsLine
import com.magicpro97.za002launcher.data.canPushLine
import com.magicpro97.za002launcher.data.causeChain
import com.magicpro97.za002launcher.data.hasAidInet
import com.magicpro97.za002launcher.data.hexFrame
import com.magicpro97.za002launcher.data.parseGroups
import com.magicpro97.za002launcher.data.procGroupsLine
import com.magicpro97.za002launcher.domain.climate.CanField
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.climate.applyCanField
import com.magicpro97.za002launcher.domain.climate.canField
import com.magicpro97.za002launcher.domain.network.appHttpFailLine
import com.magicpro97.za002launcher.domain.network.appHttpLine
import com.magicpro97.za002launcher.domain.network.appNetLine
import com.magicpro97.za002launcher.domain.network.netApiLine
import com.magicpro97.za002launcher.domain.network.netDiagLine
import com.magicpro97.za002launcher.domain.network.netInfoLine
import com.magicpro97.za002launcher.domain.network.netLabel
import com.magicpro97.za002launcher.domain.network.netReqLine
import com.magicpro97.za002launcher.domain.network.netSettingsLine
import com.magicpro97.za002launcher.domain.pane.openLine
import com.magicpro97.za002launcher.domain.pane.paneAttemptLine
import com.magicpro97.za002launcher.domain.pane.paneBcastLine
import com.magicpro97.za002launcher.domain.pane.paneFallbackLine
import com.magicpro97.za002launcher.domain.pane.paneFeatureLine
import com.magicpro97.za002launcher.domain.pane.paneLaunchLine
import com.magicpro97.za002launcher.domain.pane.paneNofocusLine
import com.magicpro97.za002launcher.domain.pane.paneStockLine
import com.magicpro97.za002launcher.domain.pane.paneTapLine
import com.magicpro97.za002launcher.domain.weather.WeatherError
import com.magicpro97.za002launcher.domain.weather.allTransportsEperm
import com.magicpro97.za002launcher.domain.weather.cacheNote
import com.magicpro97.za002launcher.domain.weather.transportLine
import com.magicpro97.za002launcher.domain.weather.weatherError
import com.magicpro97.za002launcher.domain.weather.weatherFailLine
import com.magicpro97.za002launcher.domain.weather.weatherOfflineLine
import com.magicpro97.za002launcher.domain.weather.weatherOkLine
import com.magicpro97.za002launcher.domain.weather.weatherPermLine
import com.magicpro97.za002launcher.domain.weather.weatherViaFailLine
import com.magicpro97.za002launcher.domain.weather.weatherViaLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun carPropsIncludeRoAndHcnCanKeys() {
        val dump = "[ro.can.type]: [VF3]\n[hcn.can.baud]: [19200]\n" +
            "[persist.sys.can.model]: [13811]\n[ro.build.version.sdk]: [29]\n"
        assertEquals(
            listOf("ro.can.type=VF3", "hcn.can.baud=19200", "persist.sys.can.model=13811"),
            selectCarProps(dump),
        )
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
        // The model setting alone selects it too: the bus type string is not always written.
        assertEquals("com.hcn.autocan.XZM.VF3.XZM_VF3_Decoder", vendorDecoder("", "13811"))
        assertEquals(null, vendorDecoder("20:Others->Unknown->X", "99999"))
        assertEquals("car_speed_value", CAR_SYS_KEYS.first())
    }

    @Test
    fun aSilentBusListsEveryChannelItTried() {
        assertEquals(
            "can channels frames=0 settings_speed=0 settings_gear=-1 air_pushes=0 " +
                "serial=FileNotFoundException: /dev/ttyS2: open failed: EACCES (Permission denied)",
            canChannelsLine(
                0, 0, -1, 0,
                "FileNotFoundException: /dev/ttyS2: open failed: EACCES (Permission denied)",
            ),
        )
        // Nothing probed yet is `not-probed`, not a fake zero.
        assertEquals(
            "can channels frames=3 settings_speed=unset settings_gear=unset air_pushes=2 serial=not-probed",
            canChannelsLine(3, null, null, 2, null),
        )
    }

    @Test
    fun everyBindSaysWhichGidListTheProcessHeld() {
        val line = procGroupsLine("com.hcn.autocan/.CanService")
        assertTrue(line, line.startsWith("can bind groups="))
        assertTrue(line, line.contains(" aid_inet="))
        assertTrue(line, line.endsWith(" service=com.hcn.autocan/.CanService"))
    }

    @Test
    fun aWrappedCauseIsKeptOnTheCallLine() {
        val root = SecurityException("uid 10123 denied")
        val wrapped = IllegalStateException("binder call failed", root)
        assertEquals(" cause=java.lang.SecurityException: uid 10123 denied", causeChain(wrapped))
        assertEquals("", causeChain(SecurityException("plain")))
        assertEquals(
            "can call getLeftTemp err=java.lang.IllegalStateException: binder call failed " +
                "cause=java.lang.SecurityException: uid 10123 denied",
            canCallErrLine("getLeftTemp", wrapped),
        )
    }

    @Test
    fun netDiagSaysWhoDeniedTheSocket() {
        val eperm = "fail:SocketException: socket failed: EPERM (Operation not permitted)"
        assertEquals(
            "netdiag uid=10123 inet=denied aid_inet=no net=no_aid_inet groups=1000 1007 1015 " +
                "dns=ok tcp=$eperm",
            netDiagLine(10123, false, netLabel("none", false, eperm), "1000 1007 1015", false, "ok", eperm),
        )
        // Granted permission, held gid, TCP ok: the transport stands and nothing is called a firewall.
        assertEquals(
            "netdiag uid=10123 inet=granted aid_inet=yes net=wifi " +
                "groups=3003 9997 dns=fail:UnknownHostException: api.open-meteo.com tcp=ok",
            netDiagLine(
                10123, true, netLabel("wifi", true, "ok"), "3003 9997", true,
                "fail:UnknownHostException: api.open-meteo.com", "ok",
            ),
        )
    }

    @Test
    fun theProcessGroupListDecidesTheNetworkVerdict() {
        // /proc/<pid>/status: the Groups: line is the supplementary gid list, whitespace separated.
        val status = "Name:\tcom.magicpro97.za002launcher\nGroups:\t3003 9997 2000\n"
        assertEquals("3003 9997 2000", parseGroups(status))
        assertTrue(hasAidInet(parseGroups(status)))
        // No INTERNET gid: the process was forked before the permission existed, so every socket is EPERM.
        assertEquals("1000 1015", parseGroups("Name:\tx\nGroups:\t1000 1015\n"))
        assertFalse(hasAidInet(parseGroups("Name:\tx\nGroups:\t1000 1015\n")))
        // 3003 inside a longer number is not the gid.
        assertFalse(hasAidInet("13003 300"))
        assertFalse(hasAidInet(null))
        assertEquals(null, parseGroups("Name:\tx\n"))
    }

    @Test
    fun theNetLabelTellsTheGapFromTheFirewallAndTheTransport() {
        // Missing gid wins over everything: no socket was ever opened.
        assertEquals("no_aid_inet", netLabel("wifi", false, "fail:SocketException: socket failed: EPERM"))
        // The gid is held and the connect is still refused: the ROM's own filter.
        assertEquals("rom_firewall", netLabel("wifi", true, "fail:SocketException: socket failed: EPERM"))
        // The gid is held and the connect worked: the real transport stands.
        assertEquals("wifi", netLabel("wifi", true, "ok"))
        assertEquals("mobile", netLabel("mobile", true, "fail:UnknownHostException: api.open-meteo.com"))
        assertEquals("no_aid_inet", netLabel("wifi", false, "ok"))
    }

    @Test
    fun aMismatchedVendorBinderIsSkippedInsteadOfCalled() {
        // The crash this fixes: the binder answered as another interface and registerDataCallBack threw.
        assertEquals(
            "binder iface=com.hcn.autocan.aidl.IAirCtrlServices " +
                "expected=com.hcn.autocan.aidl.ICustomDataServices mismatch",
            binderIfaceLine(AIR_IFACE, DATA_IFACE),
        )
        var line: String? = null
        // A refused call is logged and swallowed: nothing escapes onServiceConnected's thread.
        binderCall("registerDataCallBack", { line = it }) {
            throw SecurityException("Binder invocation to an incorrect interface")
        }
        assertEquals(
            "binder call registerDataCallBack err=java.lang.SecurityException: " +
                "Binder invocation to an incorrect interface",
            line,
        )
        var passed = false
        binderCall("getBattery", { }) { passed = true }
        assertTrue(passed)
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
    fun everyRealVendorNameLandsOnItsClimateField() {
        // Spellings this unit's AIDL uses: a getter name, a settings-style key, a bundle key.
        assertEquals(CanField.LEFT, canField("getLeftTemp"))
        assertEquals(CanField.LEFT, canField("left_temp_value"))
        assertEquals(CanField.RIGHT, canField("RightTempValue"))
        assertEquals(CanField.FAN, canField("WindLevel"))
        assertEquals(CanField.FAN, canField("wind_level"))
        assertEquals(CanField.FLOW, canField("wind_mode"))
        assertEquals(CanField.FLOW, canField("AirFlow"))
        assertEquals(CanField.AC, canField("ACState"))
        assertEquals(CanField.AC, canField("car_ac_on"))
        // Not climate: speed, gear and the battery mirror must never touch the air pane.
        assertEquals(null, canField("car_speed_value"))
        assertEquals(null, canField("key_can_gear"))
        assertEquals(null, canField("car_battery_volume"))
    }

    @Test
    fun aReadBuildsTheClimateStateOrLeavesItAlone() {
        val empty = ClimateState()
        assertEquals(
            ClimateState(acOn = true, leftTemp = "26.5", fanLevel = 3, airFlow = 2),
            applyCanField(
                applyCanField(
                    applyCanField(applyCanField(empty, CanField.AC, "1"), CanField.LEFT, "26.5"),
                    CanField.FAN, "3",
                ),
                CanField.FLOW, "2",
            ),
        )
        assertEquals(ClimateState(rightTemp = "22.0"), applyCanField(empty, CanField.RIGHT, "22"))
        // AC accepts the vendor's 0/1 and words; anything else leaves the field as it was.
        assertEquals(ClimateState(acOn = false), applyCanField(empty, CanField.AC, "off"))
        assertEquals(empty, applyCanField(empty, CanField.AC, "unknown"))
        assertEquals(empty, applyCanField(empty, CanField.FAN, "many"))
    }

    @Test
    fun theProbeNamesTheInterfaceItsMethodsAndEveryCall() {
        assertEquals(
            "can methods iface=IAirCtrlServices count=2 methods=getLeftTemp(),airCtrl(int,int)",
            canMethodsLine("IAirCtrlServices", listOf("getLeftTemp()", "airCtrl(int,int)")),
        )
        assertEquals("can call getLeftTemp=26.5", canCallLine("getLeftTemp", "26.5"))
        assertEquals(
            "can call getLeftTemp err=java.lang.SecurityException: uid 10123 denied",
            canCallErrLine("getLeftTemp", SecurityException("uid 10123 denied")),
        )
        assertEquals("can push key=WindLevel value=3", canPushLine("WindLevel", "3"))
        assertEquals("can layer=poll result=ok", canLayerLine("poll", "ok"))
    }

    @Test
    fun onlyPrintableFramesAreReadAsKeyValuePairs() {
        assertEquals(
            listOf("ac" to "1", "leftTemp" to "26.5"),
            pushPairs("ac=1;leftTemp=26.5"),
        )
        assertEquals(listOf("WindLevel" to "3"), pushPairs("WindLevel=3"))
        // A frame with no `=` is a plain payload, not a pair list.
        assertTrue(pushPairs("hello").isEmpty())
        assertEquals(
            listOf("ac" to "1"),
            printablePairs("ac=1".toByteArray()),
        )
        // A binary frame is hex in the log and never parsed as text.
        assertTrue(printablePairs(byteArrayOf(0x02, -1, 0x1B)).isEmpty())
    }

    @Test
    fun aSocketDenialIsOfflineAndEveryOtherFailureRetries() {
        assertEquals(
            WeatherError.EPERM,
            weatherError("IllegalStateException: http status=0 failure=SocketException: socket failed: EPERM"),
        )
        assertEquals(
            WeatherError.EPERM,
            weatherError(java.net.SocketException("socket failed: EPERM (Operation not permitted)")),
        )
        assertEquals(WeatherError.NETWORK, weatherError(java.net.UnknownHostException("api.open-meteo.com")))
        assertEquals(WeatherError.NETWORK, weatherError(java.net.SocketTimeoutException("timeout")))
        // A plain HTTP status is not a network error and not a socket denial: retry, no offline.
        assertEquals(WeatherError.OTHER, weatherError("http status=503 failure=null"))
        assertEquals(WeatherError.OTHER, weatherError(org.json.JSONException("no current")))
    }

    @Test
    fun theOfflineLineNamesTheUidAndTheTransportsSayWhichFailed() {
        assertEquals("weather net=eperm uid=10123", weatherOfflineLine(10123))
        // The gid gap is its own state: no transport is at fault, a restart is what fixes it.
        assertEquals("weather net=no_aid_inet uid=10123", weatherOfflineLine(10123, noGid = true))
        assertEquals(
            "weather transport tcp443=fail:SocketException: socket failed: EPERM " +
                "tcp80=fail:SocketException: socket failed: EPERM " +
                "dns=ok http=fail:SocketException: socket failed: EPERM",
            transportLine(
                "fail:SocketException: socket failed: EPERM",
                "fail:SocketException: socket failed: EPERM",
                "ok",
                "fail:SocketException: socket failed: EPERM",
            ),
        )
        val denied = listOf("fail:EPERM", "fail:EPERM", "fail:EPERM", "fail:EPERM")
        assertTrue(allTransportsEperm(denied))
        assertFalse(allTransportsEperm(listOf("fail:EPERM", "ok", "fail:EPERM", "fail:EPERM")))
        assertFalse(allTransportsEperm(emptyList()))
    }

    @Test
    fun aCachedCardSaysHowOldItIs() {
        assertEquals("vừa xong", cacheNote(30_000))
        assertEquals("15 phút trước", cacheNote(15 * 60_000L))
        assertEquals("3 giờ trước", cacheNote(3 * 3_600_000L))
        assertEquals("2 ngày trước", cacheNote(2 * 24 * 3_600_000L))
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
