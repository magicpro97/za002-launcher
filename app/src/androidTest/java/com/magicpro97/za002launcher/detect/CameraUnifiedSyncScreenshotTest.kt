package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.warnLevel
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
import com.magicpro97.za002launcher.SteeringPacket
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import org.junit.Test
import org.junit.runner.RunWith

/** Captures the production GLES preview and HUD in all launcher camera layouts. */
@RunWith(AndroidJUnit4::class)
class CameraUnifiedSyncScreenshotTest {

    @Test
    fun captureAllUnifiedSyncScreenshots() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val detectionBus = context.appEntryPoints().detectionBus()
        val cameraPreviewBridge = context.appEntryPoints().cameraPreviewBridge()
        val detectGate = context.appEntryPoints().detectGate()
        val gearSource = context.appEntryPoints().gearSource()
        val prefs = DefaultCarPrefsRepository(context)
        val before = runBlocking { prefs.preferences.first() }
        val ui = instrumentation.uiAutomation

        // Grant overlay + location permissions so no system permission dialog obscures Home or blocks touches.
        ui.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow").close()
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_FINE_LOCATION").close()
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_COARSE_LOCATION").close()
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.CAMERA").close()
        ui.executeShellCommand("mkdir -p /sdcard/Pictures/za002-sync").close()
        SystemClock.sleep(400)

        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity

        val engine = context.appEntryPoints().cameraGlEngine()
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

