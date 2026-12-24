package com.magicpro97.za002launcher.data.camera

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileField
import com.magicpro97.za002launcher.domain.camera.QuadTileInset

internal val quadTileCalibrationKeys = QuadTileCalibration.slots.associateWith { angle ->
    QuadTileField.entries.associateWith { field -> floatPreferencesKey("quad_tile_${angle.name}_${field.suffix}") }
}

internal fun Preferences.readQuadTileCalibration(angle: CameraViewAngle): QuadTileCalibration {
    val keys = quadTileCalibrationKeys.getValue(angle)
    fun read(field: QuadTileField): Float =
        this[keys.getValue(field)]?.let(field::clamp) ?: field.get(QuadTileCalibration.IDENTITY)
    return QuadTileCalibration(
        read(QuadTileField.SCALE), read(QuadTileField.ROTATION), read(QuadTileField.X), read(QuadTileField.Y),
    )
}

internal fun Preferences.readQuadTileCalibrations(): Map<CameraViewAngle, QuadTileCalibration> =
    QuadTileCalibration.slots.associateWith(::readQuadTileCalibration)

internal fun MutablePreferences.writeQuadTileCalibration(
    angle: CameraViewAngle,
    tile: QuadTileCalibration,
) {
    for ((field, key) in quadTileCalibrationKeys.getValue(angle)) {
        val value = field.clamp(field.get(tile))
        if (value == field.get(QuadTileCalibration.IDENTITY)) remove(key) else this[key] = value
    }
}

/**
 * Atomically swaps the camera slot (quadrant + rotation + flips) **and** the tile framing
 * of [a] and [b] in a single DataStore [edit] so the state never goes half-committed.
 * The center tile (`ALL_4`) is never swapped by callers, and [a] == [b] is a no-op.
 */
internal suspend fun DataStore<Preferences>.swapCameraSlots(a: CameraViewAngle, b: CameraViewAngle) {
    if (a == b) return
    edit { it.applyCameraSlotSwap(a, b) }
}

/** Applies [swapCameraSlots] directly on a [MutablePreferences] — testable without DataStore file I/O. */
internal fun MutablePreferences.applyCameraSlotSwap(a: CameraViewAngle, b: CameraViewAngle) {
    if (a == b || a == CameraViewAngle.ALL_4 || b == CameraViewAngle.ALL_4) return
    writeCameraMap(readCameraMap().withSwap(a, b))
    val calibA = readQuadTileCalibration(a)
    val calibB = readQuadTileCalibration(b)
    writeQuadTileCalibration(a, calibB)
    writeQuadTileCalibration(b, calibA)
}

internal val quadTileInsetKeys = CameraQuadrant.entries.associateWith {
    stringPreferencesKey("adas_quad_tile_inset_${it.index}")
}

internal fun Preferences.readQuadTileInsets(): Map<CameraQuadrant, QuadTileInset> =
    quadTileInsetKeys.mapNotNull { (quadrant, key) ->
        this[key]?.let(QuadTileInset::decode)?.let { quadrant to it }
    }.toMap()
