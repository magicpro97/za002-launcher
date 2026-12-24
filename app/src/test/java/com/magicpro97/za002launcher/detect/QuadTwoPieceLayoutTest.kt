package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle

class QuadTwoPieceLayoutTest {

    private val viewports = listOf(
        480f to 286f,   // Home 4-Cam
        1576f to 640f,  // Fullscreen 360 4-Cam view
        1576f to 576f,  // Fullscreen 360 4-Cam calibration
        594f to 640f,   // Fullscreen 360 Mini-Quad
        342f to 204f,   // Settings Preview
        537f to 391f,   // Odd dimensions rounding stress
    )

    @Test
    fun twoPiecePolygonsPartitionViewportConvexlyWithExpectedSplitAndCarFootprint() {
        for ((w, h) in viewports) {
            val layout = quadTwoPieceLayout(w, h)
            assertEquals("frontSplitY on ${w}x${h}", h * QUAD_TWO_PIECE_FRONT_SPLIT_FRAC, layout.frontSplitY, 1e-3f)
            // Rear cluster keeps ~64% of viewport height.
            val rearClusterFrac = (h - layout.frontSplitY) / h
            assertTrue("rear cluster height frac=$rearClusterFrac", rearClusterFrac in 0.62f..0.65f)

            val allRegions = layout.regionsInPaintOrder
            assertEquals(QUAD_TWO_PIECE_PAINT_ORDER, allRegions.map { it.angle })

            var areaSum = 0f
            for (region in allRegions) {
                assertTrue("polygon convex for ${region.angle} on ${w}x${h}", isStrictlyConvexCw(region.polygon))
                assertTrue("sharpClip convex for ${region.angle} on ${w}x${h}", isStrictlyConvexCw(region.sharpClipPolygon))
                for (pt in region.polygon) {
                    assertTrue("x in [0..w]: $pt", pt.x >= -1e-3f && pt.x <= w + 1e-3f)
                    assertTrue("y in [0..h]: $pt", pt.y >= -1e-3f && pt.y <= h + 1e-3f)
                }
                // drawBounds must enclose polygon bounds completely (covers feather band).
                assertTrue(region.drawBounds.left <= region.bounds.left + 1e-3f)
                assertTrue(region.drawBounds.top <= region.bounds.top + 1e-3f)
                assertTrue(region.drawBounds.right >= region.bounds.right - 1e-3f)
                assertTrue(region.drawBounds.bottom >= region.bounds.bottom - 1e-3f)
                areaSum += polygonArea(region.polygon)
            }
            assertEquals("total polygon area == W*H on ${w}x${h}", w * h, areaSum, 0.5f)

            // Center VF3 car is dead-center, preserves VF3 0.53 aspect, and occupies < 8% area.
            val car = layout.centerCar
            assertEquals(w * 0.5f, car.centerX, 1e-3f)
            assertEquals(h * 0.5f, car.centerY, 1e-3f)
            assertEquals(VF3_ASPECT_W_OVER_H, car.width / car.height, 1e-3f)
            val carAreaFrac = (car.width * car.height) / (w * h)
            assertTrue("car area fraction $carAreaFrac < 0.08 on ${w}x${h}", carAreaFrac < 0.08f)
        }
    }

    @Test
    fun visibleAnchorsSitStrictlyInsideOwnRegionAndOutsideCenterCar() {
        for ((w, h) in viewports) {
            val layout = quadTwoPieceLayout(w, h)
            val car = layout.centerCar
            for (region in layout.regionsInPaintOrder) {
                val a = region.visibleAnchor
                assertEquals(
                    "visibleAnchor of ${region.angle} on ${w}x${h} must hit-test to itself",
                    region.angle,
                    hitTestQuadRegion(a.x, a.y, w, h),
                )
                assertFalse(
                    "visibleAnchor of ${region.angle} on ${w}x${h} must lie outside centerCar",
                    car.containsPoint(a.x, a.y),
                )
            }
        }
    }

    @Test
    fun hitTestQuadRegionCoversDenseGridAndAllBoundariesDeterministically() {
        for ((w, h) in viewports) {
            val splitY = h * QUAD_TWO_PIECE_FRONT_SPLIT_FRAC
            val cx = w * 0.5f
            val cy = h * 0.5f

            // Dense 50×50 grid inside [0..w] × [0..h]: never null and matches exact inequalities.
            for (iy in 0..50) {
                val py = h * (iy / 50f)
                for (ix in 0..50) {
                    val px = w * (ix / 50f)
                    val hit = hitTestQuadRegion(px, py, w, h)
                    val expected = when {
                        py <= splitY -> CameraViewAngle.FRONT
                        px <= cx && (py - cy) * cx >= (cx - px) * (h - cy) -> CameraViewAngle.REAR
                        px <= cx -> CameraViewAngle.LEFT
                        (py - cy) * (w - cx) >= (px - cx) * (h - cy) -> CameraViewAngle.REAR
                        else -> CameraViewAngle.RIGHT
                    }
                    assertEquals("grid ($px,$py) on ${w}x${h}", expected, hit)
                }
            }

            // Explicit corners, center, and out-of-bounds.
            assertEquals(CameraViewAngle.FRONT, hitTestQuadRegion(0f, 0f, w, h))
            assertEquals(CameraViewAngle.FRONT, hitTestQuadRegion(w, 0f, w, h))
            assertEquals(CameraViewAngle.FRONT, hitTestQuadRegion(cx, splitY, w, h))
            assertEquals(CameraViewAngle.REAR, hitTestQuadRegion(cx, cy, w, h))
            assertEquals(CameraViewAngle.REAR, hitTestQuadRegion(0f, h, w, h))
            assertEquals(CameraViewAngle.REAR, hitTestQuadRegion(w, h, w, h))
            assertNull(hitTestQuadRegion(-0.1f, h * 0.5f, w, h))
            assertNull(hitTestQuadRegion(w + 0.1f, h * 0.5f, w, h))
            assertNull(hitTestQuadRegion(w * 0.5f, -0.1f, w, h))
            assertNull(hitTestQuadRegion(w * 0.5f, h + 0.1f, w, h))
            assertNull(hitTestQuadRegion(10f, 10f, 0f, h))
            assertNull(hitTestQuadRegion(10f, 10f, w, 0f))
        }
    }

