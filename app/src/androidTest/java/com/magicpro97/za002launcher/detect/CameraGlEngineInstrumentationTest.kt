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
import com.magicpro97.za002launcher.detect.gl.GroundBinding
import com.magicpro97.za002launcher.detect.gl.GroundSession
import com.magicpro97.za002launcher.detect.gl.GroundKey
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
    fun parkedTrialOes() {
        val proof = InstrumentationRegistry.getArguments().getString("parkProof") == "true"
        org.junit.Assume.assumeTrue("Dedicated 1600x720 mdpi emulator fixture", proof)
        grantOverlayPermission()
        val app = context.appEntryPoints()
        val engine = app.cameraGlEngine()
        val bridge = app.cameraPreviewBridge()
        val gate = app.detectGate()
        val gear = app.gearSource()
        val lock = app.drivingLock()
        val inputs = PreviewInputs(app, MutableStateFlow(false))
        val day = checkNotNull(android.graphics.BitmapFactory.decodeFile(context.filesDir.resolve("quad.png").path))
        val night = Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(night).apply {
            drawBitmap(day,0f,0f,null)
            drawColor(0x99000000.toInt())
        }
        val s = checkNotNull(engine.prepareCameraInput(1280,720))
        val frame = com.magicpro97.za002launcher.domain.Vf3CanFrame(0,"P",true,0,false,false,null,null,false,false,
            false,null,null,null,false,false,false,false,false,false)
        val lp = overlayParams(1600,720)
        lateinit var overlay: FullScreen360OverlayView
        var source = day
        fun feed(count: Int, can: Boolean = true) {
            repeat(count) {
                if (can) lock.updateDriving(frame,frame,SystemClock.elapsedRealtime())
                post(s,source)
                SystemClock.sleep(70)
            }
        }
        fun tap(x: Float,y: Float) {
            instrumentation.runOnMainSync {
                val now = SystemClock.uptimeMillis()
                for (action in 0..1) {
                    val e = android.view.MotionEvent.obtain(now,now,action,x,y,0)
                    try { overlay.dispatchTouchEvent(e) } finally { e.recycle() }
                }
            }
        }
        fun capture(name: String, selected: Int) {
            val origin = IntArray(2)
            instrumentation.runOnMainSync { overlay.getLocationOnScreen(origin) }
            val display = instrumentation.uiAutomation.takeScreenshot()
            val shot = Bitmap.createBitmap(display,origin[0],origin[1],1600,720)
            if (shot !== display) display.recycle()
            try {
                context.filesDir.resolve("sync-$name.png").outputStream().use {
                    shot.compress(Bitmap.CompressFormat.PNG,100,it)
                }
                val p = shot.getPixel(170,574)
                assertEquals(name,selected >= 0,Color.red(p)>190 && Color.green(p)>135 && Color.blue(p)<160)
                if (name == "reverse" || name == "return") {
                    // The dim fixture has no bright red or green pixels. Both guide bars
                    // must cross the middle of the right pane in R and disappear on exit.
                    val column = (180 until 720).map { shot.getPixel(1066,it) }
                    assertEquals("red guide $name", name == "reverse",
                        column.any { Color.red(it)>240 && Color.green(it) in 70..95 })
                    assertEquals("green guide $name", name == "reverse",
                        column.any { Color.green(it)>225 && Color.red(it) in 95..115 })
                }
                if (selected >= 0) {
                    val cell = shot.getPixel(133*selected+8,656)
                    assertTrue(name,Color.red(cell)>190 && Color.green(cell)>135)
                }
            } finally { shot.recycle() }
        }
        try {
            bridge.updateUserConfig(CameraFeedMode.QUAD_2X2,CameraViewAngle.FRONT,true,previewMap)
            gear.gear = "P"
            gate.source = AdasSource.CAMERA
            gate.previewActive = true
            engine.setCameraStreaming(true,realtime = true)
            instrumentation.runOnMainSync {
                overlay = FullScreen360OverlayView(context,CameraViewAngle.FRONT,false,{}, { _, _ -> },
                    onClose = {}, onOpenStock360 = {}, telemetry = overlayTelemetry, manualPreview = inputs,
                    resizePreview = { v,narrow ->
                        lp.width = if (narrow) 1040 else 1600
                        windows.updateViewLayout(v,lp)
                        true
                    })
                overlay.updateCameraSource(AdasSource.CAMERA)
                overlay.updateDrivingState(com.magicpro97.za002launcher.domain.DrivingState.PARKED)
                windows.addView(overlay,lp)
            }
            feed(30)
            check(inputs.eligible(SystemClock.elapsedRealtime())) { "source=${engine.trialFrameMs}, ${lock.driving.value}" }
            tap(1500f,680f)
            feed(4)
            capture("menu",-1)
            feed(3) // Refresh the fixture after synchronous screenshot compression.
            tap(1500f,352f)
            feed(8)
            capture("front",0)
            for (i in 1..3) {
                tap(i*133f+66f,680f)
                feed(5)
                capture("angle$i",i)
            }
            source = night
            instrumentation.runOnMainSync { overlay.applyTheme(true) }
            feed(5)
            capture("night",3)
            tap(66f,680f)
            feed(5)
            capture("night-360",0)
            for (i in 1..3) {
                tap(i*133f+66f,680f)
                feed(5)
                capture("night-angle$i",i)
            }
            feed(10,false)
            capture("stale",-1)
            feed(20)
            capture("repark",-1)
            assertEquals(1600,overlay.width)
            tap(800f,400f)
            feed(3)
            tap(1500f,680f)
            feed(3)
            tap(1500f,352f)
            feed(6)
            capture("night-front",0)
            tap(240f,596f)
            feed(5)
            capture("exit",-1)
            tap(800f,400f)
            feed(3)
            tap(1500f,680f)
            feed(4)
            capture("night-menu",-1)
            feed(3)
            tap(1500f,352f)
            feed(6)
            capture("reopened",0)
            gear.setMcuReverse(true)
            // The real coordinator selects rear after gear publication. Check cancellation before routing.
            feed(3)
            capture("interrupted",-1)
            instrumentation.runOnMainSync { overlay.setActiveAngle(CameraViewAngle.REAR) }
            feed(15) // Allow the software compositor to present the rear HUD.
            capture("reverse",-1)
            gear.setMcuReverse(false)
            instrumentation.runOnMainSync { overlay.setActiveAngle(CameraViewAngle.FRONT) }
            feed(15)
            capture("return",-1)
            assertEquals(1600,overlay.width)
        } finally {
            instrumentation.runOnMainSync { if (overlay.isAttachedToWindow) windows.removeViewImmediate(overlay) }
            engine.setCameraStreaming(false)
            gate.source = AdasSource.NONE
            gear.setMcuReverse(false)
            gear.gear = null
            lock.clear()
            day.recycle()
            night.recycle()
        }
    }

    @Test
    fun revokedTrialClearCannotConsumeTheNextRealPresentation() {
        grantOverlayPermission()
        val engine = CameraGlEngine()
        val view = CameraTargetTextureView(context, GlTargetId.FULL360, engine)
        val inputs = PreviewInputs(context.appEntryPoints(), MutableStateFlow(false))
        val token = ParkTrial(inputs, com.magicpro97.za002launcher.domain.DrivingSample("P", 0, true, 1))
        token.stop()
        val rear = GlRenderSpec(
            GlLayoutMode.FULL360_SPLIT, CameraFeedMode.QUAD_2X2, previewMap,
            primaryAngle = CameraViewAngle.REAR, primaryRectPx = RegionRect(533f, 0f, 1600f, 720f),
            secondaryRectPx = RegionRect(0f, 0f, 532f, 720f),
        )
        val frame = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        try {
            val input = checkNotNull(engine.prepareCameraInput(1280, 720))
            val clear = java.util.concurrent.CountDownLatch(1)
            val secondClear = java.util.concurrent.CountDownLatch(1)
            val real = java.util.concurrent.CountDownLatch(1)
            engine.setCameraStreaming(true, realtime = true)
            instrumentation.runOnMainSync {
                val listener = checkNotNull(view.surfaceTextureListener)
                view.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener by listener {
                    override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) {
                        listener.onSurfaceTextureUpdated(texture)
                        if (engine.latchedFrames > 0) clear.countDown()
                        if (engine.latchedFrames > 1) secondClear.countDown()
                        if (engine.presentation(texture) != null) real.countDown()
                    }
                }
                view.setRenderSpec(rear.copy(trial = TrialImage(token, GroundLookup(1, 1, 1280))))
                windows.addView(view, overlayParams(1600, 720))
            }
            instrumentation.waitForIdleSync()
            post(input, frame)
            assertTrue(clear.await(3, java.util.concurrent.TimeUnit.SECONDS))
            // A first TextureView callback can belong to attach. The second
            // latched source guarantees the GL owner finished the first swap.
            post(input, frame)
            assertTrue(secondClear.await(3, java.util.concurrent.TimeUnit.SECONDS))
            val window = checkNotNull(view.surfaceTexture)
            assertEquals(2L, engine.latchedFrames)
            assertEquals(null, engine.presentation(window))
            // No new post. A real redraw must still be able to consume this same source.
            instrumentation.runOnMainSync { view.setRenderSpec(rear) }
            assertTrue(real.await(3, java.util.concurrent.TimeUnit.SECONDS))
            val first = checkNotNull(engine.presentation(window))
            assertEquals(1L, first.sequence)
            assertTrue(first.targetGeneration > 0 && first.routeGeneration > 1)
            assertTrue(first.sourceSerial > 0 && first.sensorNs > 0)
            assertTrue(first.swapEndNs >= first.swapStartNs)
            assertEquals("owner", token.firstStop?.requestedBy)
        } finally {
            instrumentation.runOnMainSync { if (view.isAttachedToWindow) windows.removeViewImmediate(view) }
            engine.close()
            frame.recycle()
        }
    }

    @Test
    fun leftGroundOesDayNightReverseAndRevocation() {
        grantOverlayPermission()
        val engine = CameraGlEngine()
        val view = CameraTargetTextureView(context, GlTargetId.FULL360, engine)
        val map = CameraMap.from(listOf(0,1,2,3), listOf(0,0,270,90))
        val spec = GlRenderSpec(GlLayoutMode.FULL360_SPLIT, CameraFeedMode.QUAD_2X2, map,
            primaryRectPx = RegionRect(533f,0f,1600f,720f), secondaryRectPx = RegionRect(0f,0f,532f,720f))
        val key = GroundKey("fixture","quad","full",map,1280,720)
        val session = GroundSession(key)
        val valid = java.util.concurrent.atomic.AtomicBoolean(true)
        fun eye(x: Double,y: Double,h: Double,yaw: Double,pitch: Double) =
            GroundEye(x,y,h,Math.toRadians(yaw),Math.toRadians(pitch),0.0,185.0,185.0,
                319.5,179.5,1.55,listOf(-.025,0.0,0.0,0.0))
        val profile = GroundProfile(map,1280,720,.84,1.59,listOf(
            eye(0.0,1.58,.66,0.0,29.0), eye(0.0,-1.58,.8,180.0,34.0),
            eye(-.91,.5,.96,-90.0,45.0), eye(.91,.5,.96,90.0,45.0)))
        val binding = checkNotNull(GroundBinding.prepare(session,key,profile,45.0,valid::get))
        val input = checkNotNull(engine.prepareCameraInput(1280,720))
        val proof = InstrumentationRegistry.getArguments().getString("groundProof") == "true"
        val day = if (proof) checkNotNull(android.graphics.BitmapFactory.decodeFile(context.filesDir.resolve("quad.png").path))
            else Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }
        val night = day.copy(Bitmap.Config.ARGB_8888,true)
        android.graphics.Canvas(night).drawColor(0x88000000.toInt())
        var dayRight: Int? = null
        fun capture(name: String, projected: Boolean, frame: Bitmap): Int {
            post(input,frame)
            var right = 0
            val error = awaitDifference(view) { bitmap ->
                val center = bitmap.getPixel(266,360)
                val masked = abs(Color.red(center)-10)<3 && abs(Color.green(center)-18)<3 && abs(Color.blue(center)-28)<3
                right = bitmap.getPixel(1080,360)
                val source = frame.getPixel(320,160)
                val reference = dayRight
                val expected = if (frame === day) reference else reference?.let { Color.rgb(
                    Color.red(it)*119/255, Color.green(it)*119/255, Color.blue(it)*119/255) }
                val wrongFrame = name != "reverse" && expected != null &&
                    (abs(Color.red(right)-Color.red(expected))>3 || abs(Color.green(right)-Color.green(expected))>3 ||
                        abs(Color.blue(right)-Color.blue(expected))>3)
                if (masked != projected || wrongFrame || Color.alpha(right) != 255 || Color.alpha(center) != 255 ||
                    right == Color.BLACK || center == Color.BLACK || right == spec.placeholderArgb ||
                    (!proof && abs(Color.red(right)-Color.red(source))>3)) 255.0
                else {
                    if (proof) context.filesDir.resolve("$name.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
                    }
                    0.0
                }
            }
            assertEquals(name,0.0,error,0.0)
            return right
        }
        try {
            instrumentation.runOnMainSync {
                view.setRenderSpec(spec)
                windows.addView(view,overlayParams(1600,720))
            }
            engine.setCameraStreaming(true)
            val before = capture("before",false,day)
            dayRight = before
            checkNotNull(engine.prepareCameraInput(1280,720,session))
            engine.setCameraStreaming(true,binding)
            assertEquals(before,capture("day",true,day))
            capture("night",true,night)
            instrumentation.runOnMainSync { view.setRenderSpec(spec.copy(primaryAngle=CameraViewAngle.REAR,reverseZoom=true)) }
            capture("reverse",false,night)
            instrumentation.runOnMainSync { view.setRenderSpec(spec) }
            capture("return",true,day)
            valid.set(false)
            assertEquals(before,capture("revoked",false,day))
        } finally {
            instrumentation.runOnMainSync { windows.removeViewImmediate(view) }
            engine.close()
            day.recycle()
            night.recycle()
        }
    }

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
