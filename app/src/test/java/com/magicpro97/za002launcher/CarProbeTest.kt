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
}
