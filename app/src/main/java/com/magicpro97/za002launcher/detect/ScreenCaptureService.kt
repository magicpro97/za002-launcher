package com.magicpro97.za002launcher.detect

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.View
import com.magicpro97.za002launcher.AppLog
import com.magicpro97.za002launcher.CAN_SPEED_KEY
import com.magicpro97.za002launcher.CAN_SPEED_SHOW_KEY
import com.magicpro97.za002launcher.readSettingsInt
import com.magicpro97.za002launcher.resolveCanSpeed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/** Mirror is the screen at 1/5 scale; the detector stretches it to the model's own 320x320. */
const val CAPTURE_W = 320
const val CAPTURE_H = 144

/** One heartbeat line every this many ms: proves the model runs on real frames, not on a blank bus. */
const val DETECT_HEARTBEAT_MS = 10_000L

/** The far tile runs on every Nth analysed frame; the near tile always runs. Default every 2nd. */
const val FAR_STEP = 2

/**
 * Frame pacing from the last frame's measured cost: the near tile always runs, the far tile every
 * [FAR_STEP]th frame, and the next frame waits the cost the last one took plus 50 ms of headroom,
 * clamped to 120..400 ms so a slow frame cannot starve the pane and a fast one cannot spin the CPU.
 * Measured costs live in DetectLatencyTest; the clamp is asserted in DetectPacerTest.
 */
class DetectPacer {

    /** Gap before the next frame, from the last frame's cost; the 120 ms floor until one is measured. */
    var intervalMs = detectIntervalMs(0)
        private set

    /** Feed one analysed frame's cost; the next frame is paced from it. */
    fun onFrame(ms: Long) {
        intervalMs = detectIntervalMs(ms)
    }

    /** The far tile runs on this frame number (0, FAR_STEP, 2 * FAR_STEP, ...). */
    fun includeFar(frame: Long): Boolean = frame % FAR_STEP == 0L
}

/** Next wait between frames: the last frame's cost plus 50 ms headroom, clamped to 120..400 ms. */
fun detectIntervalMs(detectMs: Long): Long = (detectMs + 50L).coerceIn(120L, 400L)

/**
 * Set by [com.magicpro97.za002launcher.MainActivity]: true while the launcher window is the visible
 * one. Its centre pane draws a still VF3, and a detector pointed at that drawing answers "Xe 4 bánh
 * ~5 m" forever - the bug the owner reported from the car.
 *
 * [appPane] is the freeform window an app opened in (screen px), set when that window took focus and
 * cleared when the launcher gets it back. The service reads it as "a real app is on screen": with a
 * rect it captures and masks everything outside that rect, without one it skips as before.
 */
object LauncherWindow {
    @Volatile var visible = false

    /** The app window on top of this launcher, screen px; null when no real app window is up. */
    @Volatile var appPane: Rect? = null
}

/**
 * One analysed frame. The launcher's top-down map reads [tracks] and [lane]; ghosts, trails and
 * lane are drawn on the camera overlay. When captured from an app pane, [sourceRect] holds the
 * screen-px bounds that [bitmap] was cropped from.
 */
data class Frame(
    val bitmap: Bitmap,
    val tracks: List<Track>,
    val ghosts: List<Ghost>,
    val lane: LaneFit?,
    val detectMs: Long,
    /** The far tile's band, metres: the map's depth scale, so it is the one the boxes came from. */
    val rangeM: Float = 55f,
    /** Screen-px bounds [bitmap] was cropped from when capturing a pane; null for full-screen. */
    val sourceRect: Rect? = null,
    /** Monotonic clock (`SystemClock.elapsedRealtime()`) when this frame was produced. */
    val capturedAtMs: Long = 0L,
) {
    val warnings: List<Warning> get() = tracks.map { it.warning }
    val scene: Scene get() = Scene(tracks, ghosts)
}

/**
 * Newest detected frame, backed by a thread-safe [StateFlow] so updates emitted from the detect
 * [HandlerThread] reliably recompose Compose UI and invalidate the overlay window.
 */
