package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LaneLevel
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The top-down map is geometry, so it is pinned here instead of by eye on a screenshot. */
class DetectMapTest {

    /** The pane's own panel: 320x190 at (80,100), 35 m band unless a test says otherwise. */
    private fun panel(rangeM: Float = 35f) = MapPanel(80f, 100f, 320f, 190f, rangeM)

    private fun warning(
        cls: ObjectClass = ObjectClass.CAR,
        distanceM: Float = 10f,
        centrePx: Float = MAP_FRAME_W / 2f,
        level: WarnLevel = WarnLevel.ORANGE,
        blind: Boolean = false,
        ttcS: Float? = null,
    ) = Warning(
        objectClass = cls, confidence = 0.9f,
        left = centrePx - 50f, top = 300f, right = centrePx + 50f, bottom = 400f,
        distanceM = distanceM, level = level, ttcS = ttcS, blind = blind,
    )

    @Test
    fun depthRunsFromTheBottomRowToExactlyTheLegalBand() {
        val p = panel()
        // 0 m sits on the ego's row, the band's own distance on the panel's top edge.
        assertEquals(p.bottom, mapBlob(warning(distanceM = 0f), p)!!.cy, 0.001f)
        assertEquals(p.top, mapBlob(warning(distanceM = 35f), p)!!.cy, 0.001f)
        // A 55 m object in the 100 m band sits 45% of the way up, not squashed onto the bottom.
        val far = mapBlob(warning(distanceM = 55f), panel(rangeM = 100f))!!
        assertEquals(100f + 190f * 0.45f, far.cy, 0.5f)
    }

    @Test
    fun objectBeyondTheBandOrOutsideThePanelIsNotDrawn() {
        val p = panel()
        assertNull(mapBlob(warning(distanceM = 36f), p))
        assertNull(mapBlob(warning(distanceM = Float.POSITIVE_INFINITY), p))
        // Its box hard against the frame's right edge at the band's own 35 m: 41.6 m off the axis,
        // 226 px on a 160 px half panel - dropped, not pinned to the edge.
        assertNull(mapBlob(warning(distanceM = 35f, centrePx = MAP_FRAME_W - 1f), p))
    }

    @Test
    fun lateralOffsetIsThePinholeAngleScaledLikeTheDepthAxis() {
        val p = panel()
        // Centred box: dead ahead, on the panel's centre line.
        assertEquals(p.centreX, mapBlob(warning(distanceM = 10f), p)!!.cx, 0.001f)
        // dx = 336 px at 10 m -> 336 * 10 / 672 = 5 m -> 5 * (190/35) px right of centre.
        val right = mapBlob(warning(distanceM = 10f, centrePx = MAP_FRAME_W / 2f + 336f), p)!!
        assertEquals(p.centreX + 5f * 190f / 35f, right.cx, 0.001f)
        val left = mapBlob(warning(distanceM = 10f, centrePx = MAP_FRAME_W / 2f - 336f), p)!!
        assertEquals(p.centreX - 5f * 190f / 35f, left.cx, 0.001f)
    }

    @Test
    fun silhouetteSizeIsTheRealWidthTimesTheSamePixelsPerMetre() {
        val p = panel()
        val car = mapBlob(warning(cls = ObjectClass.CAR, distanceM = 10f), p)!!
        assertEquals(1.8f * 190f / 35f, car.w, 0.001f)
        assertEquals(4.5f * 190f / 35f, car.h, 0.001f)
        // A far pedestrian in the 100 m band is under the floor: the floor keeps it visible.
        val dot = mapBlob(warning(cls = ObjectClass.PEDESTRIAN, distanceM = 90f), panel(100f))!!
        assertEquals(MIN_BLOB_PX, dot.w, 0.001f)
    }

    @Test
    fun dangerComesFromTheExistingBadgesNotFromTheColour() {
        assertNull(mapBlob(warning(level = WarnLevel.ORANGE), panel())!!.takeIf { it.danger })
        assertNotNull(mapBlob(warning(level = WarnLevel.ORANGE, blind = true), panel())!!.takeIf { it.danger })
        assertNotNull(mapBlob(warning(level = WarnLevel.RED, ttcS = 0.9f), panel())!!.takeIf { it.danger })
    }

