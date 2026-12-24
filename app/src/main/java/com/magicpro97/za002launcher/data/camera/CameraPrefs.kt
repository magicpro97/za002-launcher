package com.magicpro97.za002launcher.data.camera

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import android.content.Context
import com.magicpro97.za002launcher.data.launcherDataStore
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

internal val rearPanX = floatPreferencesKey("rear_pan_x")
internal val rearPanY = floatPreferencesKey("rear_pan_y")
internal val rearRollDeg = floatPreferencesKey("rear_roll_deg")

internal fun Preferences.readRearCameraTrim() = RearCameraTrim.of(this[rearPanX] ?: 0f, this[rearPanY] ?: 0f, this[rearRollDeg] ?: 0f)

internal fun MutablePreferences.putRearCameraTrim(trim: RearCameraTrim) {
    this[rearPanX] = trim.panX
    this[rearPanY] = trim.panY
    this[rearRollDeg] = trim.rollDeg
}

internal val KEY_ADAS_CAMERA_FEED_MODE_SHARED = stringPreferencesKey("adas_camera_feed_mode")
internal val KEY_ADAS_CAMERA_ANGLE_SHARED = stringPreferencesKey("adas_camera_angle")
internal val KEY_ADAS_SURROUND_ENABLED_SHARED = booleanPreferencesKey("adas_surround_enabled")

internal fun parseCameraFeedMode(raw: String?): CameraFeedMode = when (raw) {
    CameraFeedMode.SINGLE_FULL.name -> CameraFeedMode.SINGLE_FULL
    else -> CameraFeedMode.QUAD_2X2
}

internal fun parseCameraViewAngle(raw: String?): CameraViewAngle = when (raw) {
    CameraViewAngle.REAR.name -> CameraViewAngle.REAR
    CameraViewAngle.LEFT.name -> CameraViewAngle.LEFT
    CameraViewAngle.RIGHT.name -> CameraViewAngle.RIGHT
    CameraViewAngle.ALL_4.name -> CameraViewAngle.ALL_4
    else -> CameraViewAngle.FRONT
}

internal val bodyKeys = BodyLine.samples.keys.associateWith { stringPreferencesKey("adas_body_line_${it.name}") }

internal fun Preferences.readBodyLines() = bodyKeys.mapNotNull { (angle, key) ->
    this[key]?.let(BodyLine::decode)?.let { angle to it }
}.toMap()

internal fun MutablePreferences.writeBodyLine(angle: CameraViewAngle, line: BodyLine?) {
    val key = bodyKeys.getValue(angle)
    if (line == null) remove(key) else this[key] = line.encode()
}

/** Snapshot of persisted quad-camera preferences used on service cold/sticky restart. */
internal data class PersistedQuadCameraPrefs(
    val feedMode: CameraFeedMode = CameraFeedMode.QUAD_2X2,
    val cameraMap: CameraMap = CameraMap.DEFAULT,
    val bodyLines: Map<CameraViewAngle, BodyLine> = emptyMap(),
    val viewAngle: CameraViewAngle = CameraViewAngle.FRONT,
    val surroundEnabled: Boolean = true,
)

/** Reads persisted quad-camera routing preferences on `Dispatchers.IO` (used on START_STICKY). */
internal suspend fun Context.readPersistedQuadCameraPrefs(): PersistedQuadCameraPrefs = withContext(Dispatchers.IO) {
    runCatching {
        val p = applicationContext.launcherDataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()
        PersistedQuadCameraPrefs(
            feedMode = parseCameraFeedMode(p[KEY_ADAS_CAMERA_FEED_MODE_SHARED]),
            cameraMap = p.readCameraMap(),
            bodyLines = p.readBodyLines(),
            viewAngle = parseCameraViewAngle(p[KEY_ADAS_CAMERA_ANGLE_SHARED]),
            surroundEnabled = p[KEY_ADAS_SURROUND_ENABLED_SHARED] ?: true,
        )
    }.getOrDefault(PersistedQuadCameraPrefs())
}

internal val KEY_TURN_SIGNAL_CAM_ENABLED = booleanPreferencesKey("turn_signal_cam_enabled")
internal val KEY_TURN_CAMERA_DVR_LAYOUT = booleanPreferencesKey("turn_camera_dvr_layout")
internal val KEY_REPLACE_STOCK_360_ENABLED = booleanPreferencesKey("replace_stock_360_enabled")
internal val KEY_AUTO_360_ON_HAZARD = booleanPreferencesKey("auto_360_on_hazard")
internal val KEY_AUTO_360_ON_REVERSE = booleanPreferencesKey("auto_360_on_reverse")

internal suspend fun writeTurnSignalCamEnabled(
    dataStore: DataStore<Preferences>,
    enabled: Boolean,
) {
    dataStore.edit { it[KEY_TURN_SIGNAL_CAM_ENABLED] = enabled }
}

internal suspend fun writeReplaceStock360Enabled(
    dataStore: DataStore<Preferences>,
    enabled: Boolean,
) {
    dataStore.edit { it[KEY_REPLACE_STOCK_360_ENABLED] = enabled }
}