object DetectionBus {
    private val _frames = MutableStateFlow<Frame?>(null)
    val frames: StateFlow<Frame?> = _frames.asStateFlow()

    var latest: Frame?
        get() = _frames.value
        set(value) {
            _frames.value = value
        }
}

/**
 * Takes screen frames with MediaProjection so the stock 360 view (whatever app draws it) is captured
 * without touching the camera. One Allow tap grants the session; it then lives for the whole process,
 * because the launcher is paused exactly when the 360 view is on screen - stopping on pause was why
 * the car never saw a single detection.
 */
class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.magicpro97.za002launcher.detect.START"
        const val ACTION_STOP = "com.magicpro97.za002launcher.detect.STOP"
        const val EXTRA_RESULT = "result"
        const val EXTRA_CODE = "code"

        /** Why the launcher stopped the session, echoed into `cap stopped why=`. */
        const val EXTRA_WHY = "why"

        /** Who asked for the session (test, proof, resume), echoed into `cap start trigger=`. */
        const val EXTRA_TRIGGER = "trigger"
        private const val CHANNEL = "detect"
        private const val NOTIF_ID = 42
        private const val TAG = "Detect"

        /** Skip reasons, echoed into `detect skip=`. */
        private const val WHY_LAUNCHER = "launcher-visible"
        private const val WHY_STATIC = "static"

        /**
         * Keep the most recent live detection visible briefly when the user returns to the bare
         * launcher before expiring it, instead of flash-deleting detections on the first skip.
         */
        private const val STALE_HOLD_MS = 2_500L
    }

    /** The one process-wide probe log, so cap/detect lines land beside the launcher's lines once. */
    private val appLog by lazy { AppLog.shared(this) }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var detector: FrameDetector? = null
    private var thread: HandlerThread? = null
    private lateinit var handler: Handler

    private val tracker = Tracker()
    private val lanes = LaneStabilizer()

    /** Heartbeat counters: model runs, decision skips, boxes and ids on the last run, lane state. */
    private var frames = 0
    private var skipped = 0
    private var lastObjs = 0
    private var laneShown = false
    private var stopLogged = false
    private var overlay: View? = null

    /** Per-frame work and the frame gap, both read from the last frame's measured cost. */
    private val pacer = DetectPacer()

    /** Last warn level logged per track id, so a steady object logs once, not 3x a second. */
    private val warned = HashMap<Int, WarnLevel>()
    private var lastLaneOffset = Float.NaN

    /** One-second average speed folded into a legal band; 55 m until the car reports a speed. */
    private val speedBand = SpeedBand()
    private var loggedBandM = Float.NaN

    /** `range speed=64 band=55 crop=262 zoom=1.14`, once per band change (and never per frame). */
    private fun logRange(speedKmh: Float?, crop: FarCrop) {
        if (crop.distanceM == loggedBandM) return
        loggedBandM = crop.distanceM
        if (speedKmh == null) {
            log("range speed=none band=${crop.distanceM.toInt()}")
        } else {
            log(
                "range speed=${speedKmh.toInt()} band=${crop.distanceM.toInt()} crop=${crop.widthPx} " +
                    "zoom=${"%.2f".format(crop.scale)}",
            )
        }
        if (crop.clamped) log("range clamped=140")
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            log(
                "detect frames=$frames skipped=$skipped objs=$lastObjs ids=${tracker.issuedIds} " +
                    "lane=${if (laneShown) "ok" else "off"} calib=none",
            )
            if (overlay != null) {
                log("ovl draw objs=$lastObjs lane=${if (laneShown) "ok" else "off"}")
            }
            handler.postDelayed(this, DETECT_HEARTBEAT_MS)
        }
    }

    /** 3 fps cap, and the luma hash of the last analysed frame to skip a frozen picture. */
    private var lastDetectMs = 0L
    private var lastSignature = 0L
    private var skipWhy: String? = null
    private var gray = IntArray(0)

    /** Last `detect mask ...` line, so a steady pane logs its shape once, not 3x a second. */
    private var lastMaskLine: String? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("detect").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val trigger = intent?.getStringExtra(EXTRA_TRIGGER) ?: "unknown"
        if (intent?.action == ACTION_STOP) {
            log("cap stopped why=${intent.getStringExtra(EXTRA_WHY) ?: "stop requested"} trigger=$trigger")
            stopLogged = true
            DetectGate.live = false
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(
            NOTIF_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT)
        }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        log("cap action=${intent?.action ?: "none"} trigger=$trigger data=${data != null} code=$code")
        if (data == null || !start(code, data, trigger)) {
            if (virtualDisplay == null) {
                DetectGate.live = false
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun start(resultCode: Int, data: Intent, trigger: String): Boolean {
        if (virtualDisplay != null) {
            log("cap start ignored trigger=$trigger already live")
            return true
        }
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return false
        val mediaProjection = runCatching { manager.getMediaProjection(resultCode, data) }
            .onFailure { log("cap projection err=${it.javaClass.name}: ${it.message}") }
            .getOrNull() ?: return false
        projection = mediaProjection
        mediaProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = stopSelf()
        }, handler)

        val reader = ImageReader.newInstance(CAPTURE_W, CAPTURE_H, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "za002-detect",
            CAPTURE_W,
            CAPTURE_H,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler,
        )
        detector = FrameDetector(applicationContext)
        reader.setOnImageAvailableListener({ r -> onFrame(r) }, handler)
        val metrics = resources.displayMetrics
        log("cap started display=${metrics.widthPixels}x${metrics.heightPixels} detect max=50m model=ssd300 trigger=$trigger")
        DetectGate.live = true
        overlay = OverlayWindow.add(this, ::log, trigger = trigger)
        handler.postDelayed(heartbeat, DETECT_HEARTBEAT_MS)
        return true
    }

    private fun logWarnings(scene: Scene, lane: LaneFit?) {
        for (t in scene.tracks) {
            val w = t.warning
            if (warned[t.id] == w.level) continue
            warned[t.id] = w.level
            when {
                w.blind -> log("warn bs dist=${w.distanceM.roundToInt()}")
                w.ttcS != null -> log(
                    "warn fc dist=${w.distanceM.roundToInt()} ttc=${"%.1f".format(w.ttcS)}",
                )
            }
        }
        lane?.let { fit ->
            val off = "%.2f".format(fit.offset)
            if (lastLaneOffset.isNaN() || abs(fit.offset - lastLaneOffset) > 0.05f) {
                lastLaneOffset = fit.offset
                log("warn lane off=$off")
            }
        }
    }

    private fun onFrame(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            // Frame gap from the last frame's cost: the reader itself fires at screen rate.
            if (now - lastDetectMs < pacer.intervalMs) return
            // A real app window on screen is the only frame worth reading; the launcher alone is not.
            val pane = LauncherWindow.appPane
            if (LauncherWindow.visible && pane == null) {
                skipped++
                if (skipWhy != WHY_LAUNCHER) {
                    skipWhy = WHY_LAUNCHER
                    log("detect skip=$WHY_LAUNCHER")
                }
                // Let recent detections expire naturally instead of flash-wiping on launcher focus.
                val prev = DetectionBus.latest
                if (prev != null && prev.capturedAtMs > 0L && now - prev.capturedAtMs > STALE_HOLD_MS) {
                    DetectionBus.latest = null
                    overlay?.post { overlay?.invalidate() }
                }
                return
            }
            val rawBitmap = image.toBitmap()
            // Crop directly to the app pane so ROIs and map projection centre on the camera view,
            // not on black-masked launcher chrome.
            val (bitmap, sourceRect) = if (pane != null) {
                preparePaneBitmap(pane, rawBitmap)
            } else {
                rawBitmap to null
            }
            val luma = luma(bitmap)
            val signature = signature(luma, bitmap.width, bitmap.height)
            if (signature == lastSignature) {
                skipped++
                if (skipWhy != WHY_STATIC) {
                    skipWhy = WHY_STATIC
                    log("detect skip=$WHY_STATIC")
                }
                return
            }
            lastSignature = signature
            lastDetectMs = now
            skipWhy = null

            val started = SystemClock.elapsedRealtime()
            // Ignore AutoCan's VF3 static car_speed_value=0 when car_speed_show=0.
            val speedKmh = resolveCanSpeed(
                readSettingsInt(CAN_SPEED_KEY),
                readSettingsInt(CAN_SPEED_SHOW_KEY),
            )?.toFloat()
            val bandM = speedBand.update(speedKmh, now)
            val crop = farCropForBand(bandM)
            val warnings = detector?.detect(
                bitmap,
                crop = crop,
                includeFar = pacer.includeFar(frames.toLong()),
            ).orEmpty()
            val scene = tracker.update(warnings, now, bitmap.width.toFloat())
            val lane = lanes.update(findLane(luma, bitmap.width, bitmap.height))
            val detectMs = SystemClock.elapsedRealtime() - started
            pacer.onFrame(detectMs)
            // tiles=2 means this frame also ran the far tile, 1 means near only; far=N is the step.
            log("detect ms=$detectMs tiles=${detector?.lastTiles ?: 0} far=$FAR_STEP")
            logRange(speedKmh, crop)
            DetectionBus.latest = Frame(
                bitmap = bitmap,
                tracks = scene.tracks,
                ghosts = scene.ghosts,
                lane = lane,
                detectMs = detectMs,
                rangeM = crop.distanceM,
                sourceRect = sourceRect,
                capturedAtMs = now,
            )
            logWarnings(scene, lane)
            frames++
            lastObjs = scene.tracks.size
            laneShown = lane != null
            // The overlay lives in the window manager, so it has to be told a frame is ready.
            overlay?.post { overlay?.invalidate() }
        } catch (e: IllegalStateException) {
            // Image too long in flight / closed under us: drop this frame, the next one is 333 ms away.
            Log.w(TAG, "frame dropped: ${e.message}")
        } finally {
            image.close()
        }
    }

    private fun Image.toBitmap(): Bitmap {
        val plane = planes[0]
        val rowStridePx = plane.rowStride / plane.pixelStride
        if (rowStridePx == width) {
            // Mutable: the launcher mask and any later paint draw straight into these pixels.
            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            out.copyPixelsFromBuffer(plane.buffer)
            return out
        }
        // Row padding: the buffer's rows are wider than the mirror, so it is cropped by a draw.
        val padded = Bitmap.createBitmap(rowStridePx, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(padded, 0f, 0f, null)
        padded.recycle()
        return out
    }

    /**
     * Crops the mirror bitmap strictly to the active app [pane] so the detector's ROIs and the
     * launcher map's lateral centre match the camera pane itself. Falls back to black-band masking
     * if the pane maps below [MIN_PANE_CROP_PX].
     */
    private fun preparePaneBitmap(pane: Rect, bitmap: Bitmap): Pair<Bitmap, Rect?> {
        val metrics = resources.displayMetrics
        val crop = paneCropBounds(
            intArrayOf(pane.left, pane.top, pane.right, pane.bottom),
            metrics.widthPixels, metrics.heightPixels, bitmap.width, bitmap.height,
        )
        if (crop != null) {
            val cropped = Bitmap.createBitmap(bitmap, crop[0], crop[1], crop[2], crop[3])
            bitmap.recycle()
            val line = "detect crop pane=${pane.left},${pane.top},${pane.right},${pane.bottom} " +
                "box=${crop[0]},${crop[1]},${crop[2]}x${crop[3]}"
            if (line != lastMaskLine) {
                lastMaskLine = line
                log(line)
            }
            return cropped to Rect(pane)
        }
        maskLauncher(pane, bitmap)
        return bitmap to null
    }

    /**
     * Paint the launcher's own pixels black, so only the app pane under the mirror reaches the model.
     * The bands come from [launcherMaskBands] (screen px in, mirror px out); one line per rect says
     * which shape was analysed, so the probe shows a masked frame from a skipped one at a glance.
     */
    private fun maskLauncher(pane: Rect, bitmap: Bitmap) {
        val metrics = resources.displayMetrics
        val bands = launcherMaskBands(
            intArrayOf(pane.left, pane.top, pane.right, pane.bottom),
            metrics.widthPixels, metrics.heightPixels, bitmap.width, bitmap.height,
        )
        val canvas = Canvas(bitmap)
        val black = Paint().apply { color = Color.BLACK }
        var i = 0
        while (i < bands.size) {
            canvas.drawRect(
                bands[i].toFloat(), bands[i + 1].toFloat(),
                bands[i + 2].toFloat(), bands[i + 3].toFloat(), black,
            )
            i += 4
        }
        val shapes = (bands.indices step 4).joinToString(" ") { j ->
            "${bands[j]},${bands[j + 1]},${bands[j + 2]},${bands[j + 3]}"
        }
        val line = "detect mask pane=${pane.left},${pane.top},${pane.right},${pane.bottom} " +
            "bands=$shapes"
        if (line != lastMaskLine) {
            lastMaskLine = line
            log(line)
        }
    }

    /** 8-bit luma in the reused buffer: lane detection and the frozen-frame hash share one pass. */
    private fun luma(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        if (gray.size != w * h) gray = IntArray(w * h)
        bitmap.getPixels(gray, 0, w, 0, 0, w, h)
        for (i in gray.indices) {
            val c = gray[i]
            gray[i] = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return gray
    }

    /** 16x8 sampled luma, quantised to 32 levels: skips frozen frames without dropping subtle motion. */
    private fun signature(luma: IntArray, w: Int, h: Int): Long {
        if (w <= 0 || h <= 0) return 0L
        var hash = 7L
        for (gy in 0 until 8) {
            val y = gy * (h - 1) / 7
            for (gx in 0 until 16) {
                val x = gx * (w - 1) / 15
                hash = hash * 31 + luma[y * w + x] / 8
            }
        }
        return hash
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Cảnh báo", NotificationManager.IMPORTANCE_LOW),
            )
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Đang nhận diện")
            .setContentText("Camera 360 → người / xe 2 bánh / xe 4 bánh")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(heartbeat)
        overlay?.let { view ->
            OverlayWindow.remove(this, view, ::log, "stop")
            overlay = null
        }
        // A session the system ended (consent revoked, projection stopped) still gets its line.
        if (!stopLogged) log("cap stopped why=projection ended")
        stopLogged = true
        DetectGate.live = false
        val reader = imageReader
        val vd = virtualDisplay
        val proj = projection
        val det = detector
        imageReader = null
        virtualDisplay = null
        projection = null
        detector = null
        reader?.setOnImageAvailableListener(null, null)
        // Release reader/virtualDisplay/TFLite on the detect HandlerThread so an in-flight onFrame()
        // finishes before square.recycle() and native Interpreter.close() run.
        val done = java.util.concurrent.CountDownLatch(1)
        val posted = handler.post {
            try {
                try { reader?.close() } catch (_: Throwable) {}
                try { vd?.release() } catch (_: Throwable) {}
                try { proj?.stop() } catch (_: Throwable) {}
                try { det?.close() } catch (_: Throwable) {}
            } finally {
                done.countDown()
            }
        }
        if (posted) {
            try { done.await(1_000L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
        } else {
            try { reader?.close() } catch (_: Throwable) {}
            try { vd?.release() } catch (_: Throwable) {}
            try { proj?.stop() } catch (_: Throwable) {}
            try { det?.close() } catch (_: Throwable) {}
        }
        thread?.quitSafely()
        DetectionBus.latest = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** One probe line into the same file log the launcher writes; logcat gets it too. */
    private fun log(text: String) {
        Log.i(TAG, text)
        appLog.writeProbe(text)
    }
}
