package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the car pane's pure rules: plate cleaning, bubble clamping, two distinct models. */
class CarLayoutTest {

    @Test
    fun plateIsOneLineAtMostTwelveChars() {
        assertEquals("TMAS", sanitizePlate("TMAS"))
        assertEquals("XE CUA TOI", sanitizePlate("  XE CUA TOI  "))
        // A newline is folded to a space, never kept, and the result is capped at PLATE_MAX.
        assertEquals("AB CDEFGHIJK", sanitizePlate("AB\nCDEFGHIJKLMNOP"))
        assertEquals(PLATE_MAX, sanitizePlate("1234567890123456").length)
    }

    @Test
    fun emptyPlateFallsBackToDefault() {
        assertEquals(DEFAULT_PLATE, sanitizePlate(""))
        assertEquals(DEFAULT_PLATE, sanitizePlate("   "))
        assertEquals(DEFAULT_PLATE, sanitizePlate("\n\r"))
    }

    @Test
    fun streakDurationFallsWithSpeedAndStaysOnScreen() {
        // No speed, no streaks; a parked car does not slide.
        assertNull(streakDurationMs(null))
        assertNull(streakDurationMs(0))
        // Faster = shorter cycle, and the clamps hold at both ends.
        val at20 = streakDurationMs(20)!!
        val at60 = streakDurationMs(60)!!
        assertTrue(at60 < at20)
        assertEquals(STREAK_MS_PER_KMH / 20, at20)
        assertEquals(STREAK_MS_MIN, streakDurationMs(400))
        assertEquals(STREAK_MS_MAX, streakDurationMs(1))
    }

    @Test
    fun bubbleClampsToPanelBounds() {
        val size = 56f
        // top-left corner of each edge stays on the panel
        assertEquals(0f, clampBubble(-40f, -40f, size).first)
        assertEquals(0f, clampBubble(-40f, -40f, size).second)
        assertEquals(1600f - size, clampBubble(9999f, 9999f, size).first)
        assertEquals(720f - size, clampBubble(9999f, 9999f, size).second)
        // an in-bounds point is untouched
        assertEquals(300f to 200f, clampBubble(300f, 200f, size))
    }

    @Test
    fun atLeastTwoDistinctModels() {
        assertTrue("need two models to pick between", CAR_MODELS.size >= 2)
        assertNotEquals(CAR_MODELS[0].id, CAR_MODELS[1].id)
        // same camera, different body: the two models must not share proportions
        assertNotEquals(CAR_MODELS[0].width, CAR_MODELS[1].width)
        // an unknown saved id resolves to a real model
        assertEquals(CAR_MODELS[0].id, carModel("no-such-model").id)
    }

    @Test
    fun vf3ShipsAPhotoAndVf5StillDraws() {
        // The photo model must point at a resource; the vector-only model must not.
        assertNotNull(carModel("vf3").photo)
        assertNull(carModel("vf5").photo)
    }

    @Test
    fun fivePaintsMapToFiveDistinctDrawables() {
        val ids = CarColor.entries.map { carDrawable(it) }
        assertEquals(5, CarColor.entries.size)
        // No colour may share another's render, and none may be the "unset" resource id 0.
        assertEquals(5, ids.toSet().size)
        assertTrue(ids.none { it == 0 })
        assertEquals(CarColor.YELLOW.res, carModel("vf3").photo)
    }

    @Test
    fun savedPaintWinsAndUnknownPaintFallsBackToYellow() {
        CarColor.entries.forEach { assertEquals(it, carColor(it.id)) }
        assertEquals(CarColor.YELLOW, carColor("no-such-colour"))
        assertEquals(CarColor.YELLOW, carColor(""))
    }

    @Test
    fun laneStatusFollowsTheGaps() {
        // The car the pane draws: 196.5 px wide, centred in the box, lanes where laneX puts them.
        val mid = CAR_BOX_H / 2f
        val left = laneX(mid)
        val right = laneX(mid, LANE_RIGHT_BOTTOM, LANE_RIGHT_TOP)
        val carW = CAR_BOX_H * 0.5f * VF3_ASPECT
        assertEquals(LaneState.HOLDING, laneStatus(CAR_BOX_W / 2f, left, right, carW))

        // Same lanes, body pushed onto each line: 30 px left is over the left line, not the right.
        assertEquals(LaneState.OVER_LEFT, laneStatus(CAR_BOX_W / 2f - 55f, left, right, carW))
        assertEquals(LaneState.OVER_RIGHT, laneStatus(CAR_BOX_W / 2f + 55f, left, right, carW))
        // Touching without crossing, and past the line.
        assertEquals(LaneState.NEAR_LEFT, laneStatus(CAR_BOX_W / 2f - 35f, left, right, carW))
        assertEquals(LaneState.NEAR_RIGHT, laneStatus(CAR_BOX_W / 2f + 35f, left, right, carW))
        assertEquals(LaneState.DEEP_LEFT, laneStatus(CAR_BOX_W / 2f - 80f, left, right, carW))
        assertEquals(LaneState.DEEP_RIGHT, laneStatus(CAR_BOX_W / 2f + 80f, left, right, carW))
    }

    @Test
    fun laneLinesAreStraightFromBottomToHorizon() {
        // The status and the drawing share this interpolation, so pin its ends and its midpoint.
        assertEquals(LANE_LEFT_BOTTOM, laneX(LANE_BOTTOM_Y), 0.01f)
        assertEquals(LANE_LEFT_TOP, laneX(LANE_TOP_Y), 0.01f)
        assertEquals(101f, laneX(LANE_BOTTOM_Y - 176f), 1f)
        assertTrue("the corridor narrows toward the top", laneX(100f) > laneX(300f))
    }
}
