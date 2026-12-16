package com.magicpro97.za002launcher.detect

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.LiveCanBus
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/**
 * End-to-end visual verification suite at 1600×720:
 * Feeds ONE single asymmetric 2×2 YUV_420_888 source frame (with directional UP arrow, bold
 * F / R / L / Ri letters, red TOP-LEFT orientation dot, and cyan RIGHT edge bar) through the
 * real production YUV samplers under a non-default CameraMap (FRONT↔RIGHT swap + +90° rotations
 * + flipX=true + 1.5× pinch zoom on FRONT), and captures all 6 views:
 *   1. sync-1-home-4cam.png
 *   2. sync-2-home-single.png
 *   3. sync-3-full360-4cam-calib.png
 *   4. sync-4-full360-single.png
 *   5. sync-5-turn-signal.png
 *   6. sync-6-reverse-auto360.png
 */
@RunWith(AndroidJUnit4::class)
class CameraUnifiedSyncScreenshotTest {

    @Test
    fun captureAllSixUnifiedSyncScreenshots() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureUnifiedSync") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val ui = instrumentation.uiAutomation

        // Grant overlay + location permissions so no system permission dialog obscures Home or blocks touches.
        ui.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow").close()
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_FINE_LOCATION").close()
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_COARSE_LOCATION").close()
        ui.executeShellCommand("mkdir -p /sdcard/Pictures/za002-sync").close()
        SystemClock.sleep(400)

        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity

