package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.detect.gl.CameraGlShaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class FisheyeDewarpTest {
    @Test
    fun centerMapsToOpticalCenter() {
        val (u, v) = Vf3FisheyeLens.dewarpQuadUv(0.5f, 0.5f)
        assertEquals(Vf3FisheyeLens.cxNorm, u, 1e-6f)
        assertEquals(Vf3FisheyeLens.cyNorm, v, 1e-6f)
    }

    @Test
    fun entireRectifiedQuadStaysStrictlyInsideValidFisheyeSensor() {
        val marginU = 0.5f / 640f
        val marginV = 0.5f / 360f
        for (i in 0..20) {
            val uRect = i / 20f
            for (j in 0..20) {
                val vRect = j / 20f
                val (uSrc, vSrc) = Vf3FisheyeLens.dewarpQuadUv(uRect, vRect)
                assertTrue("uSrc=$uSrc out of bounds at ($uRect,$vRect)", uSrc in marginU..(1f - marginU))
                assertTrue("vSrc=$vSrc out of bounds at ($uRect,$vRect)", vSrc in marginV..(1f - marginV))
            }
        }
    }

    @Test
    fun straightWorldLinesBecomeStraightAfterDewarp() {
        // Project a horizontal 3D line (y = 0.6, z = 1.0, x in [-1.5..1.5]) through the fisheye lens
        // and verify that its rectified image coordinates lie on a single straight horizontal line.
        val yWorld = 0.6
        val expectedVRect = (0.5 + yWorld / Vf3FisheyeLens.invFyOut).toFloat()
        for (step in -6..6) {
            val xWorld = step * 0.25
            val uRect = (0.5 + xWorld / Vf3FisheyeLens.invFxOut).toFloat()
            if (uRect !in 0.05f..0.95f) continue

            // Forward fisheye projection of (xWorld, yWorld, 1.0)
            val r = hypot(xWorld, yWorld)
            val theta = atan2(r, 1.0)
            val scale = if (r > 1e-8) Vf3FisheyeLens.distort(theta) / r else 1.0
            val uFish = (Vf3FisheyeLens.cxNorm + Vf3FisheyeLens.fxNorm * xWorld * scale).toFloat()
            val vFish = (Vf3FisheyeLens.cyNorm + Vf3FisheyeLens.fyNorm * yWorld * scale).toFloat()

            // Inverse dewarp at (uRect, expectedVRect) must sample the exact fisheye pixel (uFish, vFish)
            val (sampledU, sampledV) = Vf3FisheyeLens.dewarpQuadUv(uRect, expectedVRect)
            assertEquals("u mismatch at x=$xWorld", uFish, sampledU, 1e-5f)
            assertEquals("v mismatch at x=$xWorld", vFish, sampledV, 1e-5f)
        }
    }

    @Test
    fun dewarpReducesRadialCompressionSymmetrically() {
        val (uLeft, _) = Vf3FisheyeLens.dewarpQuadUv(0.1f, 0.5f)
        val (uRight, _) = Vf3FisheyeLens.dewarpQuadUv(0.9f, 0.5f)
        val dLeft = abs(uLeft - Vf3FisheyeLens.cxNorm)
        val dRight = abs(uRight - Vf3FisheyeLens.cxNorm)
        assertEquals(dLeft, dRight, 1e-5f)

        val (_, vTop) = Vf3FisheyeLens.dewarpQuadUv(0.5f, 0.1f)
        val (_, vBot) = Vf3FisheyeLens.dewarpQuadUv(0.5f, 0.9f)
        val dTop = abs(vTop - Vf3FisheyeLens.cyNorm)
        val dBot = abs(vBot - Vf3FisheyeLens.cyNorm)
        assertEquals(dTop, dBot, 1e-5f)
    }

    @Test
    fun fragmentShaderIncludesUnifiedDewarpUniformsAndFunction() {
        val frag = CameraGlShaders.fragment
        assertTrue(frag.contains("uniform int uDewarpEnabled;"))
        assertTrue(frag.contains("uniform highp vec4 uDewarpIntrinsic;"))
        assertTrue(frag.contains("uniform highp vec4 uDewarpRect;"))
        assertTrue(frag.contains("highp vec2 dewarpUv(highp vec2 uvRect)"))
        assertTrue(frag.contains("uvQuad = dewarpUv(uvQuad);"))
    }
}
