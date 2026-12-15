package com.magicpro97.za002launcher

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.data.NightMode
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.isNightAt
import com.magicpro97.za002launcher.data.readNightMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalTime

class NightModeTest {
    @Test
    fun autoUsesTheNightWindowBoundaries() {
        for ((time, night) in listOf("17:59" to false, "18:00" to true, "05:59" to true, "06:00" to false)) {
            assertEquals(time, night, NightMode.AUTO.isNightAt(LocalTime.parse(time).hour))
        }
    }

    @Test
    fun manualModesIgnoreTheClock() {
        for (hour in 0..23) {
            assertEquals(false, NightMode.DAY.isNightAt(hour))
            assertEquals(true, NightMode.NIGHT.isNightAt(hour))
        }
    }

    @Test
    fun exportThenImportRoundTripsEachMode() {
        for (mode in NightMode.entries) {
            val source = mutablePreferencesOf(stringPreferencesKey("night_mode") to mode.name)
            val target = mutablePreferencesOf()
            applyLauncherConfig(target, JSONObject(exportLauncherConfig(source).toString()))
            assertEquals(mode, readNightMode(target))
        }
    }

    @Test
    fun oldPreferencesAndLegacyFileDefaultToAutoWithoutDroppingOtherPreferences() {
        val plate = stringPreferencesKey("plate")
        val prefs = mutablePreferencesOf(plate to "43A-12345")
        assertEquals(NightMode.AUTO, readNightMode(prefs))
        applyLauncherConfig(prefs, JSONObject("""{"night_mode":"NIGHT"}"""))
        applyLauncherConfig(prefs, JSONObject("""{"adas_camera_feed_mode":"SINGLE_FULL"}"""))
        assertEquals(NightMode.AUTO, readNightMode(prefs))
        assertEquals("43A-12345", prefs[plate])
        assertEquals("SINGLE_FULL", prefs[stringPreferencesKey("adas_camera_feed_mode")])
    }

    @Test
    fun invalidModeIsRejectedBeforeImportChangesAnything() {
        val prefs = mutablePreferencesOf(stringPreferencesKey("night_mode") to NightMode.DAY.name)
        for (raw in listOf("\"DARK\"", "42", "null", "{}")) {
            assertThrows(IllegalArgumentException::class.java) {
                applyLauncherConfig(prefs, JSONObject("""{"night_mode":$raw,"adas_camera_feed_mode":"SINGLE_FULL"}"""))
            }
            assertEquals(NightMode.DAY, readNightMode(prefs))
            assertEquals(null, prefs[stringPreferencesKey("adas_camera_feed_mode")])
        }
    }
}
