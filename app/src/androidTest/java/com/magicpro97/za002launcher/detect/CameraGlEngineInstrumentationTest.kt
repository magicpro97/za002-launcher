package com.magicpro97.za002launcher.detect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Gravity
import android.view.Surface
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.detect.gl.CameraGlEngine
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.detect.gl.CameraTargetTextureView
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.ui.TelemetryState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class CameraGlEngineInstrumentationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val windows = context.getSystemService(WindowManager::class.java)
    private val cameraMap = CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 0, 0, 0))
    private val overlayTelemetry = MutableStateFlow(TelemetryState())

    @Test
    fun splitRearSwapsDisplayedColumnsOnlyInReverse() {
        grantOverlayPermission()
        val engine = CameraGlEngine()
        val view = CameraTargetTextureView(context, GlTargetId.FULL360, engine)
        val spec = GlRenderSpec(
            GlLayoutMode.FULL360_SPLIT, CameraFeedMode.QUAD_2X2, CameraMap.DEFAULT,
            CameraViewAngle.REAR, primaryRectPx = RegionRect(240f, 40f, 640f, 360f),
            secondaryRectPx = RegionRect(0f, 40f, 220f, 360f),
        )
        // Raw bottom-right quadrant, read in row order before the saved 90° rotation.
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val pixels = IntArray(1280 * 720) { i ->
            val x = i % 1280
            val y = i / 1280
            if (x < 640 || y < 360) Color.BLACK else colors[(y - 360) / 180 * 2 + (x - 640) / 320]
        }
        val mosaic = Bitmap.createBitmap(pixels, 1280, 720, Bitmap.Config.ARGB_8888)
        val input = checkNotNull(engine.prepareCameraInput(1280, 720))
        try {
            instrumentation.runOnMainSync {
                view.setRenderSpec(spec)
                windows.addView(view, overlayParams(640, 400))
            }
            engine.setCameraStreaming(true)
            post(input, mosaic)
            for (reverse in listOf(false, true, false)) {
                instrumentation.runOnMainSync { view.setRenderSpec(spec.copy(reverseZoom = reverse)) }
                val expected = if (reverse) listOf(0, 2, 1, 3) else listOf(2, 0, 3, 1)
                val error = awaitDifference(view) { bitmap ->
                    expected.indices.maxOf { i ->
                        val actual = bitmap.getPixel(395 + i % 2 * 90, 100 + i / 2 * 180)
                        val color = colors[expected[i]]
                        maxOf(abs(Color.red(actual) - Color.red(color)), abs(Color.green(actual) - Color.green(color)),
                            abs(Color.blue(actual) - Color.blue(color)))
                    }.toDouble()
                }
                assertTrue("reverse=$reverse max channel error $error", error < 4)
            }

            // After pan and bumper-anchored zoom the image center is (472, 193.6).
            // The saved horizontal flip cancels the reverse mirror along the rolled image axis.
            val rolled = spec.copy(
                cameraMap = CameraMap.DEFAULT.withFlipXToggled(CameraViewAngle.REAR),
                rearTrim = RearCameraTrim.of(0.08f, 0.1f, 15f), reverseZoom = true,
            )
            instrumentation.runOnMainSync { view.setRenderSpec(rolled) }
            val error = awaitDifference(view) { bitmap ->
                val top = bitmap.getPixel(465, 130)
                val bottom = bitmap.getPixel(479, 257)
                if (top == Color.BLUE && bottom == Color.GREEN) 0.0 else 255.0
            }
            assertEquals(0.0, error, 0.0)
        } finally {
            instrumentation.runOnMainSync { windows.removeViewImmediate(view) }
            engine.close()
            mosaic.recycle()
        }
    }

    @Test
    fun externalOesMatchesYuvAtAllHalRotations() {
        grantOverlayPermission()
        val engine = CameraGlEngine()
        val width = 1280
        val height = 720
        val quadW = width / 2
        val quadH = height / 2
        val y = ByteArray(width * height) { i ->
            val x = i % width
            val row = i / width
            (25 + x / 18 + row / 8 + if (x >= quadW) 22 else 0).toByte()
        }
        val gray = ByteArray(width * height / 4) { 128.toByte() }
        val raw = IntArray(width * height)
        yuv420ToRgbAndLuma(
            ByteBuffer.wrap(y), ByteBuffer.wrap(gray), ByteBuffer.wrap(gray),
            width, 1, quadW, 1, width, height, width, height, raw,
        )
        val mosaic = Bitmap.createBitmap(raw, width, height, Bitmap.Config.ARGB_8888)
        val input = checkNotNull(engine.prepareCameraInput(width, height))
        val spec = GlRenderSpec(GlLayoutMode.SINGLE, CameraFeedMode.QUAD_2X2, cameraMap)
        val view = CameraTargetTextureView(context, GlTargetId.HOME_AR, engine)
        try {
            engine.setCameraStreaming(true)
            for ((viewW, viewH) in listOf(464 to 354, 1600 to 640)) {
                instrumentation.runOnMainSync {
                    view.setRenderSpec(spec)
                    windows.addView(view, overlayParams(viewW, viewH))
                }
                try {
                    for (turn in 0..3) {
                        engine.stMatrixOverrideForTest = if (turn == 0) null else stMatrix(turn)
                        val angle = CameraMap.angles[turn]
                        instrumentation.runOnMainSync { view.setRenderSpec(spec.copy(primaryAngle = angle)) }
                        post(input, mosaic)
                        val expected = IntArray(quadW * quadH)
                        yuv420ToRgbAndLuma(
                            ByteBuffer.wrap(y), ByteBuffer.wrap(gray), ByteBuffer.wrap(gray),
                            width, 1, quadW, 1, width, height, quadW, quadH, expected,
                            mapping = cameraMap.mappingFor(CameraFeedMode.QUAD_2X2, angle),
                        )
                        val crop = CameraGlMath.computeSingleCamViewportTransform(
                            angle, quadW.toFloat(), quadH.toFloat(), viewW.toFloat(), viewH.toFloat(),
                        )
                        val difference = awaitDifference(view) { output ->
                            var sum = 0L
                            var count = 0
                            for (row in 0 until output.height step 4) for (x in 0 until output.width step 4) {
                                val sx = ((x + 0.5f - crop.offsetX) / crop.scale).toInt().coerceIn(0, quadW - 1)
                                val sy = ((row + 0.5f - crop.offsetY) / crop.scale).toInt().coerceIn(0, quadH - 1)
                                sum += abs(Color.red(output.getPixel(x, row)) - Color.red(expected[sy * quadW + sx]))
                                count++
                            }
                            sum.toDouble() / count
                        }
                        assertTrue("HAL ${turn * 90} at ${viewW}x$viewH mean channel error $difference", difference < 4.0)
                    }
                } finally {
                    instrumentation.runOnMainSync { windows.removeViewImmediate(view) }
                }
            }
        } finally {
            engine.close()
            mosaic.recycle()
        }
    }

    @Test
    fun realHardwareOverlaysRenderAndDetachForTwentyCycles() {
        grantOverlayPermission()
        val engine = context.appEntryPoints().cameraGlEngine()
        val mosaic = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF369857.toInt()) }
        val input = checkNotNull(engine.prepareCameraInput(mosaic.width, mosaic.height))
        val initialErrors = engine.badSurfaceErrors
        engine.setCameraYielded(false)
        engine.setScreenOff(false)
        engine.setCameraStreaming(true)
        post(input, mosaic)
        try {
            repeat(20) { cycle ->
                val side = cycle % 2 == 0
                val view = if (side) {
                    SideCamOverlayView(context, SideCamOverlay.LEFT, true, {}, {}, telemetry = overlayTelemetry)
                } else {
                    FullScreen360OverlayView(context, CameraViewAngle.ALL_4, true, {}, { _, _ -> }, onClose = {}, onOpenStock360 = {}, telemetry = overlayTelemetry)
                }
                instrumentation.runOnMainSync {
                    windows.addView(view, overlayParams(if (side) 464 else 1600, 640))
                }
                try {
                    val error = awaitDifference(view.cameraTexture) { bitmap ->
                        val pixel = bitmap.getPixel(bitmap.width / 3, bitmap.height / 3)
                        abs(Color.green(pixel) - 152).toDouble()
                    }
                    assertTrue("cycle $cycle camera pixel error $error", error < 5)
                    var elapsed = 0L
                    instrumentation.runOnMainSync {
                        val texture = checkNotNull(view.cameraTexture.surfaceTexture)
                        val id = if (side) GlTargetId.SIDE_CAM else GlTargetId.FULL360
                        val start = SystemClock.elapsedRealtime()
                        val detached = engine.detachTargetSync(id, texture)
                        elapsed = SystemClock.elapsedRealtime() - start
                        assertTrue("cycle $cycle timed out detaching EGLSurface", detached)
                    }
                    assertTrue("cycle $cycle EGL detach took ${elapsed}ms", elapsed < 50)
                } finally {
                    instrumentation.runOnMainSync { windows.removeViewImmediate(view) }
                }
            }
            assertEquals(initialErrors, engine.badSurfaceErrors)
        } finally {
            engine.setCameraStreaming(false)
            mosaic.recycle()
        }
    }

    @Test
    fun calibrationKeepsFrontPixelsFixedAndClampsExtremeWarp() {
        grantOverlayPermission()
        val engine = CameraGlEngine()
        val width = 1280
        val height = 720
        val colors = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            if (x < width / 2 && y < height / 2) {
                Color.rgb(25 + x / 4, 0, 0)
            } else {
                Color.BLUE
            }
        }
        val mosaic = Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888)
        val input = checkNotNull(engine.prepareCameraInput(width, height))
        val spec = GlRenderSpec(
            GlLayoutMode.QUAD_TWO_PIECE_VIEW, CameraFeedMode.QUAD_2X2, cameraMap,
            calibrations = mapOf(CameraViewAngle.FRONT to QuadTileCalibration(1f, 25f, 0.25f, -0.25f)),
            selectedCalibAngle = CameraViewAngle.FRONT,
        )
        val view = CameraTargetTextureView(context, GlTargetId.FULL360, engine)
        try {
            engine.setCameraStreaming(true)
            instrumentation.runOnMainSync {
                view.setRenderSpec(spec)
                windows.addView(view, overlayParams(464, 354))
            }
            post(input, mosaic)
            val references = IntArray(4)
            val renderError = awaitDifference(view) { bitmap ->
                for (i in references.indices) references[i] = bitmap.getPixel(16 + i * 128, 40)
                val pixel = references[1]
                if (Color.red(pixel) in 25..184 && Color.blue(pixel) == 0) 0.0 else 255.0
            }
            assertEquals(0.0, renderError, 0.0)
            instrumentation.runOnMainSync { view.setRenderSpec(spec.copy(layoutMode = GlLayoutMode.QUAD_TWO_PIECE_CALIB)) }
            val error = awaitDifference(view) { bitmap ->
                // The bottom region dims on calibration. Wait for that update before comparing FRONT.
                if (Color.blue(bitmap.getPixel(232, 333)) > 160) {
                    255.0
                } else {
                    references.indices.maxOf { i ->
                        val pixel = bitmap.getPixel(16 + i * 128, 40)
                        maxOf(Color.blue(pixel), abs(Color.red(pixel) - Color.red(references[i])))
                    }.toDouble()
                }
            }
            assertEquals(0.0, error, 0.0)
        } finally {
            instrumentation.runOnMainSync { if (view.isAttachedToWindow) windows.removeViewImmediate(view) }
            engine.close()
            mosaic.recycle()
        }
    }

    private fun awaitDifference(view: CameraTargetTextureView, measure: (Bitmap) -> Double): Double {
        val deadline = SystemClock.elapsedRealtime() + 3_000L
        var error = Double.POSITIVE_INFINITY
        while (error >= 4 && SystemClock.elapsedRealtime() < deadline) {
            var bitmap: Bitmap? = null
            instrumentation.runOnMainSync {
                assertTrue(view.isHardwareAccelerated)
                if (view.isAvailable) bitmap = view.bitmap
            }
            bitmap?.let {
                try {
                    error = measure(it)
                } finally {
                    it.recycle()
                }
            }
            if (error >= 4) SystemClock.sleep(32)
        }
        return error
    }

    private fun grantOverlayPermission() {
        val result = instrumentation.uiAutomation.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        ParcelFileDescriptor.AutoCloseInputStream(result).use { it.read() }
    }

    private fun overlayParams(width: Int, height: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        TURN_CAM_OVERLAY_WINDOW_FLAGS, PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun post(surface: Surface, bitmap: Bitmap) {
        val canvas = surface.lockCanvas(null)
        try {
            canvas.drawBitmap(bitmap, 0f, 0f, null)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    private fun stMatrix(turn: Int): FloatArray {
        val axes = when (turn) {
            1 -> floatArrayOf(0f, -1f, -1f, 0f, 1f, 1f)
            2 -> floatArrayOf(-1f, 0f, 0f, 1f, 1f, 0f)
            else -> floatArrayOf(0f, 1f, 1f, 0f, 0f, 0f)
        }
        return floatArrayOf(
            axes[0], axes[1], 0f, 0f, axes[2], axes[3], 0f, 0f,
            0f, 0f, 1f, 0f, axes[4], axes[5], 0f, 1f,
        )
    }
}
