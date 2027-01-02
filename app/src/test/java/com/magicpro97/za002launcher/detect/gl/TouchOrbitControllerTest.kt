package com.magicpro97.za002launcher.detect.gl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchOrbitControllerTest {

    @Test
    fun dragUpdatesYawAndClampsPitch() {
        val orbit = TouchOrbitController(initialYawDeg = 10f, initialPitchDeg = 40f)
        orbit.onDrag(dxPx = 100f, dyPx = -500f, dtSec = 0.016f)
        assertTrue("Yaw should wrap into [0, 360)", orbit.yawDeg in 0f..360f)
        assertEquals(TouchOrbitController.MIN_PITCH_DEG, orbit.pitchDeg, 0.01f)

        orbit.onDrag(dxPx = 0f, dyPx = 1000f, dtSec = 0.016f)
        assertEquals(TouchOrbitController.MAX_PITCH_DEG, orbit.pitchDeg, 0.01f)
    }

    @Test
    fun inertiaDecaysSmoothlyToRest() {
        val orbit = TouchOrbitController(initialYawDeg = 0f, initialPitchDeg = 40f)
        orbit.onDrag(dxPx = -120f, dyPx = 0f, dtSec = 0.016f)
        val yawAfterDrag = orbit.yawDeg

        var moved = false
        for (i in 0 until 20) {
            if (orbit.step(0.016f)) moved = true
        }
        assertTrue("Inertia should keep moving after drag", moved)
        assertTrue("Yaw should advance from inertia", orbit.yawDeg != yawAfterDrag)

        // Advance long enough for exponential damping to settle
        repeat(200) { orbit.step(0.05f) }
        assertFalse("Camera should come to rest", orbit.step(0.05f))
    }

    @Test
    fun snapToTopDownAndToggleBackTo3d() {
        val orbit = TouchOrbitController()
        assertFalse(orbit.isTopDown)

        orbit.snapToTopDown()
        repeat(120) { orbit.step(0.016f) }
        assertTrue("Should reach top-down view", orbit.isTopDown)
        assertEquals(TouchOrbitController.TOP_DOWN_PITCH_DEG, orbit.pitchDeg, 0.2f)

        orbit.toggleTopDown()
        repeat(120) { orbit.step(0.016f) }
        assertFalse("Toggle should return to 3D orbit", orbit.isTopDown)
        assertEquals(TouchOrbitController.DEFAULT_3D_PITCH_DEG, orbit.pitchDeg, 0.2f)
    }

    @Test
    fun mvpMatrixIsFinite() {
        val orbit = TouchOrbitController()
        val mvp = orbit.computeMvpMatrix(aspect = 16f / 9f)
        assertEquals(16, mvp.size)
        assertTrue("All MVP entries must be finite", mvp.all { it.isFinite() })
    }
}