    @Test
    fun smoothstepFeatherMasksProduceExpectedTransitionBandsAndSymmetry() {
        // Fullscreen 1576×640 gets wide 36..48 px transition band; Home 480×286 gets 16..24 px.
        val fullHalf = computeFeatherHalfWidthPx(1576f, 640f)
        val homeHalf = computeFeatherHalfWidthPx(480f, 286f)
        val settingsHalf = computeFeatherHalfWidthPx(342f, 204f)
        assertTrue("Fullscreen total feather ${fullHalf * 2f} in 36..48", fullHalf * 2f in 36f..48f)
        assertTrue("Home total feather ${homeHalf * 2f} in 16..24", homeHalf * 2f in 16f..24f)
        assertTrue("Settings total feather ${settingsHalf * 2f} in 16..24", settingsHalf * 2f in 16f..24f)

        // FRONT vertical feather: 1.0 above band, 0.5 at split, 0.0 below band, strictly monotonic.
        val splitY = 640f * QUAD_TWO_PIECE_FRONT_SPLIT_FRAC
        assertEquals(1f, frontFeatherAlpha(splitY - fullHalf - 1f, splitY, fullHalf), 1e-4f)
        assertEquals(0.5f, frontFeatherAlpha(splitY, splitY, fullHalf), 1e-4f)
        assertEquals(0f, frontFeatherAlpha(splitY + fullHalf + 1f, splitY, fullHalf), 1e-4f)
        var prev = 1f
        for (i in 0..40) {
            val y = (splitY - fullHalf) + (2f * fullHalf) * (i / 40f)
            val a = frontFeatherAlpha(y, splitY, fullHalf)
            assertTrue("frontFeatherAlpha monotonic at y=$y", a <= prev + 1e-5f)
            prev = a
        }
        // Calibration sharp step (half == 0).
        assertEquals(1f, frontFeatherAlpha(splitY - 0.1f, splitY, 0f), 1e-4f)
        assertEquals(0f, frontFeatherAlpha(splitY + 0.1f, splitY, 0f), 1e-4f)

        // REAR diagonal feather: 1.0 deep inside bottom center, 0.5 on both diagonals, 0.0 far in LEFT/RIGHT, symmetric.
        val w = 1576f
        val h = 640f
        assertEquals(1f, rearFeatherAlpha(w * 0.5f, h - 10f, w, h, fullHalf), 1e-4f)
        assertEquals(0f, rearFeatherAlpha(10f, h * 0.5f, w, h, fullHalf), 1e-4f)
        assertEquals(0f, rearFeatherAlpha(w - 10f, h * 0.5f, w, h, fullHalf), 1e-4f)
        // Midpoint of bottom-left diagonal: (w/4, 3h/4), midpoint of bottom-right diagonal: (3w/4, 3h/4).
        assertEquals(0.5f, rearFeatherAlpha(w * 0.25f, h * 0.75f, w, h, fullHalf), 1e-3f)
        assertEquals(0.5f, rearFeatherAlpha(w * 0.75f, h * 0.75f, w, h, fullHalf), 1e-3f)
        // Left-right mirror symmetry.
        for (px in listOf(120f, 350f, 600f)) {
            for (py in listOf(380f, 500f, 610f)) {
                assertEquals(
                    rearFeatherAlpha(px, py, w, h, fullHalf),
                    rearFeatherAlpha(w - px, py, w, h, fullHalf),
                    1e-4f,
                )
            }
        }
    }

    private fun isStrictlyConvexCw(poly: List<Point2F>): Boolean {
        if (poly.size < 3) return false
        val n = poly.size
        for (i in 0 until n) {
            val a = poly[i]
            val b = poly[(i + 1) % n]
            val c = poly[(i + 2) % n]
            // In Y-down coordinates, CW turns have positive 2D cross product (b - a) × (c - b) > 0.
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross <= 0f) return false
        }
        return true
    }

    private fun polygonArea(poly: List<Point2F>): Float {
        var sum = 0f
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) * 0.5f
    }
}
