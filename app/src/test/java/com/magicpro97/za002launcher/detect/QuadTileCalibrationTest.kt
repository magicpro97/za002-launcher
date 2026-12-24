package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.camera.clearAllQuadTileCalibrations
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.camera.readQuadTileCalibrations
import com.magicpro97.za002launcher.data.camera.writeQuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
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
    fun twoPieceLayoutCoversEveryCameraAngleAndClampsGestureAdjustments() {
        val layout = quadTwoPieceLayout(1576f, 640f)
        assertEquals(expected.keys, layout.regionsInPaintOrder.map { it.angle }.toSet())
        val zoomedIn = QuadTileCalibration.IDENTITY.adjust(1f, -1f, 3f, 70f)
        assertEquals(QuadTileCalibration(2.5f, 30f, 0.25f, -0.25f), zoomedIn)
        val zoomedOut = QuadTileCalibration.IDENTITY.adjust(0f, 0f, 0.2f, 0f)
        assertEquals(QuadTileCalibration(1.0f, 0f, 0f, 0f), zoomedOut)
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
    fun computeQuadTileImageTransformCoversFeatherDrawBoundsWithRearBiasAcrossScalesAndAspects() {
        val layouts = listOf(
            quadTwoPieceLayout(480f, 286f),
            quadTwoPieceLayout(1576f, 640f),
            quadTwoPieceLayout(594f, 640f),
        )
        val bitmapSizes = listOf(512f to 288f, 288f to 512f)
        val scales = listOf(1.0f, 1.5f, 2.0f, 2.5f)

        for (layout in layouts) {
            for (region in layout.regionsInPaintOrder) {
                val db = region.drawBounds
                val localAnchorX = region.visibleAnchor.x - db.left
                val localAnchorY = region.visibleAnchor.y - db.top
                for ((bmpW, bmpH) in bitmapSizes) {
                    val base = computeQuadTileImageTransform(
                        bmpW = bmpW,
                        bmpH = bmpH,
                        cellW = db.width,
                        cellH = db.height,
                        angle = region.angle,
                        inset = QuadTileInset.NONE,
                        warp = QuadTileCalibration.IDENTITY,
                        anchorX = localAnchorX,
                        anchorY = localAnchorY,
                    )
                    // Base cover-scale strictly encloses drawBounds (including entire feather band) with zero black gaps.
                    assertTrue("baseDstLeft <= 0 for ${region.angle}", base.baseDstLeft <= 1e-3f)
                    assertTrue("baseDstTop <= 0 for ${region.angle}", base.baseDstTop <= 1e-3f)
                    assertTrue("baseDstRight >= drawW for ${region.angle}", base.baseDstRight >= db.width - 1e-3f)
                    assertTrue("baseDstBottom >= drawH for ${region.angle}", base.baseDstBottom >= db.height - 1e-3f)
                    assertEquals(localAnchorX, base.pivotX, 1e-3f)
                    assertEquals(localAnchorY, base.pivotY, 1e-3f)

                    for (s in scales) {
                        val zoomed = computeQuadTileImageTransform(
                            bmpW = bmpW,
                            bmpH = bmpH,
                            cellW = db.width,
                            cellH = db.height,
                            angle = region.angle,
                            inset = QuadTileInset.NONE,
                            warp = QuadTileCalibration(scale = s),
                            anchorX = localAnchorX,
                            anchorY = localAnchorY,
                        )
                        assertEquals(s, zoomed.warpScale, 1e-4f)
                        val p1Base = base.mapNormalizedSourcePoint(0.25f, 0.30f)
                        val p2Base = base.mapNormalizedSourcePoint(0.75f, 0.70f)
                        val p1Zoom = zoomed.mapNormalizedSourcePoint(0.25f, 0.30f)
                        val p2Zoom = zoomed.mapNormalizedSourcePoint(0.75f, 0.70f)
                        val dBase = hypot(p2Base.first - p1Base.first, p2Base.second - p1Base.second)
                        val dZoom = hypot(p2Zoom.first - p1Zoom.first, p2Zoom.second - p1Zoom.second)
                        assertEquals(dBase * s, dZoom, 1e-1f)
                    }

                    // Sub-1.0f scale is clamped to 1.0f.
                    val subOne = computeQuadTileImageTransform(
                        bmpW = bmpW,
                        bmpH = bmpH,
                        cellW = db.width,
                        cellH = db.height,
                        angle = region.angle,
                        inset = QuadTileInset.NONE,
                        warp = QuadTileCalibration(scale = 0.5f),
                        anchorX = localAnchorX,
                        anchorY = localAnchorY,
                    )
                    assertEquals(1.0f, subOne.warpScale, 1e-4f)
                }
            }
        }
    }

    @Test
    fun leftAndRightDefaultFocusBiasesSamplingTowardRearInBothPortraitAndLandscape() {
        // Portrait surround orientation (top = front, bottom = rear): v > 0.5 samples more rear.
        val (lPortU, lPortV) = defaultQuadSourceFocus(CameraViewAngle.LEFT, 288f, 512f)
        val (rPortU, rPortV) = defaultQuadSourceFocus(CameraViewAngle.RIGHT, 288f, 512f)
        assertEquals(0.50f, lPortU, 1e-4f)
        assertEquals(0.50f, rPortU, 1e-4f)
        assertTrue("portrait LEFT focusV=$lPortV must shift toward rear (>0.6)", lPortV >= 0.65f)
        assertTrue("portrait RIGHT focusV=$rPortV must shift toward rear (>0.6)", rPortV >= 0.65f)

        // Landscape upright orientation (17-08-05_004.png): LEFT rear is u->0, RIGHT rear is u->1.
        val (lLandU, lLandV) = defaultQuadSourceFocus(CameraViewAngle.LEFT, 512f, 288f)
        val (rLandU, rLandV) = defaultQuadSourceFocus(CameraViewAngle.RIGHT, 512f, 288f)
        assertTrue("landscape LEFT focusU=$lLandU must shift toward u=0 rear (<0.4)", lLandU <= 0.38f)
        assertTrue("landscape RIGHT focusU=$rLandU must shift toward u=1 rear (>0.6)", rLandU >= 0.62f)
        assertEquals(0.50f, lLandV, 1e-4f)
        assertEquals(0.50f, rLandV, 1e-4f)

        // Verify actual crop window shifts toward rear vs neutral 0.50 focus on Fullscreen 1576×640.
        val layout = quadTwoPieceLayout(1576f, 640f)
        val leftDb = layout.left.drawBounds
        val neutral = computeQuadTileImageTransform(
            bmpW = 288f, bmpH = 512f, cellW = leftDb.width, cellH = leftDb.height,
            angle = CameraViewAngle.LEFT, inset = QuadTileInset.NONE, warp = QuadTileCalibration.IDENTITY,
            anchorX = leftDb.width * 0.5f, anchorY = leftDb.height * 0.5f,
            sourceFocusU = 0.5f, sourceFocusV = 0.5f,
        )
        val rearBiased = computeQuadTileImageTransform(
            bmpW = 288f, bmpH = 512f, cellW = leftDb.width, cellH = leftDb.height,
            angle = CameraViewAngle.LEFT, inset = QuadTileInset.NONE, warp = QuadTileCalibration.IDENTITY,
            anchorX = leftDb.width * 0.5f, anchorY = leftDb.height * 0.5f,
        )
        // Shifting image upward (more negative baseDstTop) exposes larger v (closer to rear v=1.0).
        assertTrue("rear-biased portrait LEFT must shift baseDstTop more negative (${rearBiased.baseDstTop} < ${neutral.baseDstTop})",
            rearBiased.baseDstTop < neutral.baseDstTop - 50f)
    }
}
