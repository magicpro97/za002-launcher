package com.magicpro97.za002launcher.data.camera

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim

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
