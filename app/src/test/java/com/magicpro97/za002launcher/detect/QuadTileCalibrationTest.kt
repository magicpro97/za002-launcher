package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.readQuadTileCalibrations
import com.magicpro97.za002launcher.data.writeQuadTileCalibration
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadTileCalibrationTest {

    private val expected = mapOf(
        CameraViewAngle.FRONT to QuadTileCalibration(1.2f, 3f, -0.08f, 0.04f),
        CameraViewAngle.REAR to QuadTileCalibration(0.8f, -12f, 0.11f, -0.14f),
        CameraViewAngle.LEFT to QuadTileCalibration(1.7f, 21f, -0.2f, 0.18f),
        CameraViewAngle.RIGHT to QuadTileCalibration(0.9f, -6f, 0.15f, -0.09f),
    )

    @Test
    fun missingKeysDefaultToIdentity() {
        val identity = QuadTileCalibration(scale = 1f, rotDeg = 0f, dx = 0f, dy = 0f)
        assertEquals(identity, QuadTileCalibration.IDENTITY)
        assertEquals(expected.mapValues { identity }, emptyPreferences().readQuadTileCalibrations())
    }

    @Test
    fun defaultLayoutTilesTheEntireContentIncludingCarBay() {
        val width = 1543f
        val height = 593f
        val tiles = calibratedQuadLayout(width, height, emptyMap())
        assertEquals(expected.keys, tiles.mapNotNull { it.angle }.toSet())
        assertEquals(width * height, tiles.sumOf { (it.rect.width * it.rect.height).toDouble() }.toFloat(), 0.125f)
        for ((i, tile) in tiles.withIndex()) {
            val r = tile.rect
            assertEquals(QuadTileCalibration.IDENTITY, tile.warp)
            assertTrue(r.left >= 0f && r.top >= 0f && r.right <= width && r.bottom <= height + 0.001f)
            for (other in tiles.drop(i + 1)) {
                val o = other.rect
                assertTrue(r.right <= o.left || o.right <= r.left || r.bottom <= o.top || o.bottom <= r.top)
            }
        }
    }

    @Test
    fun gestureClampsAndChangesOnlyItsOwnTile() {
        val base = calibratedQuadLayout(1600f, 640f, emptyMap())
        val warp = QuadTileCalibration.IDENTITY.adjust(1f, -1f, 3f, 70f)
        assertEquals(QuadTileCalibration(2f, 30f, 0.25f, -0.25f), warp)
        val tuned = calibratedQuadLayout(1600f, 640f, mapOf(CameraViewAngle.FRONT to warp))
        assertEquals(base.map { if (it.angle == CameraViewAngle.FRONT) it.copy(warp = warp) else it }, tuned)
    }

    @Test
    fun writesAllSlotsAndClampsStoredValues() {
        val prefs = mutablePreferencesOf()
        expected.forEach { (angle, tile) -> prefs.writeQuadTileCalibration(angle, tile) }
        assertEquals(expected, prefs.readQuadTileCalibrations())
        val front = CameraViewAngle.FRONT
        val rear = CameraViewAngle.REAR
        prefs.writeQuadTileCalibration(front, QuadTileCalibration(-2f, 99f, -1f, 1f))
        prefs.writeQuadTileCalibration(rear, QuadTileCalibration(3f, -99f, 1f, -1f))
        assertEquals(0.5f, prefs[floatPreferencesKey("quad_tile_FRONT_scale")])
        assertEquals(30f, prefs[floatPreferencesKey("quad_tile_FRONT_rot")])
        assertEquals(-0.25f, prefs[floatPreferencesKey("quad_tile_FRONT_dx")])
        assertEquals(0.25f, prefs[floatPreferencesKey("quad_tile_FRONT_dy")])
        assertEquals(2f, prefs[floatPreferencesKey("quad_tile_REAR_scale")])
        assertEquals(-30f, prefs[floatPreferencesKey("quad_tile_REAR_rot")])
        assertEquals(0.25f, prefs[floatPreferencesKey("quad_tile_REAR_dx")])
        assertEquals(-0.25f, prefs[floatPreferencesKey("quad_tile_REAR_dy")])
        assertEquals(expected + mapOf(
            front to QuadTileCalibration(0.5f, 30f, -0.25f, 0.25f),
            rear to QuadTileCalibration(2f, -30f, 0.25f, -0.25f),
        ), prefs.readQuadTileCalibrations())
    }

    @Test
    fun readClampsRawOutOfRangeValuesAndReplacesNaN() {
        val prefs = mutablePreferencesOf(
            floatPreferencesKey("quad_tile_LEFT_scale") to Float.NaN,
            floatPreferencesKey("quad_tile_LEFT_rot") to -40f,
            floatPreferencesKey("quad_tile_LEFT_dx") to 1f,
            floatPreferencesKey("quad_tile_LEFT_dy") to -2f,
        )
        assertEquals(QuadTileCalibration(1f, -30f, 0.25f, -0.25f), prefs.readQuadTileCalibrations()[CameraViewAngle.LEFT])
    }

    @Test
    fun jsonRoundTripPreservesAllSixteenValues() {
        val original = JSONObject()
        expected.forEach { (angle, tile) ->
            original.put("quad_tile_${angle.name}_scale", tile.scale.toDouble())
            original.put("quad_tile_${angle.name}_rot", tile.rotDeg.toDouble())
            original.put("quad_tile_${angle.name}_dx", tile.dx.toDouble())
            original.put("quad_tile_${angle.name}_dy", tile.dy.toDouble())
        }
        val prefs = mutablePreferencesOf()
        expected.forEach { (angle, tile) -> prefs.writeQuadTileCalibration(angle, tile) }
        val exported = JSONObject(exportLauncherConfig(prefs).toString())
        val restored = mutablePreferencesOf()
        applyLauncherConfig(restored, exported)
        assertEquals(original.keys().asSequence().toSet(), exported.keys().asSequence().filter { it.startsWith("quad_tile_") }.toSet())
        original.keys().forEach { key -> assertEquals(original.getDouble(key), exported.getDouble(key), 0.0) }
        assertEquals(expected, restored.readQuadTileCalibrations())
    }
}
