package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun cameraStMatrix(turn: Int, mirror: Boolean = false, sx: Float = 1f, sy: Float = 1f, tx: Float = 0f, ty: Float = 0f): FloatArray {
    val (a, b, c, d) = when (turn) {
        0 -> listOf(1f, 0f, 0f, -1f)
        1 -> listOf(0f, -1f, -1f, 0f)
        2 -> listOf(-1f, 0f, 0f, 1f)
        else -> listOf(0f, 1f, 1f, 0f)
    }
    val m = if (mirror) -1f else 1f
    return floatArrayOf(
        a * sx, c * sy * m, 0f, 0f, b * sx, d * sy * m, 0f, 0f,
        0f, 0f, 1f, 0f,
        tx + sx * (1f - a - b) / 2f, ty + sy * (1f - (c + d) * m) / 2f, 0f, 1f,
    )
}

class CameraGlMathTest {
    @Test
    fun stripsAllEightOrientationsWhileRetainingStrideCrop() {
        val sx = 1278f / 1280
        val sy = 718f / 720
        val tx = 1f / 1280
        val ty = 1f / 720
        for (turn in 0..3) for (flip in listOf(false, true)) {
            val st = cameraStMatrix(turn, flip, sx, sy, tx, ty)
            val result = CameraGlMath.computeRawToOesMatrix(st)
            assertEquals(turn * 90, CameraGlMath.extractStRot(st))
            assertEquals(sx, result[0], 1e-5f)
            assertEquals(sy, result[4], 1e-5f)
            assertEquals(tx, result[6], 1e-5f)
            assertEquals(ty, result[7], 1e-5f)
        }
    }

    @Test
    fun warpedTileMatrixRoundTripsAll256OrientationsInEachViewport() {
        for ((width, height) in listOf(464 to 354, 1576 to 640, 594 to 640, 464 to 604)) {
            val layout = quadTwoPieceLayout(width.toFloat(), height.toFloat())
            for (turn in 0..3) for (angle in CameraMap.angles) for (rotation in listOf(0, 90, 180, 270)) for (flip in 0..3) {
                val region = layout.region(angle)
                val bounds = region.drawBounds
                val w = if (rotation % 180 == 0) 640f else 360f
                val h = if (rotation % 180 == 0) 360f else 640f
                val fx = flip and 1 != 0
                val fy = flip and 2 != 0
                val tile = computeQuadTileImageTransform(
                    w, h, bounds.width, bounds.height, angle, QuadTileInset(5, 3, 4, 6),
                    QuadTileCalibration(1.45f, 12.5f, 0.08f, -0.06f),
                    region.visibleAnchor.x - bounds.left, region.visibleAnchor.y - bounds.top,
                )
                val matrix = CameraGlMath.buildTilePxToQuadMatrix(tile, w, h, bounds.left, bounds.top, rotation, fx, fy)
                val st = CameraGlMath.computeRawToOesMatrix(cameraStMatrix(turn, sx = 0.998f, sy = 0.997f, tx = 0.001f, ty = 0.0015f))
                for (u in listOf(0f, 0.29f, 1f)) for (v in listOf(0f, 0.73f, 1f)) {
                    val (x, y) = tile.mapNormalizedSourcePoint(u, v)
                    val px = x + bounds.left
                    val py = y + bounds.top
                    val up = (tile.srcLeft + u * tile.srcWidth) / w
                    val vp = (tile.srcTop + v * tile.srcHeight) / h
                    val expected = unrotateNormalizedRect(up, vp, up, vp, rotation, fx, fy)
                    val actualU = matrix[0] * px + matrix[3] * py + matrix[6]
                    val actualV = matrix[1] * px + matrix[4] * py + matrix[7]
                    val roi = NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(CameraMap.angles.indexOf(angle)))
                    assertEquals(0.998f * (roi.left + expected.left * roi.width) + 0.001f,
                        st[0] * (roi.left + actualU * roi.width) + st[6], 1e-5f)
                    assertEquals(0.997f * (roi.top + expected.top * roi.height) + 0.0015f,
                        st[4] * (roi.top + actualV * roi.height) + st[7], 1e-5f)
                }
            }
        }
    }

    @Test
    fun halfTexelClampKeepsBilinearFootprintInsideEachQuadrant() {
        for (index in 0..3) {
            val roi = NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(index))
            for (raw in listOf(-2f, -0.25f, 0f, 0.5f, 1f, 1.25f, 3f)) {
                val u = roi.left + raw.coerceIn(0.5f / 640, 1f - 0.5f / 640) * roi.width
                val v = roi.top + raw.coerceIn(0.5f / 360, 1f - 0.5f / 360) * roi.height
                assertTrue(u in (roi.left + 0.5f / 1280)..(roi.right - 0.5f / 1280))
                assertTrue(v in (roi.top + 0.5f / 720)..(roi.bottom - 0.5f / 720))
            }
        }
    }

    @Test
    fun occlusionMatchesWindowStackForEveryState() {
        for (mask in 0..255) {
            fun flag(bit: Int) = mask and (1 shl bit) != 0
            val actual = CameraGlMath.computeOccludedTargets(flag(0), flag(1), flag(2), flag(3), flag(4), flag(5), flag(6), flag(7))
            for (id in GlTargetId.entries) {
                val blocked = flag(0) || flag(1) || when (id) {
                    GlTargetId.HOME_AR -> flag(2) || flag(3) || flag(4) || flag(5) || flag(6) || !flag(7)
                    GlTargetId.SIDE_CAM -> flag(2)
                    else -> false
                }
                assertEquals("mask=$mask target=$id", blocked, id in actual)
            }
        }
    }
}
