package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.AdasFrame
import com.magicpro97.za002launcher.domain.adas.FisheyeEstimate
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.ULTRA_CLOSE_M
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.isUltraClose
import com.magicpro97.za002launcher.domain.adas.metresText
import com.magicpro97.za002launcher.domain.adas.selectEmergencyAlert
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BevStitchCalibrationTest {

    @Test
    fun identityHomographyMatchesUnitSquare() {
        val id = BevTileHomography.IDENTITY
        for (u in listOf(0f, 0.25f, 0.5f, 1f)) {
            for (v in listOf(0f, 0.5f, 1f)) {
                val (mu, mv) = id.map(u, v)
                assertEquals(u, mu, 1e-5f)
                assertEquals(v, mv, 1e-5f)
            }
        }
    }

    @Test
    fun unitSquareToQuadMapsAllFourCornersExactly() {
        val h = unitSquareToQuadColumnMajor(
            0.18f, 0.02f,
            0.82f, 0.02f,
            0.96f, 0.98f,
            0.04f, 0.98f,
        )
        fun eval(u: Float, v: Float): Pair<Float, Float> {
            val x = h[0] * u + h[3] * v + h[6]
            val y = h[1] * u + h[4] * v + h[7]
            val w = h[2] * u + h[5] * v + h[8]
            return (x / w) to (y / w)
        }
        val (x0, y0) = eval(0f, 0f)
        val (x1, y1) = eval(1f, 0f)
        val (x2, y2) = eval(1f, 1f)
        val (x3, y3) = eval(0f, 1f)
        assertEquals(0.18f, x0, 1e-4f); assertEquals(0.02f, y0, 1e-4f)
        assertEquals(0.82f, x1, 1e-4f); assertEquals(0.02f, y1, 1e-4f)
        assertEquals(0.96f, x2, 1e-4f); assertEquals(0.98f, y2, 1e-4f)
        assertEquals(0.04f, x3, 1e-4f); assertEquals(0.98f, y3, 1e-4f)
    }

    @Test
    fun frontDefaultHomographyStraightensConvergingPerspective() {
        val front = BevTileHomography.defaultFor(CameraViewAngle.FRONT)
        assertTrue(front.topWidthScale < front.bottomWidthScale)
        val (topLeftU, _) = front.map(0f, 0f)
        val (topRightU, _) = front.map(1f, 0f)
        val (botLeftU, _) = front.map(0f, 1f)
        val (botRightU, _) = front.map(1f, 1f)
        assertTrue("Top span in source UV must be narrower than bottom span", (topRightU - topLeftU) < (botRightU - botLeftU))
    }

    @Test
    fun bevMatricesStayFiniteAndPositiveWAcrossAllViewports() {
        for ((w, h) in listOf(480 to 286, 594 to 640, 1576 to 640)) {
            val layout = quadTwoPieceLayout(w.toFloat(), h.toFloat())
            for (angle in CameraMap.angles) {
                val region = layout.region(angle)
                val bounds = region.drawBounds
                val tile = computeQuadTileImageTransform(
                    640f, 360f, bounds.width, bounds.height,
                    angle, QuadTileInset(), QuadTileCalibration.IDENTITY,
                    region.visibleAnchor.x - bounds.left, region.visibleAnchor.y - bounds.top,
                )
                val mat = CameraGlMath.buildBevTilePxToQuadMatrix(
                    tile, 640f, 360f, bounds.left, bounds.top, 0, false, false,
                    BevTileHomography.defaultFor(angle),
                )
                assertTrue(mat.all { it.isFinite() })
                val px = region.visibleAnchor.x
                val py = region.visibleAnchor.y
                val hw = mat[2] * px + mat[5] * py + mat[8]
                assertTrue("Homogeneous w must be positive at anchor for $angle", hw > 0.1f)
            }
        }
    }

    @Test
    fun ultraCloseThresholdAndFormattingWorkBelow50Cm() {
        assertEquals(0.5f, ULTRA_CLOSE_M, 1e-5f)
        assertTrue(isUltraClose(0.35f))
        assertTrue(isUltraClose(0.49f))
        assertFalse(isUltraClose(0.50f))
        assertFalse(isUltraClose(1.20f))
        assertEquals("<50cm", metresText(0.35f))
        assertEquals("<2m", metresText(0.80f))
        assertEquals("3m", metresText(3.0f))

        val raw = Warning(
            objectClass = ObjectClass.PEDESTRIAN,
            confidence = 0.85f,
            left = 120f, top = 80f, right = 200f, bottom = 175f,
            distanceM = 1.5f, level = WarnLevel.RED,
        )
        val cal = raw.calibrated(SurroundSide.FRONT, FisheyeEstimate(metres = 0.35f, sigmaM = 0.05f, source = FisheyeEstimate.Source.HYBRID))
        assertEquals(0.35f, cal.distanceM, 1e-4f)
        assertTrue(isUltraClose(cal.distanceM))

        val track = Track(id = 1, warning = cal, vxPxPerS = 0f, vyPxPerS = 0f, trail = emptyList())
        val frame = Frame(
            bitmap = null,
            tracks = listOf(track),
            ghosts = emptyList(),
            lane = null,
            detectMs = 50L,
            surround = SurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT, WarnLevel.RED, 0.35f, listOf(track), 1000L, 1),
            ),
        )
        val alert = selectEmergencyAlert(frame)
        assertNotNull(alert)
        assertEquals(AdasAlertKind.COLLISION, alert!!.kind)
        assertTrue(alert.ultraClose)
    }
}
