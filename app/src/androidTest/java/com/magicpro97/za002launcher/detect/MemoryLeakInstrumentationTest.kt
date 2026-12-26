package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.Vf3UsbCan
import com.magicpro97.za002launcher.GEAR_KEY
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.domain.gearText
import com.magicpro97.za002launcher.data.readSettingsInt
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.detect.gl.CameraTargetTextureView
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.ui.Rail
import com.magicpro97.za002launcher.ui.HomeViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.magicpro97.za002launcher.ui.TelemetryState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.Reference
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MemoryLeakInstrumentationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val engine = context.appEntryPoints().cameraGlEngine()
    private val cameraPreviewBridge = context.appEntryPoints().cameraPreviewBridge()
    private val detectGate = context.appEntryPoints().detectGate()
    private val gearSource = context.appEntryPoints().gearSource()
    private val drivingLock = context.appEntryPoints().drivingLock()
    private val overlayTelemetry = MutableStateFlow(TelemetryState())

    @Test
    fun overlayTargetsAndBitmapsReleaseAcrossFiftyCycles() {
        val requested = InstrumentationRegistry.getArguments().getString("leakCycles")
        val cycles = if (requested == null) 50 else requireNotNull(requested.toIntOrNull())
        require(cycles == 50 || cycles == 100)
        val grant = instrumentation.uiAutomation.executeShellCommand(
            "appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow",
        )
        android.os.ParcelFileDescriptor.AutoCloseInputStream(grant).use { it.readBytes() }
        val watch = WatchedReferences()
        val input = checkNotNull(engine.prepareCameraInput(640, 360))
        engine.setCameraYielded(false)
        engine.setScreenOff(false)
        engine.setCameraStreaming(true)
        engine.drain()
        val baselineTargets = engine.targetCount()
        try {
            MemoryTestProbe(context).use { probe ->
                repeat(10) { cycle -> exerciseOverlays(cycle, watch, if (cycle == 0) input else null) }
                watch.assertCleared()
                val baseline = probe.sample(SystemClock::elapsedRealtime)
                repeat(cycles - 10) { index ->
                    val cycle = index + 11
                    exerciseOverlays(cycle - 1, watch)
                    if (cycle % 10 == 0 && cycle < cycles) {
                        val trend = probe.sample(SystemClock::elapsedRealtime)
                        log("overlay cycle $cycle memory ${trend.kib} KiB")
                    }
                }
                watch.assertCleared()
                val endpoint = probe.sample(SystemClock::elapsedRealtime)
                assertEquals(baselineTargets, engine.targetCount())
                assertEquals(0, engine.badSurfaceErrors)
                assertDelta(baseline, endpoint, MemoryMetric.NATIVE_PSS, 4096)
                assertDelta(baseline, endpoint, MemoryMetric.TOTAL_PSS, 8192)
                if (baseline[MemoryMetric.GRAPHICS] == 0L && endpoint[MemoryMetric.GRAPHICS] == 0L) {
                    log("emulator driver trả graphics=0, thiếu tín hiệu graphics driver")
                } else {
                    assertDelta(baseline, endpoint, MemoryMetric.GRAPHICS, 4096)
                }
            }
        } finally {
            engine.setCameraStreaming(false)
            engine.resetCameraInput()
            engine.drain()
        }
    }

    private fun exerciseOverlays(cycle: Int, watch: WatchedReferences, input: android.view.Surface? = null) {
        val windows = checkNotNull(context.getSystemService(WindowManager::class.java))
        val side = SideCamOverlayView(context, SideCamOverlay.LEFT, true, {}, {}, telemetry = overlayTelemetry)
        val full = FullScreen360OverlayView(context, CameraViewAngle.ALL_4, true, {}, { _, _ -> },
            onClose = {}, onOpenStock360 = {}, telemetry = overlayTelemetry).apply {
            updateDrivingState(com.magicpro97.za002launcher.domain.DrivingState.PARKED)
        }
        val views = listOf(full, side)
        val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        try {
            watch.add("full-$cycle", full)
            watch.add("side-$cycle", side)
            views.forEachIndexed { index, view -> watch.add("target-$cycle-$index", view.cameraTexture) }
            watch.add("first-upload-$cycle", bitmap)
            instrumentation.runOnMainSync {
                windows.addView(side, overlayParams(320, 220, 560))
                side.updateDetection(
                    Frame(null, emptyList(), emptyList(), null, 0L, surround = SurroundSnapshot(
                        left = SideRiskSummary(SurroundSide.LEFT, WarnLevel.RED, 2f),
                    )),
                )
            }
            if (cycle == 0) {
                val blink = SideCamOverlayView::class.java.getDeclaredField("blinkOn").apply { isAccessible = true }
                await("red side warning blink", 1_500) {
                    var active = true
                    instrumentation.runOnMainSync { active = blink.getBoolean(side) }
                    !active
                }
            }
            if (input != null) {
                val canvas = input.lockCanvas(null)
                try { canvas.drawColor(Color.GREEN) } finally { input.unlockCanvasAndPost(canvas) }
                verifyPixel(side, GlLayoutMode.FULL360_SPLIT, watch, "oes-$cycle", Color.GREEN)
            }
            // Clear the OES frame so the remaining checks read the fallback upload.
            engine.setCameraStreaming(false)
            engine.setCameraStreaming(true)
            bitmap.eraseColor(Color.GREEN)
            assertTrue(engine.uploadFallbackMosaic(bitmap))
            verifyPixel(side, GlLayoutMode.FULL360_SPLIT, watch, "single-$cycle", Color.GREEN)
            instrumentation.runOnMainSync { windows.addView(full, overlayParams(520, 292, 10)) }
            val resized = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
            try {
                watch.add("resized-upload-$cycle", resized)
                resized.eraseColor(Color.BLUE)
                assertTrue(engine.uploadFallbackMosaic(resized))
                verifyPixel(full, GlLayoutMode.QUAD_TWO_PIECE_VIEW, watch, "quad-$cycle", Color.BLUE)
                resized.eraseColor(Color.GREEN)
                assertTrue(engine.uploadFallbackMosaic(resized))
                instrumentation.runOnMainSync {
                    val w = full.width.toFloat()
                    val h = full.height.toFloat()
                    val d = context.resources.displayMetrics.density
                    for (button in listOf(dockRect(DockItem.MORE, w, h, d), moreRect(MoreItem.CALIBRATE, w, h, d))) {
                        val time = SystemClock.uptimeMillis()
                        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                            val event = MotionEvent.obtain(time, time, action, button.left + 20f * d, button.centerY, 0) // The tiny window puts the close button over the rest.
                            try { full.onTouchEvent(event) } finally { event.recycle() }
                        }
                    }
                }
                verifyPixel(full, GlLayoutMode.QUAD_TWO_PIECE_CALIB, watch, "calib-$cycle", Color.GREEN)
                instrumentation.runOnMainSync { full.setActiveAngle(CameraViewAngle.LEFT) }
                verifyPixel(full, GlLayoutMode.FULL360_SPLIT, watch, "split-$cycle", Color.GREEN)
            } finally {
                resized.recycle()
            }
        } finally {
            instrumentation.runOnMainSync {
                side.clearBuffers()
                full.clearBuffers()
                views.filter { it.isAttachedToWindow }.forEach(windows::removeViewImmediate)
            }
            engine.drain()
            instrumentation.waitForIdleSync()
            bitmap.recycle()
        }
    }

    private fun verifyPixel(
        view: CameraHudLayout,
        expectedMode: GlLayoutMode,
        watch: WatchedReferences,
        label: String,
        color: Int,
    ) {
        val specField = CameraHudLayout::class.java.getDeclaredField("currentSpec").apply { isAccessible = true }
        await(label, 3_000) {
            var output: Bitmap? = null
            var region: RegionRect? = null
            instrumentation.runOnMainSync {
                val spec = specField.get(view) as? GlRenderSpec
                if (view.cameraTexture.isAvailable && spec?.layoutMode == expectedMode) {
                    region = spec.primaryRectPx
                    output = view.cameraTexture.bitmap
                }
            }
            val bitmap = output ?: return@await false
            try {
                val x = region?.let { (it.left + it.right) / 2 } ?: bitmap.width / 2f
                val y = region?.let { it.top + (it.bottom - it.top) * 0.15f } ?: bitmap.height / 3f
                val pixel = bitmap.getPixel(x.toInt().coerceIn(0, bitmap.width - 1), y.toInt().coerceIn(0, bitmap.height - 1))
                val matches = kotlin.math.abs(Color.green(pixel) - Color.green(color)) < 12 &&
                    kotlin.math.abs(Color.blue(pixel) - Color.blue(color)) < 12
                if (matches) watch.add(label, bitmap)
                matches
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun overlayParams(width: Int, height: Int, left: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        TURN_CAM_OVERLAY_WINDOW_FLAGS, PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; x = left; y = 36 }

    @Test
    fun recreatedActivitiesAndDialogWindowsAreCollectable() {
        val prefs = DefaultCarPrefsRepository(context)
        val original = runBlocking { prefs.preferences.first() }
        val watch = WatchedReferences()
        val previousGear = gearSource.gear
        val previousMirroredGear = context.readSettingsInt(GEAR_KEY)
        val originalLive = detectGate.live
        val originalSource = detectGate.source
        val parkedHandler = Handler(Looper.getMainLooper())
        val parked = object : Runnable {
            override fun run() {
                val now = SystemClock.elapsedRealtime()
                val bytes = ByteArray(20).apply {
                    this[0] = 0x2e
                    this[1] = 0x03
                    this[2] = 0x10
                    this[19] = 0xec.toByte()
                }
                val frame = checkNotNull(com.magicpro97.za002launcher.domain.parseVf3CanFrame(bytes))
                drivingLock.updateDriving(frame, frame, now)
                drivingLock.updateParkedFrame("P", 0, now)
                parkedHandler.postDelayed(this, 150)
            }
        }
        grantLauncherTestPermissions(includeCamera = true)
        try {
            shellForMemoryTest("settings put system $GEAR_KEY 101")
            check(context.readSettingsInt(GEAR_KEY) == 101) { "Parked gear mirror was not set" }
            parkedHandler.post(parked)
            runBlocking {
                prefs.setAdasViewMode(AdasViewMode.AR)
                prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
                prefs.setAdasCameraAngle(CameraViewAngle.ALL_4)
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                repeat(20) { cycle ->
                    detectGate.live = true
                    detectGate.source = AdasSource.CAMERA
                    await("AR viewport mounted", 5_000) { cameraPreviewBridge.arModeActive }
                    lateinit var telemetry: StateFlow<TelemetryState>
                    scenario.onActivity {
                        watch.add("activity-$cycle", it)
                        watch.add("home preview-$cycle", checkNotNull(it.window.decorView.preview()))
                        telemetry = ViewModelProvider(it)[HomeViewModel::class.java].telemetry
                    }
                    await("parked telemetry (cycle $cycle)", 5_000) {
                        telemetry.value.gear == "P" && isParkedForTurnCamera(gearSource, drivingLock)
                    }
                    click(Rail.LAUNCHER_SETTINGS.label)
                    watchWindow("settings-$cycle", watch)
                    click(context.getString(R.string.turn_cam_calibration))
                    val side = if (cycle % 2 == 0) R.string.turn_cam_left else R.string.turn_cam_right
                    click(context.getString(side))
                    await("active calibration trial", 5_000) { cameraPreviewBridge.turnCameraTrial.value != null }
                    watchWindow("calibration-$cycle", watch, expectPreview = true)
                    click(context.getString(R.string.turn_cam_close))
                    await("trial reset (cycle $cycle)", 5_000) { cameraPreviewBridge.turnCameraTrial.value == null }
                    click(context.getString(R.string.action_close))
                    runBlocking {
                        prefs.setAdasViewMode(AdasViewMode.SIMULATION)
                        await("simulation disposed the AR viewport", 5_000) { !cameraPreviewBridge.arModeActive }
                        prefs.setAdasCameraFeedMode(CameraFeedMode.SINGLE_FULL)
                        withTimeout(5_000) {
                            cameraPreviewBridge.quadConfigFlow.first { it.feedMode == CameraFeedMode.SINGLE_FULL }
                        }
                        prefs.setAdasViewMode(AdasViewMode.AR)
                        prefs.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
                        withTimeout(5_000) {
                            cameraPreviewBridge.quadConfigFlow.first { it.feedMode == CameraFeedMode.QUAD_2X2 }
                        }
                    }
                    scenario.recreate()
                }
                scenario.onActivity { watch.add("last activity", it) }
            }
            instrumentation.waitForIdleSync()
            engine.drain()
            assertNull(cameraPreviewBridge.turnCameraTrial.value)
            assertFalse(cameraPreviewBridge.arModeActive)
            watch.assertCleared()
        } finally {
            if (previousMirroredGear == null) {
                shellForMemoryTest("settings delete system $GEAR_KEY")
            } else {
                shellForMemoryTest("settings put system $GEAR_KEY $previousMirroredGear")
            }
            instrumentation.runOnMainSync {
                parkedHandler.removeCallbacks(parked)
                gearSource.gear = previousGear
                gearSource.setMirroredGear(previousMirroredGear?.let(::gearText))
                drivingLock.updateParkedFrame(null, 0, 0)
                detectGate.live = originalLive
                detectGate.source = originalSource
            }
            runBlocking {
                prefs.setAdasViewMode(original.adasViewMode)
                prefs.setAdasCameraFeedMode(original.adasCameraFeedMode)
                prefs.setAdasCameraAngle(original.adasCameraAngle)
            }
        }
    }

    private fun watchWindow(label: String, watch: WatchedReferences, expectPreview: Boolean = false) {
        await("$label attached window", 5_000) {
            var attached = false
            instrumentation.runOnMainSync {
                val windows = WindowInspector.getGlobalWindowViews()
                if (windows.size < 2) return@runOnMainSync
                val decor = windows.last()
                val preview = decor.preview()
                if (expectPreview && preview == null) return@runOnMainSync
                watch.add(label, decor)
                preview?.let { watch.add("$label preview", it) }
                attached = true
            }
            attached
        }
    }

    private fun View.preview(): CameraTargetTextureView? = when (this) {
        is CameraTargetTextureView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).preview() }
        else -> null
    }

    private fun click(label: String) {
        await("click $label", 5_000) {
            val window = instrumentation.uiAutomation.rootInActiveWindow ?: return@await false
            var candidate = window.findLabel(label)
            while (candidate != null) {
                if (candidate.isEnabled && candidate.isClickable &&
                    candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                ) return@await true
                candidate = candidate.parent
            }
            false
        }
        instrumentation.waitForIdleSync()
    }

    private fun AccessibilityNodeInfo.findLabel(label: String): AccessibilityNodeInfo? {
        if (label.equals(text?.toString(), ignoreCase = true) ||
            label.equals(contentDescription?.toString(), ignoreCase = true)
        ) return this
        return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.findLabel(label) }
    }

    @Test
    fun detectorBuffersAndImageReaderWorkerRelease() {
        val watch = WatchedReferences()
        val ownersBefore = ownedThreadIds()
        repeat(20) { exerciseDetector(watch) }
        exerciseImageReader(watch)
        watch.assertCleared()
        assertEquals(ownersBefore, ownedThreadIds())
    }

    private fun exerciseDetector(watch: WatchedReferences) {
        val bitmap = Bitmap.createBitmap(CAPTURE_W, CAPTURE_H, Bitmap.Config.ARGB_8888)
        try {
            FrameDetector(context).use {
                watch.add("detector", it)
                watch.add("detector input", bitmap)
                it.detect(bitmap)
                assertTrue(it.lastTiles > 0)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun exerciseImageReader(watch: WatchedReferences) {
        val owner = HandlerThread("detect-test-reader").apply { start() }
        try {
            ImageReader.newInstance(64, 64, PixelFormat.RGBA_8888, 2).use { reader ->
                watch.add("ImageReader", reader)
                val consumed = CountDownLatch(2)
                reader.setOnImageAvailableListener({ source ->
                    source.acquireNextImage()?.use { image ->
                        if (image.width == 64 && image.height == 64) consumed.countDown()
                    }
                }, Handler(owner.looper))
                repeat(2) {
                    val surface = reader.surface
                    val canvas = surface.lockCanvas(null)
                    try { canvas.drawColor(Color.BLACK) } finally { surface.unlockCanvasAndPost(canvas) }
                }
                assertTrue(consumed.await(5, TimeUnit.SECONDS))
                reader.setOnImageAvailableListener(null, null)
            }
        } finally {
            owner.quitSafely()
            owner.join(5_000)
            assertFalse(owner.isAlive)
        }
    }

    @Test
    fun rapidUsbRestartKeepsTheOldWorkerUntilItsSessionExits() {
        val usb = Vf3UsbCan(context, context.appEntryPoints().usbFrameRouter())
        val workerField = Vf3UsbCan::class.java.getDeclaredField("worker").apply { isAccessible = true }
        val receiverField = Vf3UsbCan::class.java.getDeclaredField("receiverRegistered").apply { isAccessible = true }
        var owner: Thread? = null
        try {
            usb.start()
            owner = workerField.get(usb) as Thread
            await("USB worker backoff", 5_000) { owner.state == Thread.State.TIMED_WAITING }
            synchronized(usb) {
                usb.stop()
                usb.start()
                assertSame("start must not replace a live worker", owner, workerField.get(usb))
                assertEquals(true, receiverField.get(usb))
            }
            await("restarted USB worker backoff", 5_000) { owner.state == Thread.State.TIMED_WAITING }
        } finally {
            usb.stop()
            owner?.join(5_000)
        }
        assertFalse(owner?.isAlive ?: true)
        assertNull(workerField.get(usb))
        assertEquals(false, receiverField.get(usb))
    }

    private fun ownedThreadIds() = Thread.getAllStackTraces().keys
        .filter { it.name == "detect" || it.name == "vf3-usb-can" || it.name.startsWith("detect-test") }
        .map { it.id }.toSet()

    @Test
    fun weakReferenceGateRejectsRetainedBitmap() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val watch = WatchedReferences()
        watch.add("deliberately retained bitmap", bitmap)
        try {
            val error = assertThrows(AssertionError::class.java) { watch.assertCleared(timeoutMs = 300) }
            assertTrue(error.message.orEmpty().contains("deliberately retained bitmap"))
            log("Negative sensitivity gate threw: ${error.message}")
        } finally {
            bitmap.recycle()
            Reference.reachabilityFence(bitmap)
        }
    }

    private fun await(label: String, timeoutMs: Long, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        do {
            if (ready()) return
            SystemClock.sleep(20)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Timed out awaiting $label")
    }

    private fun assertDelta(start: MemoryCheckpoint, end: MemoryCheckpoint, metric: MemoryMetric, limit: Long) {
        val delta = end[metric] - start[metric]
        log("$metric warm=${start[metric]} KiB final=${end[metric]} KiB delta=$delta KiB")
        assertTrue("$metric grew by $delta KiB (limit $limit)", delta <= limit)
    }
}

private fun shellForMemoryTest(command: String): String {
    val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
}

internal fun grantLauncherTestPermissions(includeCamera: Boolean = false) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val app = instrumentation.targetContext.packageName
    val permissions = mutableListOf(
        "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.POST_NOTIFICATIONS",
    )
    if (includeCamera) permissions.add("android.permission.CAMERA")
    for (permission in permissions) shellForMemoryTest("pm grant $app $permission")
}

internal fun log(message: String) {
    android.util.Log.i("MemoryLeakTest", message)
}

private class WatchedReferences {
    private val queue = ReferenceQueue<Any>()
    private val pending = mutableMapOf<WeakReference<Any>, String>()

    fun add(label: String, value: Any) {
        pending[WeakReference(value, queue)] = label
    }

    fun assertCleared(timeoutMs: Long = 10_000) {
        val count = pending.size
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (pending.isNotEmpty() && SystemClock.elapsedRealtime() < until) {
            Runtime.getRuntime().gc()
            queue.remove(50)?.let { pending.remove(it) }
            while (true) pending.remove(queue.poll() ?: break)
        }
        if (pending.isNotEmpty()) throw AssertionError("Retained ${pending.size}/$count: ${pending.values}")
        log("ReferenceQueue cleared $count/$count")
    }
}
