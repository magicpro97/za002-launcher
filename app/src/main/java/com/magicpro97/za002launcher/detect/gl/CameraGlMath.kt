package com.magicpro97.za002launcher.detect.gl

import com.magicpro97.za002launcher.detect.CameraViewAngle
import com.magicpro97.za002launcher.detect.TileImageTransform
import com.magicpro97.za002launcher.detect.ViewportTransform
import com.magicpro97.za002launcher.detect.defaultQuadSourceFocus
import com.magicpro97.za002launcher.detect.focusedCropTransform
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal enum class GlTargetId { HOME_AR, FULL360, SIDE_CAM, SETTINGS_QUAD, TURN_CALIB }

internal object CameraGlMath {
    fun identity() = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    fun computeRawToOesMatrix(st: FloatArray): FloatArray {
        val sx = abs(st[0]) + abs(st[4])
        val sy = abs(st[1]) + abs(st[5])
        if (sx < 1e-4f || sy < 1e-4f) return identity()
        // The orientation maps the unit square onto itself. Its lowest transformed
        // corner gives the crop origin, independent of rotation and reflection.
        val tx = st[12] + minOf(0f, st[0]) + minOf(0f, st[4])
        val ty = st[13] + minOf(0f, st[1]) + minOf(0f, st[5])
        return floatArrayOf(sx, 0f, 0f, 0f, sy, 0f, tx, ty, 1f)
    }

    fun extractStRot(st: FloatArray): Int = when {
        abs(st[0]) >= abs(st[4]) -> if (st[0] >= 0f) 0 else 180
        st[4] < 0f -> 90
        else -> 270
    }

    fun computeSingleCamViewportTransform(
        angle: CameraViewAngle,
        sourceWidth: Float,
        sourceHeight: Float,
        width: Float,
        height: Float,
        useRearBias: Boolean = true,
    ): ViewportTransform {
        val (u, v) = if (useRearBias && (angle == CameraViewAngle.LEFT || angle == CameraViewAngle.RIGHT)) {
            defaultQuadSourceFocus(angle, sourceWidth, sourceHeight)
        } else {
            0.5f to 0.5f
        }
        return focusedCropTransform(sourceWidth, sourceHeight, width, height, u, v)
    }

    fun buildTilePxToQuadMatrix(
        tile: TileImageTransform,
        sourceWidth: Float,
        sourceHeight: Float,
        originX: Float,
        originY: Float,
        rotation: Int,
        flipX: Boolean,
        flipY: Boolean,
    ): FloatArray {
        val radians = Math.toRadians(tile.rotDeg.toDouble())
        val c = cos(radians).toFloat() / tile.warpScale
        val s = sin(radians).toFloat() / tile.warpScale
        val xScale = tile.srcWidth / (sourceWidth * (tile.baseDstRight - tile.baseDstLeft))
        val yScale = tile.srcHeight / (sourceHeight * (tile.baseDstBottom - tile.baseDstTop))
        val x = originX + tile.pivotX + tile.translateX
        val y = originY + tile.pivotY + tile.translateY
        return orient(
            c * xScale, s * xScale,
            (tile.pivotX - tile.baseDstLeft - c * x - s * y) * xScale + tile.srcLeft / sourceWidth,
            -s * yScale, c * yScale,
            (tile.pivotY - tile.baseDstTop + s * x - c * y) * yScale + tile.srcTop / sourceHeight,
            rotation, flipX, flipY,
        )
    }

    fun buildSinglePxToQuadMatrix(
        viewport: ViewportTransform,
        sourceWidth: Float,
        sourceHeight: Float,
        rotation: Int,
        flipX: Boolean,
        flipY: Boolean,
    ): FloatArray {
        val x = 1f / (sourceWidth * viewport.scale)
        val y = 1f / (sourceHeight * viewport.scale)
        return orient(x, 0f, -viewport.offsetX * x, 0f, y, -viewport.offsetY * y, rotation, flipX, flipY)
    }

    private fun orient(
        xx: Float, xy: Float, xt: Float, yx: Float, yy: Float, yt: Float,
        rotation: Int, flipX: Boolean, flipY: Boolean,
    ): FloatArray {
        val fx = if (flipX) -1f else 1f
        val fy = if (flipY) -1f else 1f
        val a = xx * fx
        val b = xy * fx
        val c = xt * fx + if (flipX) 1f else 0f
        val d = yx * fy
        val e = yy * fy
        val f = yt * fy + if (flipY) 1f else 0f
        return when (rotation) {
            90 -> floatArrayOf(d, -a, 0f, e, -b, 0f, f, 1f - c, 1f)
            180 -> floatArrayOf(-a, -d, 0f, -b, -e, 0f, 1f - c, 1f - f, 1f)
            270 -> floatArrayOf(-d, a, 0f, -e, b, 0f, 1f - f, c, 1f)
            else -> floatArrayOf(a, d, 0f, b, e, 0f, c, f, 1f)
        }
    }

    fun computeOccludedTargets(
        screenOff: Boolean,
        cameraYielded: Boolean,
        full360Open: Boolean,
        settingsOpen: Boolean,
        turnCalibOpen: Boolean,
        simulation: Boolean,
        launcherVisible: Boolean,
    ): Set<GlTargetId> = buildSet {
        if (screenOff || cameraYielded) {
            addAll(GlTargetId.entries)
        } else {
            if (full360Open || settingsOpen || turnCalibOpen || simulation || !launcherVisible) add(GlTargetId.HOME_AR)
            if (full360Open) add(GlTargetId.SIDE_CAM)
        }
    }
}