    @Test
    fun laneBarsSitOnTheMeasuredOffsetAndShiftTogether() {
        val p = panel()
        // A lane 560 px wide at the bottom row, centred: bars 1.75 m each side of the centre.
        val centred = LaneFit(
            leftSlope = 0f, leftIntercept = 520f, rightSlope = 0f, rightIntercept = 1080f,
            topY = 432f, bottomY = 719f, offset = 0f, rows = 40,
        )
        val m = mapLane(centred, p)!!
        assertEquals(p.centreX - 1.75f * 190f / 35f, m.leftBottom, 0.001f)
        assertEquals(p.centreX + 1.75f * 190f / 35f, m.rightBottom, 0.001f)
        assertEquals(LaneLevel.GREEN, m.level)
        // The far end narrows toward the centre line: the pane reads as a road, not two rails.
        assertTrue(abs(m.leftTop - p.centreX) < abs(m.leftBottom - p.centreX))
        assertTrue(abs(m.rightTop - p.centreX) < abs(m.rightBottom - p.centreX))

        // Same lane, centre moved right by a quarter of the half frame: both bars move with it.
        val drift = centred.copy(offset = 0.25f)
        val d = mapLane(drift, p)!!
        val shiftPx = 0.25f * (MAP_FRAME_W / 2f) * (2f * LANE_HALF_M / 560f) * 190f / 35f
        assertEquals(m.leftBottom + shiftPx, d.leftBottom, 0.001f)
        assertEquals(m.rightBottom + shiftPx, d.rightBottom, 0.001f)
        assertEquals(LaneLevel.YELLOW, d.level)
    }

    @Test
    fun degenerateLaneWidthDrawsNothing() {
        val p = panel()
        val collapsed = LaneFit(0f, 800f, 0f, 800f, topY = 432f, bottomY = 719f, offset = 0f, rows = 9)
        assertNull(mapLane(collapsed, p))
    }

    @Test
    fun laneColourLadderIsWhiteYellowRed() {
        assertEquals(0xFFFFFFFF.toInt(), OverlayRenderer.LANE_HOLD)
        assertEquals(0xFFFFC107.toInt(), OverlayRenderer.LANE_DRIFT)
        assertEquals(0xFFF44336.toInt(), OverlayRenderer.LANE_OVER)
    }

    @Test
    fun downscaledCaptureFrameProjectsCentredObjectsAndLanesWithoutScaleDrift() {
        val p = panel()
        // Live ScreenCaptureService runs at 320x144: a centred car at x=160 must sit dead centre on the map.
        val liveCar = warning(distanceM = 20f, centrePx = 160f)
        val blob = mapBlob(liveCar, p, frameW = 320f)!!
        assertEquals(p.centreX, blob.cx, 0.001f)
        // Lane bars scaled by 1/5 (320px frame) must match the 1600px projection identically.
        val lane1600 = LaneFit(0f, 520f, 0f, 1080f, topY = 432f, bottomY = 719f, offset = 0.25f, rows = 40)
        val lane320 = LaneFit(0f, 104f, 0f, 216f, topY = 86f, bottomY = 143f, offset = 0.25f, rows = 10)
        val m1600 = mapLane(lane1600, p, frameW = 1600f)!!
        val m320 = mapLane(lane320, p, frameW = 320f)!!
        assertEquals(m1600.leftBottom, m320.leftBottom, 0.01f)
        assertEquals(m1600.rightBottom, m320.rightBottom, 0.01f)
    }

    @Test
    fun displayRangeAndBoostZoomInForCityTrafficAndZoomOutOnHighway() {
        // City crawl (0..15 km/h): tight 16 m horizon + 1.45x boost so nearby vehicles look big & clear.
        assertEquals(16f, displayMapRangeM(0f), 0.01f)
        assertEquals(16f, displayMapRangeM(15f), 0.01f)
        assertEquals(1.45f, displayBlobBoost(10f), 0.01f)

        // Urban 35 km/h: 24 m horizon; arterial 60 km/h: 38 m; highway 100 km/h: 75 m; fast 130+: 100 m.
        assertEquals(24f, displayMapRangeM(35f), 0.01f)
        assertEquals(38f, displayMapRangeM(60f), 0.01f)
        assertEquals(55f, displayMapRangeM(80f), 0.01f)
        assertEquals(75f, displayMapRangeM(100f), 0.01f)
        assertEquals(100f, displayMapRangeM(130f), 0.01f)
        assertEquals(100f, displayMapRangeM(160f), 0.01f)

        // Monotonic increase in range and monotonic decrease in close-up boost as speed rises.
        assertTrue(displayMapRangeM(25f) > displayMapRangeM(10f))
        assertTrue(displayMapRangeM(50f) > displayMapRangeM(25f))
        assertTrue(displayBlobBoost(20f) > displayBlobBoost(50f))
        assertEquals(1.0f, displayBlobBoost(90f), 0.01f)

        // Readable minimum silhouette sizes ensure motorcycles & cars never shrink into tiny specks.
        assertTrue(minDisplayBlobDp(ObjectClass.MOTORCYCLE).first >= 12f)
        assertTrue(minDisplayBlobDp(ObjectClass.CAR).first >= 20f)
        assertTrue(minDisplayBlobDp(ObjectClass.TRUCK).second > minDisplayBlobDp(ObjectClass.CAR).second)
    }
}
