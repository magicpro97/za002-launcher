package com.magicpro97.za002launcher.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.magicpro97.za002launcher.data.camera.KEY_ADAS_CAMERA_ANGLE_SHARED
import com.magicpro97.za002launcher.data.camera.KEY_ADAS_CAMERA_FEED_MODE_SHARED
import com.magicpro97.za002launcher.data.camera.KEY_ADAS_SURROUND_ENABLED_SHARED
import com.magicpro97.za002launcher.data.camera.KEY_TURN_CAMERA_DVR_LAYOUT
import com.magicpro97.za002launcher.data.camera.bodyKeys
import com.magicpro97.za002launcher.data.camera.mapKeys
import com.magicpro97.za002launcher.data.camera.quadTileCalibrationKeys
import com.magicpro97.za002launcher.data.camera.quadTileInsetKeys
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal val cameraStringPrefs = mapOf<Preferences.Key<String>, (String) -> Boolean>(
    KEY_ADAS_CAMERA_FEED_MODE_SHARED to { value -> CameraFeedMode.entries.any { it.name == value } },
    KEY_ADAS_CAMERA_ANGLE_SHARED to { value -> CameraViewAngle.entries.any { it.name == value } },
) + bodyKeys.values.associateWith { { value: String -> BodyLine.decode(value) != null } }

internal val cameraBooleanPrefs by lazy { listOf(KEY_ADAS_SURROUND_ENABLED_SHARED, KEY_TURN_CAMERA_DVR_LAYOUT) }
internal const val MAX_CALIBRATION_CHARS = 4096

internal suspend fun Context.exportCameraCalibration(uri: Uri) = withContext(Dispatchers.IO) {
    val json = exportLauncherConfig(launcherDataStore.data.first())
    val output = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri")
    output.bufferedWriter().use { it.write(json.toString(2)) }
}

internal fun readNightMode(prefs: Preferences): NightMode =
    parseNightMode(prefs[KEY_NIGHT_MODE]) ?: NightMode.AUTO

internal fun exportLauncherConfig(prefs: Preferences): JSONObject = JSONObject().apply {
    for (key in cameraStringPrefs.keys + mapKeys + cameraBooleanPrefs + quadTileInsetKeys.values) {
        put(key.name, prefs[key] ?: JSONObject.NULL)
    }
    for (keys in quadTileCalibrationKeys.values) for ((field, key) in keys) {
        put(key.name, prefs[key]?.let { field.clamp(it).toDouble() } ?: JSONObject.NULL)
    }
    put(KEY_NIGHT_MODE.name, readNightMode(prefs).name)
}

internal suspend fun Context.importCameraCalibration(uri: Uri): Int = withContext(Dispatchers.IO) {
    val input = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
    val json = input.bufferedReader().use { reader ->
        val text = CharArray(MAX_CALIBRATION_CHARS + 1)
        var size = 0
        while (size < text.size) {
            val count = reader.read(text, size, text.size - size)
            if (count < 0) break
            size += count
        }
        require(size <= MAX_CALIBRATION_CHARS) { "Calibration file is too large" }
        JSONObject(String(text, 0, size))
    }
    var restored = 0
    launcherDataStore.edit { restored = applyLauncherConfig(it, json) }
    Log.i(PREFS_LOG, "Launcher configuration imported: $restored settings")
    restored
}
