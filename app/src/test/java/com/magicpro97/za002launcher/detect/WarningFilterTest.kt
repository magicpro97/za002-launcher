package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [Warning.isValidBox] — the shared geometric filter that rejects full-frame and
 * edge-hugging artifacts before they reach the [Tracker].
 *
 * Root cause reference: FrameDetector.kt:22 `NEAR_THRESHOLD = 0.32f` lowers the confidence gate
 * enough for the model to output full-frame boxes [0,0,1,1] at ~0.33 confidence. Without this
 * filter those boxes produce `distanceMeters < 1m → RED → COLLISION alert` on every frame.
 */
class WarningFilterTest {

    // Helper — creates a Warning with minimal valid fields.
    private fun w(l: Float, t: Float, r: Float, b: Float) = Warning(
        objectClass = ObjectClass.CAR,
        confidence = 0.5f,
        left = l, top = t, right = r, bottom = b,
        distanceM = 10f,
        level = WarnLevel.YELLOW,
    )

    @Test
    fun normalBoxPassesFilter() {
        // A car occupying the right third of the frame — normal detection.
        val box = w(210f, 36f, 310f, 108f)  // 100×72 px = 15.6% of 320×144
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun fullFrameBoxIsRejected() {
        // SSD artifact: box maps to [0, 0, 1, 1] after tile mapping — 100% area, 4 edges.
        val box = w(0f, 0f, 320f, 144f)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun boxExceeding55PercentAreaIsRejected() {
        // 56% area — just over MAX_BOX_AREA_FRAC = 0.55.
        // 258×100 = 25800 / 46080 = 55.99%
        val box = w(0f, 0f, 258f, 100f)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun boxBelow55PercentAreaPasses() {
        // 54% area — just under threshold.
        // 253×99 = 25047 / 46080 = 54.4%
        val box = w(0f, 0f, 253f, 99f)
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun threeEdgeHuggingBoxIsRejected() {
        // Box touches left, top, and right within BOX_EDGE_FRAC (2%) = 6.4 px wide.
        // Right edge at 320 (frame width) = within 2%.
        val box = w(0f, 0f, 320f, 100f)  // left, top, right all within 2%
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun twoEdgeHuggingBoxPasses() {
        // A box in the top-left corner — only 2 edges. Should pass.
        val box = w(0f, 0f, 80f, 60f)  // left + top only
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun tooSmallWidthIsRejected() {
        // Width one pixel below MIN_OBJECT_PX = 21f.
        val box = w(50f, 50f, 50f + MIN_OBJECT_PX - 1f, 50f + MIN_OBJECT_PX)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun tooSmallHeightIsRejected() {
        val box = w(50f, 50f, 50f + MIN_OBJECT_PX, 50f + MIN_OBJECT_PX - 1f)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun exactMinSizeBoxPasses() {
        val box = w(50f, 50f, 50f + MIN_OBJECT_PX, 50f + MIN_OBJECT_PX)
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun nearThresholdLoweredScenario() {
        // With NEAR_THRESHOLD = 0.32f the model outputs a near-full-frame box at confidence 0.33.
        // This was the actual symptom: constant RED collision alert every frame.
        val fullFrame = w(2f, 1f, 318f, 143f)  // hugs left, top, right, bottom — 4 edges
        assertFalse("Near-full-frame box must be filtered", fullFrame.isValidBox(320f, 144f))
    }

    @Test
    fun realCarBoxAtCloseRangePassesFilter() {
        // Car at ~8 m taking about 20% of frame width, 25% height = 5% area.
        val carBox = w(120f, 50f, 184f, 86f)  // 64×36 = 2304 px = 5% of 46080
        assertTrue(carBox.isValidBox(320f, 144f))
    }
}
