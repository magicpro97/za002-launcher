package com.magicpro97.za002launcher.data.camera

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.encodeQuadFlips
import com.magicpro97.za002launcher.domain.camera.encodeQuadOrder
import com.magicpro97.za002launcher.domain.camera.encodeQuadRotations
import com.magicpro97.za002launcher.domain.camera.parseQuadFlipsOrNull
import com.magicpro97.za002launcher.domain.camera.parseQuadOrderOrNull
import com.magicpro97.za002launcher.domain.camera.parseQuadRotationsOrNull
import kotlinx.coroutines.flow.map

internal val KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED = stringPreferencesKey("adas_custom_quad_order")
internal val KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED = stringPreferencesKey("adas_custom_quad_rotations")
internal val KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED = stringPreferencesKey("adas_custom_quad_flips")

internal val mapKeys = listOf(
    KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED,
    KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED,
    KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED,
)

internal fun decodeCameraMap(get: (Preferences.Key<*>) -> Any?): CameraMap = CameraMap.from(
    parseQuadOrderOrNull(get(KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED) as? String),
    parseQuadRotationsOrNull(get(KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED) as? String),
    parseQuadFlipsOrNull(get(KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED) as? String),
)

internal fun Preferences.readCameraMap(): CameraMap = decodeCameraMap(asMap()::get)

internal fun MutablePreferences.writeCameraMap(map: CameraMap) {
    if (map == CameraMap.DEFAULT) {
        mapKeys.forEach { remove(it) }
    } else {
        this[KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED] = encodeQuadOrder(map.order())
        this[KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED] = encodeQuadRotations(map.rotations())
        val flips = map.flips()
        if (flips.all { it == 0 }) {
            remove(KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED)
        } else {
            this[KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED] = encodeQuadFlips(flips)
        }
    }
}

internal suspend fun DataStore<Preferences>.setCameraSlot(
    angle: CameraViewAngle,
    quadrant: Int,
    rotationDeg: Int,
    flipX: Boolean? = null,
    flipY: Boolean? = null,
) {
    edit { prefs ->
        val map = prefs.readCameraMap()
        val cur = map.slot(angle)
        prefs.writeCameraMap(map.withSlot(angle, quadrant, rotationDeg, flipX ?: cur.flipX, flipY ?: cur.flipY))
    }
}

internal suspend fun DataStore<Preferences>.rotateCamera(angle: CameraViewAngle, deltaDeg: Int) {
    if (angle == CameraViewAngle.ALL_4) return
    edit { it.writeCameraMap(it.readCameraMap().withRotationStep(angle, deltaDeg)) }
}

internal suspend fun DataStore<Preferences>.toggleCameraFlipX(angle: CameraViewAngle) {
    if (angle == CameraViewAngle.ALL_4) return
    edit { it.writeCameraMap(it.readCameraMap().withFlipXToggled(angle)) }
}

internal suspend fun DataStore<Preferences>.toggleCameraFlipY(angle: CameraViewAngle) {
    if (angle == CameraViewAngle.ALL_4) return
    edit { it.writeCameraMap(it.readCameraMap().withFlipYToggled(angle)) }
}