        val allocatedBitmaps = mutableListOf<Bitmap>()
        try {
            // Configure non-default CameraMap: swap FRONT↔RIGHT, +90° on FRONT/LEFT/REAR, flipX=true on FRONT/LEFT/REAR, zoom 1.5× on FRONT.
            runBlocking {
                prefs.setAdasViewMode(AdasViewMode.AR)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
                prefs.setAdasCameraAngle(CameraViewAngle.ALL_4)
                prefs.setTurnSignalCamEnabled(true)
                prefs.setReplaceStock360Enabled(true)
                prefs.setAutoOpen360OnReverse(true)
                prefs.resetCameraMap(sidesOnly = false)
                prefs.resetQuadTileCalibrations()
                prefs.swapCameraSlots(CameraViewAngle.FRONT, CameraViewAngle.RIGHT)
                prefs.rotateCamera(CameraViewAngle.FRONT, +90)
                prefs.rotateCamera(CameraViewAngle.LEFT, +90)
                prefs.rotateCamera(CameraViewAngle.REAR, +90)
                prefs.toggleCameraFlipX(CameraViewAngle.FRONT)
                prefs.toggleCameraFlipX(CameraViewAngle.LEFT)
                prefs.toggleCameraFlipX(CameraViewAngle.REAR)
                prefs.updateQuadTileCalibration(CameraViewAngle.FRONT) { QuadTileCalibration(scale = 1.5f) }
            }

            // Wait for HomeViewModel to propagate the new CameraMap to CameraPreviewBridge.
            val targetMap = CameraMap.DEFAULT
                .withSwap(CameraViewAngle.FRONT, CameraViewAngle.RIGHT)
                .withRotationStep(CameraViewAngle.FRONT, +90)
                .withRotationStep(CameraViewAngle.LEFT, +90)
                .withRotationStep(CameraViewAngle.REAR, +90)
                .withFlipXToggled(CameraViewAngle.FRONT)
                .withFlipXToggled(CameraViewAngle.LEFT)
                .withFlipXToggled(CameraViewAngle.REAR)

            runBlocking {
                withTimeout(5_000L) {
                    CameraPreviewBridge.quadConfigFlow.first { it.cameraMap == targetMap }
                }
            }
            SystemClock.sleep(800)
            instrumentation.runOnMainSync {
                context.stopService(Intent(context, ScreenCaptureService::class.java))
            }
            SystemClock.sleep(600)

            val srcW = 1280
            val srcH = 720
            val yuv = buildSyntheticQuadYuv(srcW, srcH, targetMap)

            fun extractBitmap(mapping: CameraMapping, maxDim: Int): Bitmap {
                val (dstW, dstH) = computePreviewBufferSize(srcW, srcH, mapping, maxDim)
                val argb = IntArray(dstW * dstH)
                yuv420ToRgbAndLuma(
                    yBuf = ByteBuffer.wrap(yuv.y),
                    uBuf = ByteBuffer.wrap(yuv.u),
                    vBuf = ByteBuffer.wrap(yuv.v),
                    yRowStride = srcW,
                    yPixelStride = 1,
                    uvRowStride = srcW / 2,
                    uvPixelStride = 1,
                    srcW = srcW,
                    srcH = srcH,
                    dstW = dstW,
                    dstH = dstH,
                    outArgb = argb,
                    outLuma = null,
                    mapping = mapping,
                )
                return Bitmap.createBitmap(argb, dstW, dstH, Bitmap.Config.ARGB_8888).also {
                    allocatedBitmaps.add(it)
                }
            }

            fun publishQuad(config: QuadCameraConfig, seq: Long) {
                val fBmp = extractBitmap(config.previewMapping(CameraViewAngle.FRONT), QUAD_PREVIEW_MAX_DIM)
                val rBmp = extractBitmap(config.previewMapping(CameraViewAngle.REAR), QUAD_PREVIEW_MAX_DIM)
                val lBmp = extractBitmap(config.previewMapping(CameraViewAngle.LEFT), QUAD_PREVIEW_MAX_DIM)
                val riBmp = extractBitmap(config.previewMapping(CameraViewAngle.RIGHT), QUAD_PREVIEW_MAX_DIM)
                CameraPreviewBridge.publishSurroundPreview(
                    QuadSurroundPreview(fBmp, rBmp, lBmp, riBmp, seq, config, srcW, srcH),
                )
            }

            fun publishMain(config: QuadCameraConfig, angle: CameraViewAngle, seq: Long) {
                val bmp = extractBitmap(config.full360Mapping(angle), FULL_360_MAIN_MAX_DIM)
                CameraPreviewBridge.publishFullScreen360Preview(
                    SideCamPreviewFrame(side = angle.toSurroundSide(), bitmap = bmp, frameSeq = seq),
                )
            }

            fun publishSide(config: QuadCameraConfig, side: SurroundSide, seq: Long) {
                val crop = turnCameraCrop(config, side)
                val (dstW, dstH) = computePreviewBufferSize(srcW, srcH, crop, SIDE_CAM_MAX_DIM)
                val argb = IntArray(dstW * dstH)
                renderTurnCameraYuv(
                    crop = crop,
                    y = ByteBuffer.wrap(yuv.y),
                    u = ByteBuffer.wrap(yuv.u),
                    v = ByteBuffer.wrap(yuv.v),
                    yRowStride = srcW,
                    yPixelStride = 1,
                    uvRowStride = srcW / 2,
                    uvPixelStride = 1,
                    srcW = srcW,
                    srcH = srcH,
                    dstW = dstW,
                    dstH = dstH,
                    argb = argb,
                )
                val bmp = Bitmap.createBitmap(argb, dstW, dstH, Bitmap.Config.ARGB_8888).also {
                    allocatedBitmaps.add(it)
                }
                CameraPreviewBridge.publishSideCamPreview(
                    SideCamPreviewFrame(side = side, bitmap = bmp, frameSeq = seq, dvrLayout = CameraPreviewBridge.turnCameraDvrLayout),
                )
            }

            // ── 1. Home 4-Cam (sync-1-home-4cam.png) ─────────────────────────────────────────
            val cfgAll4 = QuadCameraConfig(
                feedMode = CameraFeedMode.QUAD_2X2,
                cameraMap = targetMap,
                viewAngle = CameraViewAngle.ALL_4,
            )
            DetectGate.previewActive = false
            DetectGate.source = AdasSource.CAMERA
            DetectGate.live = true
            DetectionBus.latest = null
            publishQuad(cfgAll4, seq = 1L)
            SystemClock.sleep(1_200)
            capture(instrumentation, "sync-1-home-4cam.png")

            // ── 2. Home Single-Cam AR (FRONT) (sync-2-home-single.png) ───────────────────────
            runBlocking { prefs.setAdasCameraAngle(CameraViewAngle.FRONT) }
            runBlocking {
                withTimeout(5_000L) {
                    CameraPreviewBridge.quadConfigFlow.first { it.viewAngle == CameraViewAngle.FRONT }
                }
            }
            val cfgFront = CameraPreviewBridge.quadConfig
            val singleFrontBmp = extractBitmap(cfgFront.viewMapping(), FULL_360_MAIN_MAX_DIM)
            DetectGate.previewActive = false
            DetectGate.source = AdasSource.CAMERA
            DetectionBus.latest = Frame(
                bitmap = singleFrontBmp,
                tracks = emptyList(),
                ghosts = emptyList(),
                lane = null,
                detectMs = 10L,
                capturedAtMs = SystemClock.elapsedRealtime(),
                frameWidth = singleFrontBmp.width,
                frameHeight = singleFrontBmp.height,
            )
            SystemClock.sleep(1_200)
            capture(instrumentation, "sync-2-home-single.png")

            // ── 3. Fullscreen 360 4-Cam + Calibration Rail open (sync-3-full360-4cam-calib.png)
            publishQuad(cfgAll4, seq = 2L)
            openFull360(activity, CameraViewAngle.ALL_4)
            SystemClock.sleep(1_000)
            // Tap "Căn chỉnh" button in top bar at 1600×720 (x ≈ 1244, y = 34).
            ui.tap(1244f, 34f)
            SystemClock.sleep(900)
            capture(instrumentation, "sync-3-full360-4cam-calib.png")

            // ── 4. Fullscreen 360 Single-Cam (FRONT) (sync-4-full360-single.png) ─────────────
            publishQuad(cfgAll4, seq = 3L)
            publishMain(cfgAll4, CameraViewAngle.FRONT, seq = 3L)
            selectFull360(activity, CameraViewAngle.FRONT)
            SystemClock.sleep(1_000)
            capture(instrumentation, "sync-4-full360-single.png")

            // ── 5. Turn-Signal Side Cam (LEFT) (sync-5-turn-signal.png) ──────────────────────
            closeFull360(activity)
            SystemClock.sleep(600)
            publishSide(cfgFront, SurroundSide.LEFT, seq = 4L)
            signal(activity, left = true, right = false, hazard = false)
            SystemClock.sleep(1_000)
            capture(instrumentation, "sync-5-turn-signal.png")

            // ── 6. Reverse Gear Auto-360 (REAR + live mini-quad) (sync-6-reverse-auto360.png)
            signal(activity, left = false, right = false, hazard = false)
            SystemClock.sleep(500)
            assertTrue(
                "shouldExtractCarCenteredQuadPreview must be true in gear R when fullScreen360Open=true",
                shouldExtractCarCenteredQuadPreview(
                    feedMode = CameraFeedMode.QUAD_2X2,
                    viewAngle = CameraViewAngle.REAR,
                    arModeActive = false,
                    gear = "R",
                    screenOff = false,
                    fullScreen360Open = true,
                ),
            )
            publishQuad(cfgAll4, seq = 5L)
            publishMain(cfgAll4, CameraViewAngle.REAR, seq = 5L)
            instrumentation.runOnMainSync {
                LiveCanBus.gear = "R"
                LiveCanBus.setMcuReverse(true)
            }
            SystemClock.sleep(1_600)
            capture(instrumentation, "sync-6-reverse-auto360.png")
        } finally {
            instrumentation.runOnMainSync {
                LiveCanBus.setMcuReverse(false)
                LiveCanBus.gear = "P"
            }
            SystemClock.sleep(400)
            CameraPreviewBridge.publishSurroundPreview(null)
            CameraPreviewBridge.publishFullScreen360Preview(null)
            CameraPreviewBridge.publishSideCamPreview(null)
            DetectionBus.latest = null
            instrumentation.runOnMainSync { activity.finish() }
            runBlocking {
                prefs.setAdasViewMode(before.adasViewMode)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
                prefs.setAdasCameraAngle(before.adasCameraAngle)
                prefs.resetCameraMap(sidesOnly = false)
                prefs.resetQuadTileCalibrations()
            }
            allocatedBitmaps.forEach { try { if (!it.isRecycled) it.recycle() } catch (_: Throwable) {} }
        }
    }

    private data class YuvFrame(val y: ByteArray, val u: ByteArray, val v: ByteArray)

    /**
     * Synthesizes ONE 1280×720 YUV_420_888 2×2 mosaic where each quadrant holds an asymmetric test
     * card pre-inverted by its assigned CameraSlot(rotationDeg, flipX, flipY) so that passing this
     * single buffer through any conforming consumer renders upright, forward-reading letters
     * ("F", "R", "L", "Ri"), UP arrow, RED top-left dot, and CYAN right bar!
     */
    private fun buildSyntheticQuadYuv(srcW: Int, srcH: Int, map: CameraMap): YuvFrame {
        val qW = srcW / 2
        val qH = srcH / 2
        val fullBmp = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888)
        val fullCanvas = Canvas(fullBmp)

        data class CardSpec(val angle: CameraViewAngle, val label: String, val bg: Int)
        val specs = listOf(
            CardSpec(CameraViewAngle.FRONT, "F", Color.rgb(30, 64, 175)),
            CardSpec(CameraViewAngle.REAR, "R", Color.rgb(146, 64, 14)),
            CardSpec(CameraViewAngle.LEFT, "L", Color.rgb(6, 95, 70)),
            CardSpec(CameraViewAngle.RIGHT, "Ri", Color.rgb(107, 33, 168)),
        )

        for (spec in specs) {
            val slot = map.slot(spec.angle)
            val swapped = slot.rotationDeg == 90 || slot.rotationDeg == 270
            val uprightW = if (swapped) qH else qW
            val uprightH = if (swapped) qW else qH
            val upright = drawAsymmetricCard(uprightW, uprightH, spec.label, spec.bg)

            // Inverse of (rotate CW by rotationDeg, then flipX/flipY in upright space):
            // 1. undo flipX/flipY in upright space
            // 2. rotate CCW by rotationDeg (-rotationDeg)
            // 3. place into raw quadrant (qW × qH)
            val rawQuad = Bitmap.createBitmap(qW, qH, Bitmap.Config.ARGB_8888)
            val qCanvas = Canvas(rawQuad)
            val m = Matrix().apply {
                postTranslate(-uprightW * 0.5f, -uprightH * 0.5f)
                postScale(if (slot.flipX) -1f else 1f, if (slot.flipY) -1f else 1f)
                postRotate(-slot.rotationDeg.toFloat())
                postTranslate(qW * 0.5f, qH * 0.5f)
            }
            qCanvas.drawBitmap(upright, m, Paint(Paint.FILTER_BITMAP_FLAG))
            val q = CameraQuadrant.fromIndex(slot.quadrant)
            fullCanvas.drawBitmap(rawQuad, (q.col * qW).toFloat(), (q.row * qH).toFloat(), null)
            upright.recycle()
            rawQuad.recycle()
        }

        val argb = IntArray(srcW * srcH)
        fullBmp.getPixels(argb, 0, srcW, 0, 0, srcW, srcH)
        fullBmp.recycle()

        val yArr = ByteArray(srcW * srcH)
        val uArr = ByteArray((srcW / 2) * (srcH / 2))
        val vArr = ByteArray((srcW / 2) * (srcH / 2))
        for (py in 0 until srcH) {
            for (px in 0 until srcW) {
                val c = argb[py * srcW + px]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yArr[py * srcW + px] = y.coerceIn(0, 255).toByte()
                if ((px and 1) == 0 && (py and 1) == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    val uvIdx = (py / 2) * (srcW / 2) + (px / 2)
                    uArr[uvIdx] = u.coerceIn(0, 255).toByte()
                    vArr[uvIdx] = v.coerceIn(0, 255).toByte()
                }
            }
        }
        return YuvFrame(yArr, uArr, vArr)
    }

    private fun drawAsymmetricCard(w: Int, h: Int, label: String, bgColor: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            canvas.drawColor(bgColor)
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(75, 255, 255, 255)
                strokeWidth = 2f
            }
            for (gx in 40 until w step 40) canvas.drawLine(gx.toFloat(), 0f, gx.toFloat(), h.toFloat(), gridPaint)
            for (gy in 40 until h step 40) canvas.drawLine(0f, gy.toFloat(), w.toFloat(), gy.toFloat(), gridPaint)

            val minDim = minOf(w, h).toFloat()
            // Bright RED dot strictly in TOP-LEFT corner (catches both rotation & flipX/flipY immediately).
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(239, 68, 68) }
            val dotR = minDim * 0.09f
            canvas.drawCircle(w * 0.16f, h * 0.22f, dotR, dotPaint)
            val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            canvas.drawCircle(w * 0.16f, h * 0.22f, dotR, dotRing)

            // Bright CYAN vertical bar along the RIGHT edge (asymmetric horizontal anchor).
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(34, 211, 238) }
            canvas.drawRect(w * 0.88f, h * 0.12f, w * 0.95f, h * 0.88f, barPaint)

            // Bright YELLOW upward arrow near top-center (asymmetric vertical anchor).
            val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(250, 204, 21) }
            val cx = w * 0.5f
            val arrowTop = h * 0.14f
            val arrowBot = h * 0.36f
            val arrowHalfW = minDim * 0.12f
            val arrowPath = Path().apply {
                moveTo(cx, arrowTop)
                lineTo(cx + arrowHalfW, arrowBot)
                lineTo(cx - arrowHalfW, arrowBot)
                close()
            }
            canvas.drawPath(arrowPath, arrowPaint)

            // Bold asymmetric letter (F / R / L / Ri) dead-center so mirror/rotation is obvious at a glance.
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
                textSize = minDim * 0.42f
            }
            canvas.drawText(label, cx, h * 0.74f, textPaint)

            // Secondary bottom-strip asymmetric marker so ultra-wide bottom-anchored FRONT tiles
            // still show upright orientation & non-mirroring clearly even at 1.5x zoom.
            val stripText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(250, 204, 21)
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
                textSize = minDim * 0.14f
            }
            canvas.drawText("▲ $label ▶", cx, h * 0.94f, stripText)
        }

    private fun openFull360(activity: MainActivity, angle: CameraViewAngle) {
        val m = MainActivity::class.java.getDeclaredMethod("openFullScreen360", CameraViewAngle::class.java)
        m.isAccessible = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync { m.invoke(activity, angle) }
    }

    private fun selectFull360(activity: MainActivity, angle: CameraViewAngle) {
        val m = MainActivity::class.java.getDeclaredMethod("selectFullScreen360Angle", CameraViewAngle::class.java)
        m.isAccessible = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync { m.invoke(activity, angle) }
    }

    private fun closeFull360(activity: MainActivity) {
        val m = MainActivity::class.java.getDeclaredMethod("closeFullScreen360")
        m.isAccessible = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync { m.invoke(activity) }
    }

    private fun signal(activity: MainActivity, left: Boolean, right: Boolean, hazard: Boolean) {
        val method = MainActivity::class.java.getDeclaredMethod(
            "evaluateTurnSignalOverlay",
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        method.isAccessible = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            method.invoke(activity, left, right, hazard)
        }
    }

    private fun capture(instrumentation: android.app.Instrumentation, name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(500)
        instrumentation.uiAutomation
            .executeShellCommand("screencap -p /sdcard/Pictures/za002-sync/$name")
            .close()
        SystemClock.sleep(350)
    }

    private fun UiAutomation.tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x to y)
        touch(down, MotionEvent.ACTION_UP, x to y)
    }

    private fun UiAutomation.touch(down: Long, action: Int, vararg positions: Pair<Float, Float>) {
        val properties = Array(positions.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = i
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(positions.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = positions[i].first
                y = positions[i].second
                pressure = 1f
                size = 1f
            }
        }
        val event = MotionEvent.obtain(
            down, SystemClock.uptimeMillis(), action, positions.size, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            assertTrue(injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }
}