            // Wait for HomeViewModel to propagate the new CameraMap to the CameraPreviewBridge singleton.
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
                    cameraPreviewBridge.quadConfigFlow.first { it.cameraMap == targetMap }
                }
            }
            instrumentation.runOnMainSync {
                context.stopService(Intent(context, ScreenCaptureService::class.java))
            }
            val cameraDeadline = SystemClock.elapsedRealtime() + 5_000L
            while (cameraPreviewBridge.reconcileCamera != null || !context.appEntryPoints().stock360Handover().cameraIdle()) {
                check(SystemClock.elapsedRealtime() < cameraDeadline) { "Camera owner did not release fixture input" }
                SystemClock.sleep(25L)
            }
            // The fixture supplies frames to the shared GL input. Keep Camera2 from attaching to it.
            instrumentation.runOnMainSync { cameraPreviewBridge.reconcileCamera = {} }

            val synthetic = buildSyntheticQuad(1280, 720, targetMap)
            try {
                fun feedOes(bitmap: Bitmap = synthetic) {
                    val surface = checkNotNull(engine.prepareCameraInput(bitmap.width, bitmap.height))
                    engine.setCameraYielded(false)
                    engine.setScreenOff(false)
                    engine.setCameraStreaming(true)
                    detectGate.source = AdasSource.CAMERA
                    detectGate.live = true
                    detectionBus.latest = null
                    val canvas = surface.lockCanvas(null)
                    try {
                        canvas.drawBitmap(bitmap, 0f, 0f, null)
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                    }
                }

                feedOes()
                SystemClock.sleep(2_000)
                capture(instrumentation, "sync-1-home-4cam.png")
                val homeShots = mapOf(
                    CameraViewAngle.FRONT to "sync-2a-home-single-front.png",
                    CameraViewAngle.LEFT to "sync-2b-home-single-left.png",
                    CameraViewAngle.RIGHT to "sync-2c-home-single-right.png",
                    CameraViewAngle.REAR to "sync-2d-home-single-rear.png",
                )
                for ((angle, name) in homeShots) {
                    runBlocking {
                        prefs.setAdasCameraAngle(angle)
                        withTimeout(5_000L) { cameraPreviewBridge.quadConfigFlow.first { it.viewAngle == angle } }
                    }
                    capture(instrumentation, name)
                }

                openFull360(activity, CameraViewAngle.ALL_4)
                feedOes()
                capture(instrumentation, "sync-3a-full360-4cam-view.png")
                val top = findFull360OverlayTopY(activity)
                ui.tap(1500f, top + 680f) // Thêm
                ui.tap(1500f, top + 480f) // Căn chỉnh
                capture(instrumentation, "sync-3b-full360-4cam-calib.png")

                selectFull360(activity, CameraViewAngle.LEFT)
                feedOes()
                capture(instrumentation, "sync-4-full360-single.png")

                closeFull360(activity)
                signal(activity, left = true, right = false, hazard = false)
                signal(activity, left = true, right = false, hazard = false)
                feedOes()
                capture(instrumentation, "sync-5-turn-signal.png")

                signal(activity, left = false, right = false, hazard = false)
                instrumentation.runOnMainSync {
                    gearSource.gear = "R"
                    gearSource.setMcuReverse(true)
                }
                feedOes()
                capture(instrumentation, "sync-6-reverse-auto360.png")
                fun steer(angle: Int) = instrumentation.runOnMainSync {
                    val packet = checkNotNull(SteeringPacket.parse("""{"angle":$angle,"speed":0}"""))
                    cameraPreviewBridge.verifiedReverseSteering.accept(packet, SystemClock.elapsedRealtime())
                }
                // Positive steering is a left turn and bends the guides toward screen left.
                steer(320)
                feedOes()
                capture(instrumentation, "sync-6b-reverse-ackermann.png")
                steer(-320)
                feedOes()
                capture(instrumentation, "sync-6d-reverse-right.png")
                // Leave R, turn the wheel, come back: the guides must already be curved.
                instrumentation.runOnMainSync {
                    gearSource.setMcuReverse(false)
                    gearSource.gear = "D"
                }
                steer(200)
                instrumentation.runOnMainSync { gearSource.gear = "R" }
                feedOes()
                capture(instrumentation, "sync-6e-reverse-entry-keeps-angle.png")

                // The default rear orientation is portrait. Verify the full tile and both side bars.
                instrumentation.runOnMainSync {
                    cameraPreviewBridge.verifiedReverseSteering.forget()
                }
                val portraitMap = targetMap.withRotationStep(CameraViewAngle.REAR, -90)
                runBlocking {
                    prefs.rotateCamera(CameraViewAngle.REAR, -90)
                    withTimeout(5_000L) {
                        cameraPreviewBridge.quadConfigFlow.first { it.cameraMap == portraitMap }
                    }
                }
                val portrait = buildSyntheticQuad(1280, 720, portraitMap)
                try {
                    // Two new frames are needed to recover if mapping changes tripped the watchdog.
                    repeat(2) { feedOes(portrait); SystemClock.sleep(120) }
                    val now = SystemClock.elapsedRealtime()
                    val box = Warning(ObjectClass.CAR, 0.95f, 90f, 68f, 200f, 101f, 4f, warnLevel(4f))
                    val rear = evaluateSideRisk(SurroundSide.REAR, listOf(Track(1, box, 0f, 0f, emptyList())), now)
                    detectionBus.latest = Frame(
                        null, emptyList(), emptyList(), null, 0L, capturedAtMs = now,
                        surround = SurroundSnapshot(rear = rear),
                    )
                    capture(instrumentation, "sync-6c-reverse-portrait.png")
                    detectionBus.latest = null
                } finally {
                    portrait.recycle()
                }
            } finally {
                synthetic.recycle()
            }

            instrumentation.runOnMainSync {
                gearSource.setMcuReverse(false)
                gearSource.gear = "P"
            }
            closeFull360(activity)
            // Let the automatic reverse hold expire before opening the next manual view.
            SystemClock.sleep(2_000)
            val real = instrumentation.context.assets.open("camera-gl/17-08-05_004.png").use {
                checkNotNull(android.graphics.BitmapFactory.decodeStream(it))
            }
            try {
                val surroundMap = CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 180, 270, 90))
                runBlocking {
                    prefs.resetQuadTileCalibrations()
                    prefs.resetCameraMap(sidesOnly = false)
                    for (angle in CameraMap.angles) {
                        val slot = surroundMap.slot(angle)
                        prefs.setCameraSlot(angle, slot.quadrant, slot.rotationDeg)
                    }
                    withTimeout(5_000L) { cameraPreviewBridge.quadConfigFlow.first { it.cameraMap == surroundMap } }
                }
                openFull360(activity, CameraViewAngle.ALL_4)
                engine.setCameraYielded(false)
                engine.setScreenOff(false)
                engine.setCameraStreaming(false)
                detectGate.source = AdasSource.CAMERA
                assertTrue(engine.uploadFallbackMosaic(real))
                capture(instrumentation, "sync-7-real-vf3-2piece.png")
            } finally {
                real.recycle()
            }
        } finally {
            instrumentation.runOnMainSync {
                gearSource.setMcuReverse(false)
                gearSource.gear = "P"
            }
            SystemClock.sleep(400)
            engine.setCameraStreaming(false)
            engine.resetCameraInput()
            detectionBus.latest = null
            instrumentation.runOnMainSync {
                activity.finish()
                cameraPreviewBridge.reconcileCamera = null
            }
            runBlocking {
                prefs.setAdasViewMode(before.adasViewMode)
                prefs.setAdasCameraFeedMode(before.adasCameraFeedMode)
                prefs.setAdasCameraAngle(before.adasCameraAngle)
                prefs.resetCameraMap(sidesOnly = false)
                prefs.resetQuadTileCalibrations()
            }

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

    private fun buildSyntheticQuad(srcW: Int, srcH: Int, map: CameraMap): Bitmap {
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

        return fullBmp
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
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.cameras.openFullScreen360(angle) }
    }

    private fun selectFull360(activity: MainActivity, angle: CameraViewAngle) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.cameras.selectFullScreen360Angle(angle) }
    }

    private fun closeFull360(activity: MainActivity) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.cameras.closeFullScreen360() }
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
        val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            assertEquals(1600, screenshot.width)
            assertEquals(720, screenshot.height)
            if (name == "sync-7-real-vf3-2piece.png") {
                val colours = (300..1_300 step 100).flatMap { x ->
                    (200..600 step 100).map { y -> screenshot.getPixel(x, y) }
                }
                assertTrue("The real VF3 fixture must fill the camera area", colours.toSet().size >= 12)
            }
            val status = instrumentation.uiAutomation.executeShellCommand("screencap -p /sdcard/Pictures/za002-sync/$name")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(status).use { it.read() }
        } finally {
            screenshot.recycle()
        }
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
