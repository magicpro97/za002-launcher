package com.magicpro97.za002launcher.data.camera

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.normalizeQuadRotation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal fun parseCameraQuadrantOrNull(raw: String?): CameraQuadrant? = when (raw) {
    CameraQuadrant.TOP_LEFT.name -> CameraQuadrant.TOP_LEFT
    CameraQuadrant.TOP_RIGHT.name -> CameraQuadrant.TOP_RIGHT
    CameraQuadrant.BOTTOM_LEFT.name -> CameraQuadrant.BOTTOM_LEFT
    CameraQuadrant.BOTTOM_RIGHT.name -> CameraQuadrant.BOTTOM_RIGHT
    else -> null
}

internal val legacyFront = stringPreferencesKey("adas_front_quadrant")

internal val legacySides = listOf("left", "right").map { side ->
    intPreferencesKey("turn_signal_${side}_cam_index") to intPreferencesKey("turn_signal_${side}_rotation")
}

internal val legacyCameraKeys = listOf(legacyFront) + legacySides.flatMap { listOf(it.first, it.second) }

// One-time cleanup keys from pre-unification build (ae82fe9); never written or exported.
internal const val LEGACY_TILE_PREFIX = "quad_tile_"
internal const val LEGACY_ROT_SUFFIX = "_base_rot"
internal const val LEGACY_MIRROR_X_SUFFIX = "_flipx"
internal const val LEGACY_MIRROR_Y_SUFFIX = "_flipy"

internal val legacyTileRotKeys = QuadTileCalibration.slots.associateWith { angle ->
    intPreferencesKey("$LEGACY_TILE_PREFIX${angle.name}$LEGACY_ROT_SUFFIX")
}

internal val legacyTileMirrorXKeys = QuadTileCalibration.slots.associateWith { angle ->
    booleanPreferencesKey("$LEGACY_TILE_PREFIX${angle.name}$LEGACY_MIRROR_X_SUFFIX")
}

internal val legacyTileMirrorYKeys = QuadTileCalibration.slots.associateWith { angle ->
    booleanPreferencesKey("$LEGACY_TILE_PREFIX${angle.name}$LEGACY_MIRROR_Y_SUFFIX")
}

internal val legacyOrientationKeys: List<Preferences.Key<*>> =
    legacyTileRotKeys.values.toList() + legacyTileMirrorXKeys.values.toList() + legacyTileMirrorYKeys.values.toList()

internal fun decodeLegacyCameraMap(get: (Preferences.Key<*>) -> Any?): CameraMap {
    val (left, right) = legacySides.map { (index, rotation) -> get(index) as? Int to (get(rotation) as? Int) }
    // The old front selector only applied in the absence of a custom order.
    val front = if (get(KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED) == null && get(KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED) == null) {
        parseCameraQuadrantOrNull(get(legacyFront) as? String)
    } else null
    return decodeCameraMap(get).withLegacyOverrides(front, left, right)
}

internal fun mergeLegacyOrientationKeys(base: CameraMap, get: (Preferences.Key<*>) -> Any?): CameraMap {
    var result = base
    for (angle in CameraMap.angles) {
        val extraRot = (get(legacyTileRotKeys.getValue(angle)) as? Number)?.toInt() ?: 0
        val extraFlipX = (get(legacyTileMirrorXKeys.getValue(angle)) as? Boolean) ?: false
        val extraFlipY = (get(legacyTileMirrorYKeys.getValue(angle)) as? Boolean) ?: false
        if (extraRot != 0 || extraFlipX || extraFlipY) {
            val cur = result.slot(angle)
            result = result.withSlot(
                angle = angle,
                quadrant = cur.quadrant,
                rotationDeg = normalizeQuadRotation(cur.rotationDeg + extraRot),
                flipX = cur.flipX || extraFlipX,
                flipY = cur.flipY || extraFlipY,
            )
        }
    }
    return result
}

internal object CameraMapMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacyCameraKeys.any { it in currentData.asMap() }

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        writeCameraMap(decodeLegacyCameraMap(currentData.asMap()::get))
        legacyCameraKeys.forEach { remove(it) }
    }

    override suspend fun cleanUp() = Unit
}

/**
 * One-time migration from ae82fe9: folds legacy per-tile 90° snap rotation and H/V mirror flags
 * into the single canonical [CameraMap] and deletes all 12 legacy orientation keys.
 */
internal object CameraOrientationMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacyOrientationKeys.any { it in currentData.asMap() }

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        val merged = mergeLegacyOrientationKeys(currentData.readCameraMap(), currentData.asMap()::get)
        writeCameraMap(merged)
        legacyOrientationKeys.forEach { remove(it) }
    }

    override suspend fun cleanUp() = Unit
}

internal fun MutablePreferences.clearAllQuadTileCalibrations() {
    for (keys in quadTileCalibrationKeys.values) for (key in keys.values) remove(key)
    for (key in legacyOrientationKeys) remove(key)
}
