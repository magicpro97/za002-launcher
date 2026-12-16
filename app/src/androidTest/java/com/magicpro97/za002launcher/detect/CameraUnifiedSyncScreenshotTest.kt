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
 * + flipX=true + 1.5× pinch zoom on FRONT), plus real VF3 frame `17-08-05_004.png`, and captures
 * all 8 required views:
 *   1. sync-1-home-4cam.png
 *   2. sync-2-home-single.png
 *   3. sync-3a-full360-4cam-view.png
 *   4. sync-3b-full360-4cam-calib.png
 *   5. sync-4-full360-single.png
 *   6. sync-5-turn-signal.png
 *   7. sync-6-reverse-auto360.png
 *   8. sync-7-real-vf3-2piece.png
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
            fun stopCamService(waitBeforeMs: Long = 450L) {
                if (waitBeforeMs > 0L) SystemClock.sleep(waitBeforeMs)
                instrumentation.runOnMainSync {
                    context.stopService(Intent(context, ScreenCaptureService::class.java))
                }
                SystemClock.sleep(450)
            }
            stopCamService(waitBeforeMs = 800L)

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

            fun publishQuad(config: QuadCameraConfig, seq: Long, full360All4: Boolean = false) {
                val maxDim = quadPreviewTargetMaxDim(
                    srcBufW = srcW,
                    srcBufH = srcH,
                    fullScreen360Open = full360All4,
                    fullScreen360Angle = if (full360All4) CameraViewAngle.ALL_4 else CameraViewAngle.FRONT,
                )
                val fBmp = extractBitmap(config.previewMapping(CameraViewAngle.FRONT), maxDim)
                val rBmp = extractBitmap(config.previewMapping(CameraViewAngle.REAR), maxDim)
                val lBmp = extractBitmap(config.previewMapping(CameraViewAngle.LEFT), maxDim)
                val riBmp = extractBitmap(config.previewMapping(CameraViewAngle.RIGHT), maxDim)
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

            // ── 3a. Fullscreen 360 4-Cam View Mode (sync-3a-full360-4cam-view.png) ───────────
            openFull360(activity, CameraViewAngle.ALL_4)
            stopCamService()
            publishQuad(cfgAll4, seq = 2L, full360All4 = true)
            SystemClock.sleep(900)
            capture(instrumentation, "sync-3a-full360-4cam-view.png")

            // ── 3b. Fullscreen 360 4-Cam Calibration Rail open (sync-3b-full360-4cam-calib.png)
            // Compute the exact screen Y of FullScreen360OverlayView's top bar ("Căn chỉnh" at x=1244).
            val full360TopY = findFull360OverlayTopY(activity)
            ui.tap(1244f, full360TopY + 34f)
            SystemClock.sleep(900)
            capture(instrumentation, "sync-3b-full360-4cam-calib.png")

            // ── 4. Fullscreen 360 Single-Cam (FRONT) (sync-4-full360-single.png) ─────────────
            selectFull360(activity, CameraViewAngle.FRONT)
            stopCamService()
            publishQuad(cfgAll4, seq = 3L, full360All4 = false)
            publishMain(cfgAll4, CameraViewAngle.FRONT, seq = 3L)
            SystemClock.sleep(900)
            capture(instrumentation, "sync-4-full360-single.png")

            // ── 5. Turn-Signal Side Cam (LEFT) (sync-5-turn-signal.png) ──────────────────────
            closeFull360(activity)
            SystemClock.sleep(400)
            signal(activity, left = true, right = false, hazard = false)
            stopCamService(waitBeforeMs = 450L)
            DetectGate.previewActive = false
            DetectGate.source = AdasSource.CAMERA
            DetectGate.live = true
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
            // Re-assert turn signal immediately before publishSide + capture so fakeSignals timer cannot dismiss it.
            signal(activity, left = true, right = false, hazard = false)
            publishSide(cfgFront, SurroundSide.LEFT, seq = 4L)
            SystemClock.sleep(350)
            capture(instrumentation, "sync-5-turn-signal.png")

            // ── 6. Reverse Gear Auto-360 (REAR + live mini-quad) (sync-6-reverse-auto360.png)
            signal(activity, left = false, right = false, hazard = false)
            SystemClock.sleep(400)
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
            instrumentation.runOnMainSync {
                LiveCanBus.gear = "R"
                LiveCanBus.setMcuReverse(true)
            }
            SystemClock.sleep(700)
            stopCamService()
            publishQuad(cfgAll4, seq = 5L, full360All4 = false)
            publishMain(cfgAll4, CameraViewAngle.REAR, seq = 5L)
            SystemClock.sleep(900)
            capture(instrumentation, "sync-6-reverse-auto360.png")

            // ── 7. Real VF3 17-08-05_004.png rendered through production FullScreen360OverlayView
            instrumentation.runOnMainSync {
                LiveCanBus.setMcuReverse(false)
                LiveCanBus.gear = "P"
            }
            SystemClock.sleep(500)
            closeFull360(activity)
            SystemClock.sleep(500)
            val extDir = checkNotNull(context.getExternalFilesDir(null))
            val realFile = java.io.File(extDir, "real_vf3_17_08_05_004.png")
            assertTrue("Expected real VF3 frame at ${realFile.absolutePath}", realFile.isFile)
            if (realFile.isFile) {
                val realBmp = android.graphics.BitmapFactory.decodeFile(realFile.absolutePath)
                if (realBmp != null) {
                    val realW = realBmp.width
                    val realH = realBmp.height
                    val realYuv = bitmapToYuv420(realBmp)
                    realBmp.recycle()
                    // DVR 17-08-05_004.png has TL(0)=FRONT, TR(1)=REAR, BL(2)=LEFT, BR(3)=RIGHT upright.
                    // Top-down surround orientation around VF3: FRONT=0°, REAR=180°, LEFT=270° CW, RIGHT=90° CW.
                    val surroundMap = CameraMap.from(
                        order = listOf(0, 1, 2, 3),
                        rotations = listOf(0, 180, 270, 90),
                    )
                    runBlocking {
                        prefs.resetQuadTileCalibrations()
                        prefs.setCameraSlot(CameraViewAngle.FRONT, 0, 0)
                        prefs.setCameraSlot(CameraViewAngle.REAR, 1, 180)
                        prefs.setCameraSlot(CameraViewAngle.LEFT, 2, 270)
                        prefs.setCameraSlot(CameraViewAngle.RIGHT, 3, 90)
                        // Clear any flips from the synthetic test phase.
                        val cur = prefs.preferences.first().cameraMap
                        for (a in QuadTileCalibration.slots) {
                            if (cur.flipXOf(a)) prefs.toggleCameraFlipX(a)
                            if (cur.flipYOf(a)) prefs.toggleCameraFlipY(a)
                        }
                    }
                    runBlocking {
                        withTimeout(5_000L) {
                            CameraPreviewBridge.quadConfigFlow.first { it.cameraMap == surroundMap }
                        }
                    }
                    val realCfg = QuadCameraConfig(
                        feedMode = CameraFeedMode.QUAD_2X2,
                        cameraMap = surroundMap,
                        viewAngle = CameraViewAngle.ALL_4,
                    )
                    val maxDim = quadPreviewTargetMaxDim(realW, realH, fullScreen360Open = true, fullScreen360Angle = CameraViewAngle.ALL_4)
                    fun extractReal(angle: CameraViewAngle): Bitmap {
                        val mapping = realCfg.previewMapping(angle)
                        val (dw, dh) = computePreviewBufferSize(realW, realH, mapping, maxDim)
                        val out = IntArray(dw * dh)
                        yuv420ToRgbAndLuma(
                            yBuf = ByteBuffer.wrap(realYuv.y),
                            uBuf = ByteBuffer.wrap(realYuv.u),
                            vBuf = ByteBuffer.wrap(realYuv.v),
                            yRowStride = realW,
                            yPixelStride = 1,
                            uvRowStride = realW / 2,
                            uvPixelStride = 1,
                            srcW = realW,
                            srcH = realH,
                            dstW = dw,
                            dstH = dh,
                            outArgb = out,
                            outLuma = null,
                            mapping = mapping,
                        )
                        return Bitmap.createBitmap(out, dw, dh, Bitmap.Config.ARGB_8888).also {
                            allocatedBitmaps.add(it)
                        }
                    }
                    openFull360(activity, CameraViewAngle.ALL_4)
                    stopCamService()
                    CameraPreviewBridge.publishSurroundPreview(
                        QuadSurroundPreview(
                            front = extractReal(CameraViewAngle.FRONT),
                            rear = extractReal(CameraViewAngle.REAR),
                            left = extractReal(CameraViewAngle.LEFT),
                            right = extractReal(CameraViewAngle.RIGHT),
                            frameSeq = 6L,
                            sourceConfig = realCfg,
                            sourceWidth = realW,
                            sourceHeight = realH,
                        ),
                    )
                    SystemClock.sleep(1_000)
                    capture(instrumentation, "sync-7-real-vf3-2piece.png")
                }
            }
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

    private fun findFull360OverlayTopY(activity: MainActivity): Float {
        var topY = 0f
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                val hostField = MainActivity::class.java.getDeclaredField("cameraOverlayHost")
                hostField.isAccessible = true
                val host = hostField.get(activity) ?: return@runOnMainSync
                val viewField = host.javaClass.getDeclaredField("full360View")
                viewField.isAccessible = true
                val view = viewField.get(host) as? android.view.View ?: return@runOnMainSync
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                topY = loc[1].toFloat()
            } catch (_: Throwable) {
            }
        }
        return topY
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

        return bitmapToYuv420(fullBmp).also { fullBmp.recycle() }
    }

    private fun bitmapToYuv420(bmp: Bitmap): YuvFrame {
        val srcW = bmp.width
        val srcH = bmp.height
        val argb = IntArray(srcW * srcH)
        bmp.getPixels(argb, 0, srcW, 0, 0, srcW, srcH)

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
