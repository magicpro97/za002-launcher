package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.clearAllQuadTileCalibrations
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.readQuadTileCalibrations
import com.magicpro97.za002launcher.data.writeQuadTileCalibration
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class QuadTileCalibrationTest {

    private val expected = mapOf(
        CameraViewAngle.FRONT to QuadTileCalibration(1.2f, 3f, -0.08f, 0.04f),
        CameraViewAngle.REAR to QuadTileCalibration(1.1f, -12f, 0.11f, -0.14f),
        CameraViewAngle.LEFT to QuadTileCalibration(1.7f, 21f, -0.2f, 0.18f),
        CameraViewAngle.RIGHT to QuadTileCalibration(2.3f, -6f, 0.15f, -0.09f),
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
    fun gestureClampsToLockedScaleRangeOneToTwoPointFive() {
        val base = calibratedQuadLayout(1600f, 640f, emptyMap())
        val zoomedIn = QuadTileCalibration.IDENTITY.adjust(1f, -1f, 3f, 70f)
        assertEquals(QuadTileCalibration(2.5f, 30f, 0.25f, -0.25f), zoomedIn)
        val zoomedOut = QuadTileCalibration.IDENTITY.adjust(0f, 0f, 0.2f, 0f)
        assertEquals(QuadTileCalibration(1.0f, 0f, 0f, 0f), zoomedOut)
        val tuned = calibratedQuadLayout(1600f, 640f, mapOf(CameraViewAngle.FRONT to zoomedIn))
        assertEquals(base.map { if (it.angle == CameraViewAngle.FRONT) it.copy(warp = zoomedIn) else it }, tuned)
    }

    @Test
    fun writesAllSlotsAndClampsStoredValues() {
        val prefs = mutablePreferencesOf()
        expected.forEach { (angle, tile) -> prefs.writeQuadTileCalibration(angle, tile) }
        assertEquals(expected, prefs.readQuadTileCalibrations())
        val front = CameraViewAngle.FRONT
        val rear = CameraViewAngle.REAR
        prefs.writeQuadTileCalibration(front, QuadTileCalibration(-2f, 99f, -1f, 1f))
        prefs.writeQuadTileCalibration(rear, QuadTileCalibration(4f, -99f, 1f, -1f))
        // scale clamped to 1.0f == IDENTITY so key is removed cleanly
        assertEquals(null, prefs[floatPreferencesKey("quad_tile_FRONT_scale")])
        assertEquals(30f, prefs[floatPreferencesKey("quad_tile_FRONT_rot")])
        assertEquals(-0.25f, prefs[floatPreferencesKey("quad_tile_FRONT_dx")])
        assertEquals(0.25f, prefs[floatPreferencesKey("quad_tile_FRONT_dy")])
        assertEquals(2.5f, prefs[floatPreferencesKey("quad_tile_REAR_scale")])
        assertEquals(-30f, prefs[floatPreferencesKey("quad_tile_REAR_rot")])
        assertEquals(0.25f, prefs[floatPreferencesKey("quad_tile_REAR_dx")])
        assertEquals(-0.25f, prefs[floatPreferencesKey("quad_tile_REAR_dy")])
        assertEquals(
            expected + mapOf(
                front to QuadTileCalibration(1.0f, 30f, -0.25f, 0.25f),
                rear to QuadTileCalibration(2.5f, -30f, 0.25f, -0.25f),
            ),
            prefs.readQuadTileCalibrations(),
        )
    }

    @Test
    fun readClampsLegacySubOneScaleAndReplacesNaN() {
        val prefs = mutablePreferencesOf(
            floatPreferencesKey("quad_tile_FRONT_scale") to 0.72f,
            floatPreferencesKey("quad_tile_LEFT_scale") to Float.NaN,
            floatPreferencesKey("quad_tile_LEFT_rot") to -40f,
            floatPreferencesKey("quad_tile_LEFT_dx") to 1f,
            floatPreferencesKey("quad_tile_LEFT_dy") to -2f,
        )
        assertEquals(1.0f, prefs.readQuadTileCalibrations()[CameraViewAngle.FRONT]!!.scale, 0f)
        assertEquals(QuadTileCalibration(1f, -30f, 0.25f, -0.25f), prefs.readQuadTileCalibrations()[CameraViewAngle.LEFT])
    }

    @Test
    fun jsonRoundTripPreservesAllSixteenValuesAndClampsLegacyScale() {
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
        val exportedQuadKeys = exported.keys().asSequence().filter { it.startsWith("quad_tile_") }.toSet()
        assertEquals(original.keys().asSequence().toSet(), exportedQuadKeys)
        original.keys().forEach { key -> assertEquals(original.getDouble(key), exported.getDouble(key), 0.0) }
        assertEquals(expected, restored.readQuadTileCalibrations())

        // Legacy JSON with scale < 1.0f is safely clamped to 1.0f on import.
        val legacySubOne = JSONObject().put("quad_tile_FRONT_scale", 0.65)
        val clamped = mutablePreferencesOf()
        applyLauncherConfig(clamped, legacySubOne)
        assertEquals(1.0f, clamped.readQuadTileCalibrations()[CameraViewAngle.FRONT]!!.scale, 0f)

        // Reset removes every quad_tile_* key cleanly.
        restored.clearAllQuadTileCalibrations()
        assertTrue(restored.asMap().keys.none { it.name.startsWith("quad_tile_") })
    }

    @Test
    fun computeQuadTileImageTransformCoversFixedCellAndScalesContentAroundCenter() {
        val cellW = 1576f
        val cellH = 190f
        val bmpW = 256f
        val bmpH = 144f
        for (angle in QuadTileCalibration.slots) {
            val base = computeQuadTileImageTransform(
                bmpW = bmpW,
                bmpH = bmpH,
                cellW = cellW,
                cellH = cellH,
                angle = angle,
                inset = QuadTileInset.NONE,
                warp = QuadTileCalibration.IDENTITY,
            )
            // Fixed cell bounds never change.
            assertEquals(cellW, base.cellW, 1e-4f)
            assertEquals(cellH, base.cellH, 1e-4f)
            // At scale=1.0, dx=0, dy=0, rot=0, image completely fills the fixed cell with zero black gaps.
            assertTrue("baseDstLeft <= 0 for $angle", base.baseDstLeft <= 1e-3f)
            assertTrue("baseDstTop <= 0 for $angle", base.baseDstTop <= 1e-3f)
            assertTrue("baseDstRight >= cellW for $angle", base.baseDstRight >= cellW - 1e-3f)
            assertTrue("baseDstBottom >= cellH for $angle", base.baseDstBottom >= cellH - 1e-3f)

            // Pinch zoom 2.0x keeps fixed cell size while doubling image-point separation around cell center.
            val zoomed = computeQuadTileImageTransform(
                bmpW = bmpW,
                bmpH = bmpH,
                cellW = cellW,
                cellH = cellH,
                angle = angle,
                inset = QuadTileInset.NONE,
                warp = QuadTileCalibration(scale = 2.0f),
            )
            assertEquals(cellW, zoomed.cellW, 1e-4f)
            assertEquals(cellH, zoomed.cellH, 1e-4f)
            assertEquals(2.0f, zoomed.warpScale, 1e-4f)
            val p1Base = base.mapNormalizedSourcePoint(0.25f, 0.3f)
            val p2Base = base.mapNormalizedSourcePoint(0.75f, 0.7f)
            val p1Zoom = zoomed.mapNormalizedSourcePoint(0.25f, 0.3f)
            val p2Zoom = zoomed.mapNormalizedSourcePoint(0.75f, 0.7f)
            val dBase = hypot(p2Base.first - p1Base.first, p2Base.second - p1Base.second)
            val dZoom = hypot(p2Zoom.first - p1Zoom.first, p2Zoom.second - p1Zoom.second)
            assertEquals(dBase * 2.0f, dZoom, 1e-2f)

            // Sub-1.0f scale is clamped to 1.0f.
            val subOne = computeQuadTileImageTransform(
                bmpW = bmpW,
                bmpH = bmpH,
                cellW = cellW,
                cellH = cellH,
                angle = angle,
                inset = QuadTileInset.NONE,
                warp = QuadTileCalibration(scale = 0.5f),
            )
            assertEquals(1.0f, subOne.warpScale, 1e-4f)
        }
    }
}
