package com.magicpro97.za002launcher.detect

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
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
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.magicpro97.za002launcher.AppLog
import com.magicpro97.za002launcher.CAN_SPEED_KEY
import com.magicpro97.za002launcher.CAN_SPEED_SHOW_KEY
import com.magicpro97.za002launcher.LiveCanBus
import com.magicpro97.za002launcher.data.readPersistedAdasEnabled
import com.magicpro97.za002launcher.data.readPersistedQuadCameraPrefs
import com.magicpro97.za002launcher.readSettingsInt
import com.magicpro97.za002launcher.resolveCanSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
 * [FAR_STEP]th frame, and the next frame waits the cost the last one took plus 25 ms of headroom,
 * clamped to 100..280 ms so simulation updates stay responsive while protecting UIS8581A thermals.
 * Measured costs live in DetectLatencyTest; the clamp is asserted in DetectPacerTest.
 */
class DetectPacer {

    /** Gap before the next frame, from the last frame's cost; the 100 ms floor until one is measured. */
    var intervalMs = detectIntervalMs(0)
        private set

    /** Feed one analysed frame's cost; the next frame is paced from it. */
    fun onFrame(ms: Long) {
        intervalMs = detectIntervalMs(ms)
    }

    /** The far tile runs on this frame number (0, FAR_STEP, 2 * FAR_STEP, ...). */
    fun includeFar(frame: Long): Boolean = frame % FAR_STEP == 0L
}

/** Next wait between frames: the last frame's cost plus 25 ms headroom, clamped to 100..280 ms. */
fun detectIntervalMs(detectMs: Long): Long = (detectMs + 25L).coerceIn(100L, 280L)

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
    val bitmap: Bitmap?,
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
    /** Logical analysis frame dimensions (available even when [bitmap] is null under hw preview). */
    val frameWidth: Int = bitmap?.width ?: CAMERA_DETECT_W,
    val frameHeight: Int = bitmap?.height ?: CAMERA_DETECT_H,
    /** Raw detection count after NMS but before isValidBox filter (see FrameDetector.lastRawCount). */
    val rawBoxCount: Int = 0,
    /** Number of boxes rejected by isValidBox filter in this frame. */
    val filteredBoxCount: Int = 0,
    /** Largest box-to-frame area fraction among raw NMS detections (0..1). */
    val maxBoxAreaFrac: Float = 0f,
    /** Top raw detection score after NMS (0..1). */
    val topScore: Float = 0f,
    /** Pre-sorted top-4 highest-risk tracks for zero-allocation AR HUD rendering. */
    val arTracks: List<Track> = tracks
        .sortedWith(compareByDescending<Track> { it.warning.level.ordinal }.thenBy { it.warning.distanceM })
        .take(4),
    /** Pre-computed 4-way Surround ADAS snapshot (0 sorting/allocations on Compose UI thread). */
    val surround: SurroundSnapshot = SurroundSnapshot(),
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
        const val ACTION_START_CAMERA = "com.magicpro97.za002launcher.detect.START_CAMERA"
        const val ACTION_START_CAMERA_PREVIEW_ONLY = "com.magicpro97.za002launcher.detect.START_CAMERA_PREVIEW_ONLY"
        const val ACTION_RELEASE_PREVIEW_ONLY = "com.magicpro97.za002launcher.detect.RELEASE_PREVIEW_ONLY"
        const val ACTION_YIELD_FOR_STOCK_360 = "com.magicpro97.za002launcher.detect.YIELD_FOR_STOCK_360"
        const val ACTION_RETRY_CAMERA = "com.magicpro97.za002launcher.detect.RETRY_CAMERA"
        const val ACTION_STOP = "com.magicpro97.za002launcher.detect.STOP"
        const val EXTRA_RESULT = "result"
        const val EXTRA_CODE = "code"

        /** Why the launcher stopped the session, echoed into `cap stopped why=`. */
        const val EXTRA_WHY = "why"

        /** Who asked for the session (test, proof, resume), echoed into `cap start trigger=`. */
        const val EXTRA_TRIGGER = "trigger"
        private const val CHANNEL = "detect_quiet"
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
        private const val CAMERA_RETRY_MIN_MS = 3_000L
        private const val CAMERA_RETRY_MAX_MS = 15_000L
        private const val IDLE_ZERO_SPEED_DELAY_MS = 5_000L
        private const val IDLE_ZERO_SPEED_INTERVAL_MS = 1_200L
        private const val MAX_WARNED_IDS = 256
        private const val FAR_TILE_PX = 300
        private const val HIGH_RES_QUAD_MIN_W = 640
        private const val HIGH_RES_QUAD_MIN_H = 360
        private const val SIDE_CAM_INTERVAL_MS = 60L
        private const val FULL_360_MAIN_INTERVAL_MS = 60L
    }

    /** The one process-wide probe log, so cap/detect lines land beside the launcher's lines once. */
    private val appLog by lazy { AppLog.shared(this) }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var surfaceChangeCallback: (() -> Unit)? = null
    private var cameraMode = false
    @Volatile private var previewOnlyMode = false
    @Volatile private var cameraOpening = false
    private var dualSurfaceRejectedByHal = false
    // @Volatile so the main-thread reverse fast-path can read and close them without data races.
    @Volatile private var cameraDevice: CameraDevice? = null
    private var cameraOpenGeneration = 0
    @Volatile private var cameraSession: CameraCaptureSession? = null
    private var sessionPreviewSurface: android.view.Surface? = null
    private var activeYuvSizes: List<Pair<Int, Int>> = emptyList()
    private var sessionGen: Long = 0L
    private var cameraRetryMs = CAMERA_RETRY_MIN_MS
    private var cameraDestroying = false
    private var lastParkedPreviewMs = 0L
    private var camBitmaps: Array<Bitmap>? = null
    private var camBitmapToggle = 0
    private var camArgb = IntArray(0)
    private var fallbackPreviewBitmaps: Array<Bitmap>? = null
    private var fallbackPreviewToggle = 0
    private var fallbackPreviewArgb = IntArray(0)
    private var fallbackPreviewLuma = IntArray(0)
    private var lastAnalysisMap: CameraMap? = null
    private var lastAnalysisFeed: CameraFeedMode? = null
    private var lastFallbackViewMapping: CameraMapping? = null
    private var quadTileArgb = IntArray(0)
    private var quadPreviewBuffers: Array<QuadPreviewSet>? = null
    private var quadPreviewToggle = 0
    private var quadPreviewSeq = 0L
    private var lastQuadPreviewMs = 0L
    private var sideCamArgb = IntArray(0)
    private var sideCamBitmaps: Array<Bitmap>? = null
    private var sideCamToggle = 0
    private var sideCamSeq = 0L
    private var lastSideCamMs = 0L
    private var lastSideCamConfig: QuadCameraConfig? = null
    private var lastTurnCameraCrop: CameraMapping? = null
    private var full360Argb = IntArray(0)
    private var full360Bitmaps: Array<Bitmap>? = null
    private var full360Toggle = 0
    private var full360Seq = 0L
    private var lastFull360Ms = 0L
    private var farTileBitmap: Bitmap? = null
    private var farTileArgb = IntArray(0)

    private class QuadPreviewSet(
        val front: Bitmap,
        val rear: Bitmap,
        val left: Bitmap,
        val right: Bitmap,
    ) {
        fun recycleAll() {
            try { front.recycle() } catch (_: Throwable) {}
            try { rear.recycle() } catch (_: Throwable) {}
            try { left.recycle() } catch (_: Throwable) {}
            try { right.recycle() } catch (_: Throwable) {}
        }
    }
    private var detector: FrameDetector? = null
    private var thread: HandlerThread? = null
    private lateinit var handler: Handler

    private val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
    private val leftTracker = Tracker(
        holdMs = SURROUND_HOLD_MS,
        minHits = SURROUND_MIN_HITS,
        minConfidence = SURROUND_MIN_CONF,
    )
    private val rightTracker = Tracker(
        holdMs = SURROUND_HOLD_MS,
        minHits = SURROUND_MIN_HITS,
        minConfidence = SURROUND_MIN_CONF,
    )
    private val rearTracker = Tracker(
        holdMs = SURROUND_HOLD_MS,
        minHits = SURROUND_MIN_HITS,
        minConfidence = SURROUND_MIN_CONF,
    )
    private val surroundScheduler = SurroundAdasScheduler()
    private val lanes = LaneStabilizer()
    private val sideSignatures = LongArray(4)
    private val sideUpdatedMs = LongArray(4)
    private var lastFrontScene = Scene(emptyList(), emptyList())
    private var lastLeftTracks: List<Track> = emptyList()
    private var lastRightTracks: List<Track> = emptyList()
    private var lastRearTracks: List<Track> = emptyList()
    private var lastFrontLane: LaneFit? = null
    private var lastFrontRangeM: Float = 55f
    private var frontFrames: Long = 0L
    private var lastSurroundActive = false
    private var lastSignalBits = 0

    /** Heartbeat counters: model runs, decision skips, latency stats, boxes and ids, lane state. */
    private var frames = 0
    private var skipped = 0
    private var lastObjs = 0
    private var laneShown = false
    private var stopLogged = false
    private var msSum = 0L
    private var msCount = 0
    private var msMax = 0L
    private var lastTiles = 0
    private var lastSrc = "cam"
    private var zeroSpeedSinceMs = 0L
    @Volatile private var screenOff = false
    private var screenReceiverRegistered = false
    private var overlay: View? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOff = true
                    if (cameraMode && cameraDevice != null) {
                        handler.post {
                            log("cam yield reason=screen-off")
                            closeCameraPipeline()
                            DetectGate.source = AdasSource.CAMERA_YIELDED
                            DetectionBus.latest = null
                        }
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOff = false
                    if (cameraMode && !cameraDestroying && cameraDevice == null) {
                        handler.removeCallbacks(cameraRetryRunnable)
                        handler.postDelayed(cameraRetryRunnable, 800L)
                    }
                }
            }
        }
    }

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
            val avg = if (msCount > 0) msSum / msCount else 0L
            val surr = CameraPreviewBridge.quadConfig.let {
                it.surroundEnabled && it.feedMode == CameraFeedMode.QUAD_2X2
            }
            log(
                "detect frames=$frames skipped=$skipped objs=$lastObjs ids=${tracker.issuedIds} " +
                    "lane=${if (laneShown) "ok" else "off"} avgMs=$avg maxMs=$msMax tiles=$lastTiles " +
                    "src=$lastSrc surr=${if (surr) "4way" else "front"}",
            )
            msSum = 0L
            msCount = 0
            msMax = 0L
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
        val callback = {
            handler.post { reconfigurePreviewIfNeeded() }
            Unit
        }
        surfaceChangeCallback = callback
        CameraPreviewBridge.onSurfaceChanged = callback
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenReceiverRegistered = true
        // ponytail: single-entry-point for all Camera2 release callers (turn signal, 360, R, pause).
        CameraPreviewBridge.yieldCamera2 = ::yieldCamera2Impl
        serviceScope.launch {
            LiveCanBus.reverseChanges.collect { reversing ->
                if (!reversing) {
                    // Reverse ended: resume camera pipeline if it was interrupted.
                    handler.post { reconcileReverse() }
                }
                // No yield on reverse — camera stays alive so our fullscreen 360 (REAR) keeps frames.
            }
        }
    }

    private fun startCameraForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            // API 29 (Android 10 ZA002) has no FOREGROUND_SERVICE_TYPE_CAMERA constant.
            startForeground(NOTIF_ID, notification())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android LMK restart of a START_STICKY service passes intent == null: restore Camera2 ADAS
        // ONLY if the persisted DataStore toggle is still enabled and CAMERA permission is granted.
        if (intent == null) {
            startCameraForeground()
            serviceScope.launch {
                val enabled = applicationContext.readPersistedAdasEnabled()
                DetectGate.enabled = enabled
                val quadPrefs = applicationContext.readPersistedQuadCameraPrefs()
                CameraPreviewBridge.updateUserConfig(
                    feedMode = quadPrefs.feedMode,
                    viewAngle = quadPrefs.viewAngle,
                    surroundEnabled = quadPrefs.surroundEnabled,
                    cameraMap = quadPrefs.cameraMap,
                )
                val hasCam = ContextCompat.checkSelfPermission(
                    this@ScreenCaptureService,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                if (enabled && hasCam && !cameraDestroying) {
                    log("cam sticky-restart restoring enabled=true")
                    if (!startCamera("sticky-restart")) {
                        DetectGate.live = false
                        stopSelf()
                    }
                } else {
                    log("cam sticky-restart skipped enabled=$enabled camPerm=$hasCam")
                    stopLogged = true
                    DetectGate.live = false
                    stopSelf()
                }
            }
            return START_STICKY
        }
        val trigger = intent.getStringExtra(EXTRA_TRIGGER) ?: "unknown"
        if (intent.action == ACTION_STOP) {
            log("cap stopped why=${intent.getStringExtra(EXTRA_WHY) ?: "stop requested"} trigger=$trigger")
            stopLogged = true
            previewOnlyMode = false
            DetectGate.live = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_YIELD_FOR_STOCK_360) {
            log("cam yield reason=stock-360 trigger=$trigger")
            val hadCamera = cameraDevice != null || cameraSession != null
            yieldCamera2Impl("stock-360")
            if (!hadCamera) {
                // Camera wasn't open: notify the 360 launcher immediately (no onClosed to wait for).
                handler.post { CameraPreviewBridge.notifyCameraReleasedForStock360() }
            }
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_RELEASE_PREVIEW_ONLY) {
            if (!DetectGate.enabled && previewOnlyMode) {
                log("cam release preview-only trigger=$trigger")
                stopLogged = true
                previewOnlyMode = false
                DetectGate.live = false
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_START_CAMERA_PREVIEW_ONLY) {
            startCameraForeground()
            log("cap action=${intent.action} trigger=$trigger")
            if (!startCamera(trigger, forceRetry = false, previewOnly = true)) {
                previewOnlyMode = false
                if (!DetectGate.enabled) {
                    DetectGate.live = false
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_START_CAMERA || intent.action == ACTION_RETRY_CAMERA) {
            startCameraForeground()
            log("cap action=${intent.action} trigger=$trigger")
            val forceRetry = intent.action == ACTION_RETRY_CAMERA
            if (!startCamera(trigger, forceRetry = forceRetry, previewOnly = false)) {
                DetectGate.live = false
                stopSelf()
                return START_NOT_STICKY
            }
            return START_STICKY
        }
        startForeground(
            NOTIF_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT)
        }
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        log("cap action=${intent.action ?: "none"} trigger=$trigger data=${data != null} code=$code")
        if (data == null || !start(code, data, trigger)) {
            if (virtualDisplay == null && projection == null) {
                DetectGate.live = false
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private val cameraRetryRunnable = Runnable {
        if (!cameraDestroying && cameraMode && cameraDevice == null) {
            openCameraOnDetectThread("retry")
        }
    }

    private fun reconcileReverse() {
        if (cameraDestroying) return
        // Yield side: yieldCamera2Impl("reverse") already ran on the main thread before this post.
        // Restore side: re-open camera when reverse clears and camera was yielded.
        if (!LiveCanBus.reversing && cameraMode && !screenOff && cameraDevice == null && !cameraOpening &&
            DetectGate.source == AdasSource.CAMERA_YIELDED
        ) {
            handler.removeCallbacks(cameraRetryRunnable)
            handler.postDelayed(cameraRetryRunnable, 2_000L)
        }
    }

    /**
     * Closes Camera2 session and device atomically on the calling thread.
     * Thread-safe: [CameraDevice.close] and [CameraCaptureSession.close] are thread-safe per Camera2 API.
     * Posts [completeCameraYield] to the HandlerThread for the full reference-nulling cleanup.
     * Called by: launcher pause (turn signal / 360 / audio EQ / any OEM app taking foreground),
     * reverse gear via [LiveCanBus.reverseChanges], and [ACTION_YIELD_FOR_STOCK_360].
     */
    // ponytail: unified yield path — one function for all callers instead of inline duplicates.
    private fun yieldCamera2Impl(reason: String) {
        yieldCamera2(
            closeSession = cameraSession?.let { sess ->
                {
                    try { sess.abortCaptures() } catch (_: Throwable) {}
                    try { sess.close() } catch (_: Throwable) {}
                }
            },
            closeDevice = cameraDevice?.let { dev ->
                {
                    DetectGate.launcherHoldingCamera0 = false
                    log("cam yield reason=$reason")
                    try { dev.close() } catch (_: Throwable) {}
                }
            },
            onClosed = { handler.post { completeCameraYield() } },
        )
    }

    /** HandlerThread cleanup after [yieldCamera2Impl]: nulls refs, resets surround, marks CAMERA_YIELDED. */
    private fun completeCameraYield() {
        handler.removeCallbacks(cameraRetryRunnable)
        DetectionBus.latest = null
        if (cameraDevice != null || cameraOpening) closeCameraPipeline()
        DetectGate.source = AdasSource.CAMERA_YIELDED
    }

    private fun startCamera(
        trigger: String,
        forceRetry: Boolean = false,
        previewOnly: Boolean = false,
    ): Boolean {
        if (!forceRetry && cameraMode && (cameraDevice != null || cameraOpening)) {
            if (!previewOnly && previewOnlyMode) {
                // Upgrade an active preview-only camera session straight into full ADAS without reopening HAL.
                previewOnlyMode = false
                DetectGate.live = true
                handler.post {
                    if (!cameraDestroying && detector == null) {
                        detector = FrameDetector(applicationContext)
                    }
                    handler.removeCallbacks(heartbeat)
                    handler.postDelayed(heartbeat, DETECT_HEARTBEAT_MS)
                }
                log("cam upgraded preview-only->adas trigger=$trigger")
                return true
            }
            log("cam start ignored trigger=$trigger already live/opening")
            return true
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            log("cam start fail trigger=$trigger reason=no-permission")
            DetectGate.reportCameraError("no-permission")
            return false
        }
        // Tear down any lingering MediaProjection / overlay window before entering direct Camera2 mode.
        stopProjectionPipeline()
        val alreadyLive = cameraMode && cameraDevice != null && DetectGate.source == AdasSource.CAMERA && !forceRetry
        cameraMode = true
        previewOnlyMode = previewOnly
        cameraDestroying = false
        cameraRetryMs = CAMERA_RETRY_MIN_MS
        if (!previewOnly) {
            DetectGate.live = true
        }
        if (!alreadyLive) {
            DetectGate.source = AdasSource.CAMERA_OPENING
        }
        serviceScope.launch(Dispatchers.IO) { loadIviCameraMapOnce(appLog) }
        handler.post {
            if (cameraDestroying) return@post
            if (!forceRetry && (cameraDevice != null || cameraOpening)) return@post
            if (forceRetry) {
                closeCameraPipeline()
            }
            if (!previewOnlyMode && detector == null) {
                detector = FrameDetector(applicationContext)
            }
            handler.removeCallbacks(cameraRetryRunnable)
            openCameraOnDetectThread(trigger)
            if (!previewOnlyMode) {
                handler.removeCallbacks(heartbeat)
                handler.postDelayed(heartbeat, DETECT_HEARTBEAT_MS)
            }
        }
        return true
    }

    private fun stopProjectionPipeline() {
        val vd = virtualDisplay
        val proj = projection
        val projCb = projectionCallback
        val ovl = overlay
        virtualDisplay = null
        projection = null
        projectionCallback = null
        overlay = null
        try { vd?.release() } catch (_: Throwable) {}
        if (proj != null && projCb != null) {
            try { proj.unregisterCallback(projCb) } catch (_: Throwable) {}
        }
        try { proj?.stop() } catch (_: Throwable) {}
        if (ovl != null) {
            try { OverlayWindow.remove(applicationContext, ovl, ::log, "switch-camera") } catch (_: Throwable) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraOnDetectThread(trigger: String) {
        if (cameraDestroying || !cameraMode || screenOff) return
        dualSurfaceRejectedByHal = false
        val manager = getSystemService(CameraManager::class.java)
        if (manager == null) {
            log("cam fail trigger=$trigger reason=no-camera-manager")
            DetectGate.reportCameraError("no-manager")
            return
        }
        val ids = runCatching { manager.cameraIdList }.getOrDefault(emptyArray())
        if (ids.isEmpty()) {
            log("cam none trigger=$trigger ids=empty")
            DetectGate.reportCameraError("no-camera")
            return
        }
        val candidates = ids.map { id ->
            val facing = runCatching {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ?: FACING_BACK
            }.getOrDefault(FACING_BACK)
            CameraCandidate(id, facing)
        }
        log("cam list trigger=$trigger ${candidates.joinToString(",") { "${it.id}:f${it.facing}" }}")
        val targetId = selectAdasCameraId(candidates) ?: run {
            DetectGate.reportCameraError("no-id")
            return
        }
        val yuvSizes = runCatching {
            val map = manager.getCameraCharacteristics(targetId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            map?.getOutputSizes(ImageFormat.YUV_420_888)?.map { it.width to it.height }.orEmpty()
        }.getOrDefault(emptyList())
        activeYuvSizes = yuvSizes
        val feedMode = CameraPreviewBridge.quadConfig.feedMode
        val hasPreview = CameraPreviewBridge.surface?.isValid == true
        val displayW = resources.displayMetrics.widthPixels
        val displayH = resources.displayMetrics.heightPixels
        val (chosenSize, tileW, tileH) = pickCameraCaptureSizeForDisplayMode(yuvSizes, feedMode, displayW, displayH)
        val initialPlan = buildCameraNegotiationPlan(yuvSizes, feedMode, hasPreviewSurface = hasPreview, displayW = displayW, displayH = displayH)
        val first = initialPlan.first()
        val availList = yuvSizes.joinToString(",") { "${it.first}x${it.second}" }
        val modeTag = if (feedMode == CameraFeedMode.QUAD_2X2) "QUAD" else "SINGLE"
        log(
            "cam open id=$targetId trigger=$trigger mode=$feedMode " +
                "first=${first.width}x${first.height}:${if (first.dualSurface) "dual" else "single"} " +
                "plan=${initialPlan.size} avail=[$availList]",
        )
        val csW = chosenSize?.first ?: first.width
        val csH = chosenSize?.second ?: first.height
        log("cam size=${csW}x${csH} tile=${tileW}x${tileH} mode=$modeTag")

        closeCameraPipeline()
        DetectGate.source = AdasSource.CAMERA_OPENING
        DetectGate.launcherHoldingCamera0 = (targetId == "0")
        cameraOpening = true
        val generation = cameraOpenGeneration

        try {
            manager.openCamera(
                targetId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        if (generation != cameraOpenGeneration) {
                            device.close()
                            return
                        }
                        cameraOpening = false
                        if (cameraDestroying || !cameraMode) {
                            try { device.close() } catch (_: Throwable) {}
                            return
                        }
                        cameraDevice = device
                        cameraRetryMs = CAMERA_RETRY_MIN_MS
                        // Re-evaluate live Surface availability right at onOpened to avoid launch races.
                        val liveSurfaceOk = CameraPreviewBridge.surface?.isValid == true
                        val livePlan = buildCameraNegotiationPlan(
                            sizes = activeYuvSizes,
                            feedMode = CameraPreviewBridge.quadConfig.feedMode,
                            hasPreviewSurface = liveSurfaceOk,
                            displayW = resources.displayMetrics.widthPixels,
                            displayH = resources.displayMetrics.heightPixels,
                        )
                        tryCameraSessionPlan(device, livePlan, attemptIdx = 0, sawDualFailure = false)
                    }

                    override fun onClosed(camera: CameraDevice) {
                        CameraPreviewBridge.notifyCameraReleasedForStock360()
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        if (generation != cameraOpenGeneration) {
                            device.close()
                            return
                        }
                        cameraOpening = false
                        log("cam disconnected id=$targetId nextState=CAMERA_YIELDED reason=evicted-by-other-app")
                        try { device.close() } catch (_: Throwable) {}
                        if (cameraDevice === device) cameraDevice = null
                        closeCameraPipeline()
                        DetectGate.source = AdasSource.CAMERA_YIELDED
                        scheduleCameraRetry()
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        if (generation != cameraOpenGeneration) {
                            device.close()
                            return
                        }
                        cameraOpening = false
                        val (nextState, reason) = classifyCameraDeviceError(error)
                        log("cam error id=$targetId errorCode=$error reason=$reason nextState=$nextState")
                        try { device.close() } catch (_: Throwable) {}
                        if (cameraDevice === device) cameraDevice = null
                        closeCameraPipeline()
                        if (nextState == AdasSource.CAMERA_YIELDED) {
                            DetectGate.source = AdasSource.CAMERA_YIELDED
                        } else {
                            DetectGate.reportCameraError(reason)
                        }
                        scheduleCameraRetry()
                    }
                },
                handler,
            )
        } catch (e: CameraAccessException) {
            cameraOpening = false
            val (nextState, reason) = classifyCameraAccessError(e.reason)
            log("cam open CameraAccessException errorCode=${e.reason} reason=$reason nextState=$nextState msg=${e.message}")
            closeCameraPipeline()
            if (nextState == AdasSource.CAMERA_YIELDED) {
                DetectGate.source = AdasSource.CAMERA_YIELDED
            } else {
                DetectGate.reportCameraError(reason)
            }
            scheduleCameraRetry()
        } catch (e: Throwable) {
            cameraOpening = false
            log("cam open exception ${e.javaClass.simpleName}: ${e.message} nextState=CAMERA_ERROR")
            closeCameraPipeline()
            DetectGate.reportCameraError(e.javaClass.simpleName)
            scheduleCameraRetry()
        }
    }

    private fun reconfigurePreviewIfNeeded() {
        if (cameraDestroying || !cameraMode || cameraOpening) return
        val dev = cameraDevice ?: return
        val desired = CameraPreviewBridge.surface?.takeIf { it.isValid }
        if (desired === sessionPreviewSurface) return
        val activeReader = imageReader
        val currentSize = if (activeReader != null) {
            activeReader.width to activeReader.height
        } else {
            CameraPreviewBridge.cameraWidth to CameraPreviewBridge.cameraHeight
        }
        val plan = if (desired != null) {
            // Try upgrading to dual-surface at current size first, then smaller HAL sizes, then fall
            // back cleanly to single-surface at current size so preview attach NEVER kills live ADAS.
            val fallbackPlan = buildCameraNegotiationPlan(
                sizes = activeYuvSizes,
                feedMode = CameraPreviewBridge.quadConfig.feedMode,
                hasPreviewSurface = true,
                displayW = resources.displayMetrics.widthPixels,
                displayH = resources.displayMetrics.heightPixels,
            )
            val prioritized = listOf(
                CameraSessionAttempt(currentSize.first, currentSize.second, dualSurface = true),
            ) + fallbackPlan + listOf(
                CameraSessionAttempt(currentSize.first, currentSize.second, dualSurface = false),
            )
            prioritized.distinct()
        } else {
            listOf(CameraSessionAttempt(currentSize.first, currentSize.second, dualSurface = false))
        }
        log(
            "cam reconfig id=${dev.id} surface=${if (desired != null) "attached" else "detached"} " +
                "curSize=${currentSize.first}x${currentSize.second} steps=${plan.size}",
        )
        tryCameraSessionPlan(dev, plan, attemptIdx = 0, sawDualFailure = false)
    }

    @Suppress("DEPRECATION")
    private fun tryCameraSessionPlan(
        device: CameraDevice,
        plan: List<CameraSessionAttempt>,
        attemptIdx: Int,
        sawDualFailure: Boolean = false,
    ) {
        if (cameraDestroying || !cameraMode || cameraDevice !== device) return
        if (attemptIdx >= plan.size) {
            log("cam configure exhausted id=${device.id} attempts=${plan.size} nextState=CAMERA_ERROR")
            closeCameraPipeline()
            DetectGate.reportCameraError("config-failed")
            scheduleCameraRetry()
            return
        }
        val attempt = plan[attemptIdx]
        val preview = if (attempt.dualSurface) CameraPreviewBridge.surface?.takeIf { it.isValid } else null
        if (attempt.dualSurface && preview == null) {
            // Surface became invalid before this attempt; skip straight to next attempt.
            tryCameraSessionPlan(device, plan, attemptIdx + 1, sawDualFailure = sawDualFailure)
            return
        }

        val gen = ++sessionGen
        val oldSession = cameraSession
        cameraSession = null
        sessionPreviewSurface = null
        DetectGate.previewActive = false
        try { oldSession?.close() } catch (_: Throwable) {}

        val existingReader = imageReader
        val reader = if (existingReader != null && existingReader.width == attempt.width && existingReader.height == attempt.height) {
            existingReader
        } else {
            existingReader?.setOnImageAvailableListener(null, null)
            try { existingReader?.close() } catch (_: Throwable) {}
            ImageReader.newInstance(attempt.width, attempt.height, ImageFormat.YUV_420_888, 3).also {
                imageReader = it
                it.setOnImageAvailableListener({ r -> onCameraFrame(r) }, handler)
            }
        }
        CameraPreviewBridge.updateCameraSize(attempt.width, attempt.height)
        val surfaceLabel = if (preview != null) "dual" else "single"

        try {
            val readerSurface = reader.surface
            val targets = if (preview != null) listOf(readerSurface, preview) else listOf(readerSurface)
            val reqBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(readerSurface)
                if (preview != null) addTarget(preview)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
            device.createCaptureSession(
                targets,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cameraDestroying || cameraDevice !== device || gen != sessionGen) {
                            try { session.close() } catch (_: Throwable) {}
                            return
                        }
                        cameraSession = session
                        sessionPreviewSurface = preview
                        try {
                            session.setRepeatingRequest(reqBuilder.build(), null, handler)
                            DetectGate.source = AdasSource.CAMERA
                            DetectGate.previewActive = preview != null
                            if (preview != null) {
                                dualSurfaceRejectedByHal = false
                            } else if (sawDualFailure) {
                                dualSurfaceRejectedByHal = true
                            }
                            log(
                                "cam started id=${device.id} step=${attemptIdx + 1}/${plan.size} " +
                                    "chosenSize=${attempt.width}x${attempt.height} surfaces=$surfaceLabel " +
                                    "detect=${CAMERA_DETECT_W}x${CAMERA_DETECT_H} " +
                                    "preview=${if (preview != null) "hw30fps" else "fallback-bitmap"} model=ssd300",
                            )
                            // If a TextureView Surface attached while cameraOpening/single-surface
                            // was negotiating (e.g. resume-after-360), upgrade smoothly to dual-surface
                            // 30fps unless the HAL genuinely rejected dual-surface for this device.
                            if (preview == null && !dualSurfaceRejectedByHal && CameraPreviewBridge.surface?.isValid == true) {
                                handler.post { reconfigurePreviewIfNeeded() }
                            }
                        } catch (e: Throwable) {
                            log(
                                "cam repeating-err id=${device.id} step=${attemptIdx + 1}/${plan.size} " +
                                    "size=${attempt.width}x${attempt.height} surfaces=$surfaceLabel " +
                                    "err=${e.javaClass.simpleName}: ${e.message}",
                            )
                            if (gen == sessionGen) {
                                tryCameraSessionPlan(
                                    device,
                                    plan,
                                    attemptIdx + 1,
                                    sawDualFailure = sawDualFailure || attempt.dualSurface,
                                )
                            }
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (cameraDestroying || cameraDevice !== device || gen != sessionGen) return
                        log(
                            "cam configure-failed id=${device.id} step=${attemptIdx + 1}/${plan.size} " +
                                "size=${attempt.width}x${attempt.height} surfaces=$surfaceLabel",
                        )
                        tryCameraSessionPlan(
                            device,
                            plan,
                            attemptIdx + 1,
                            sawDualFailure = sawDualFailure || attempt.dualSurface,
                        )
                    }
                },
                handler,
            )
        } catch (e: Throwable) {
            log(
                "cam session-err id=${device.id} step=${attemptIdx + 1}/${plan.size} " +
                    "size=${attempt.width}x${attempt.height} surfaces=$surfaceLabel " +
                    "err=${e.javaClass.simpleName}: ${e.message}",
            )
            if (gen == sessionGen) {
                tryCameraSessionPlan(
                    device,
                    plan,
                    attemptIdx + 1,
                    sawDualFailure = sawDualFailure || attempt.dualSurface,
                )
            }
        }
    }

    private fun scheduleCameraRetry() {
        if (cameraDestroying || !cameraMode) return
        handler.removeCallbacks(cameraRetryRunnable)
        handler.postDelayed(cameraRetryRunnable, cameraRetryMs)
        cameraRetryMs = (cameraRetryMs * 2).coerceAtMost(CAMERA_RETRY_MAX_MS)
    }

    private fun closeCameraPipeline() {
        cameraOpenGeneration++
        releaseCarCenteredQuadPreview(deferRecycle = true)
        releaseSideCamPreview(deferRecycle = true)
        releaseFull360Preview(deferRecycle = true)
        cameraOpening = false
        DetectGate.launcherHoldingCamera0 = false
        val sess = cameraSession
        val dev = cameraDevice
        val reader = imageReader
        cameraSession = null
        cameraDevice = null
        imageReader = null
        sessionPreviewSurface = null
        DetectGate.previewActive = false
        reader?.setOnImageAvailableListener(null, null)
        try { sess?.abortCaptures() } catch (_: Throwable) {}
        try { sess?.close() } catch (_: Throwable) {}
        try { dev?.close() } catch (_: Throwable) {}
        try { reader?.close() } catch (_: Throwable) {}
        resetSurroundState()
    }

    private fun resetSurroundState() {
        tracker.reset()
        leftTracker.reset()
        rightTracker.reset()
        rearTracker.reset()
        lanes.reset()
        surroundScheduler.reset()
        sideSignatures.fill(0L)
        sideUpdatedMs.fill(0L)
        lastFrontScene = Scene(emptyList(), emptyList())
        lastLeftTracks = emptyList()
        lastRightTracks = emptyList()
        lastRearTracks = emptyList()
        lastFrontLane = null
        lastSignalBits = 0
    }

    private fun resetSecondarySurroundState() {
        leftTracker.reset()
        rightTracker.reset()
        rearTracker.reset()
        surroundScheduler.reset()
        sideSignatures[SurroundSide.LEFT.ordinal] = 0L
        sideSignatures[SurroundSide.RIGHT.ordinal] = 0L
        sideSignatures[SurroundSide.REAR.ordinal] = 0L
        sideUpdatedMs[SurroundSide.LEFT.ordinal] = 0L
        sideUpdatedMs[SurroundSide.RIGHT.ordinal] = 0L
        sideUpdatedMs[SurroundSide.REAR.ordinal] = 0L
        lastLeftTracks = emptyList()
        lastRightTracks = emptyList()
        lastRearTracks = emptyList()
    }

    private fun onCameraFrame(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            val gear = LiveCanBus.gear
            val now = SystemClock.elapsedRealtime()
            val quadConfig = CameraPreviewBridge.quadConfig

            // Car-centered 4 Cam (`ALL_4`) preview extraction: runs at ~10 fps for the launcher's
            // `4 Cam` view AND the left column of Full-Screen 360 (even in gear P or R).
            val full360Open = CameraPreviewBridge.fullScreen360Open
            val calibrating = CameraPreviewBridge.quadCalibrationPreviewOpen
            val wantCarCentered = shouldExtractCarCenteredQuadPreview(
                feedMode = quadConfig.feedMode,
                viewAngle = if (calibrating) CameraViewAngle.ALL_4 else quadConfig.viewAngle,
                arModeActive = calibrating || CameraPreviewBridge.arModeActive,
                gear = gear,
                screenOff = screenOff,
                fullScreen360Open = full360Open,
            )
            if (wantCarCentered) {
                extractCarCenteredQuadPreview(
                    image = image,
                    quadConfig = quadConfig,
                    fullScreen360Open = full360Open,
                    fullScreen360Angle = CameraPreviewBridge.fullScreen360Angle,
                    now = now,
                )
            } else if (CameraPreviewBridge.surroundPreviewFlow.value != null || quadPreviewBuffers != null) {
                releaseCarCenteredQuadPreview(deferRecycle = true)
            }

            // Full-Screen 360 main right-hand camera (~16 fps, zero-alloc ping-pong): extracted ONLY
            // while Full-Screen 360 is open (works in P, R, D, 0 km/h).
            if (full360Open && !screenOff) {
                extractFull360MainPreview(image, quadConfig, CameraPreviewBridge.fullScreen360Angle, now)
            } else if (CameraPreviewBridge.fullScreen360PreviewFlow.value != null || full360Bitmaps != null) {
                releaseFull360Preview(deferRecycle = true)
            }

            // Turn-signal side-camera overlay (~16 fps, zero-alloc ping-pong): extracted ONLY while
            // Left/Right turn-signal overlay is open (works even at 0 km/h or gear P; 0% CPU when closed).
            val realSide = CameraPreviewBridge.requestedSideOverlay.toSurroundSideOrNull()
            val trial = CameraPreviewBridge.turnCameraTrial.value?.takeIf {
                realSide == null && quadConfig.feedMode == CameraFeedMode.QUAD_2X2 && isParkedForTurnCamera()
            }
            val sideReq = realSide ?: trial?.side?.toSurroundSideOrNull()
            if (sideReq != null && !isReverseGear(gear) && !full360Open && !screenOff) {
                extractSideCamPreview(image, quadConfig, sideReq, trial, now)
            } else if (CameraPreviewBridge.sideCamPreviewFlow.value != null || sideCamBitmaps != null) {
                releaseSideCamPreview(deferRecycle = true)
            }

            // Preview-only mode (ADAS AI disabled, camera running solely for Turn-Signal / Full-Screen 360):
            // skip TFLite SSD300 completely so CPU/thermals stay minimal.
            if (previewOnlyMode) {
                return
            }

            // Thermal & hardware safety guard: pause SSD300 while screen is off or reversing (gear R).
            // Gear P is intentionally NOT paused so front/rear collision warnings run while parked.
            if (shouldPauseSurroundInference(gear, screenOff)) {
                if (!wantCarCentered && !screenOff && !isReverseGear(gear) && !DetectGate.previewActive) {
                    if (now - lastParkedPreviewMs >= 330L) {
                        lastParkedPreviewMs = now
                        publishParkedFallbackPreview(image, now)
                    }
                }
                return
            }
            val liveSpeed = LiveCanBus.speedKmh
            val minGapMs = if (liveSpeed != null && liveSpeed == 0) {
                if (zeroSpeedSinceMs == 0L) zeroSpeedSinceMs = now
                if (now - zeroSpeedSinceMs >= IDLE_ZERO_SPEED_DELAY_MS) {
                    maxOf(pacer.intervalMs, IDLE_ZERO_SPEED_INTERVAL_MS)
                } else {
                    pacer.intervalMs
                }
            } else {
                zeroSpeedSinceMs = 0L
                pacer.intervalMs
            }
            if (now - lastDetectMs < minGapMs) return
            val planes = image.planes
            if (planes.size < 3) return

            val dstW = CAMERA_DETECT_W
            val dstH = CAMERA_DETECT_H
            val pxCount = dstW * dstH
            if (camArgb.size != pxCount) camArgb = IntArray(pxCount)
            if (gray.size != pxCount) gray = IntArray(pxCount)
            val pair = camBitmaps ?: arrayOf(
                Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888),
                Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888),
            ).also { camBitmaps = it }
            camBitmapToggle = camBitmapToggle xor 1
            val bitmap = pair[camBitmapToggle]

            if (quadConfig.cameraMap != lastAnalysisMap || quadConfig.feedMode != lastAnalysisFeed) {
                lastAnalysisMap = quadConfig.cameraMap
                lastAnalysisFeed = quadConfig.feedMode
                resetSurroundState()
            }
            val surroundActive = quadConfig.surroundEnabled && quadConfig.feedMode == CameraFeedMode.QUAD_2X2
            if (!surroundActive && lastSurroundActive) {
                resetSecondarySurroundState()
            }
            lastSurroundActive = surroundActive

            val speedKmh = liveSpeed?.toFloat()
                ?: resolveCanSpeed(
                    readSettingsInt(CAN_SPEED_KEY),
                    readSettingsInt(CAN_SPEED_SHOW_KEY),
                )?.toFloat()
            val leftSig = LiveCanBus.leftSignal
            val rightSig = LiveCanBus.rightSignal
            val signalBits = (if (leftSig) 1 else 0) or (if (rightSig) 2 else 0)
            val signalChanged = signalBits != lastSignalBits
            lastSignalBits = signalBits

            val frontMaxLevel = lastFrontScene.tracks.maxOfOrNull { it.warning.level } ?: WarnLevel.NONE
            val side = surroundScheduler.nextSide(
                surroundEnabled = quadConfig.surroundEnabled,
                feedMode = quadConfig.feedMode,
                frontLevel = frontMaxLevel,
                leftSignal = leftSig,
                rightSignal = rightSig,
                speedKmh = speedKmh,
            )
            val sideMapping = quadConfig.mappingFor(side)

            // 1-pass zero-allocation YUV ROI extraction + rotation + flips for the single scheduled side this tick.
            yuv420ToRgbAndLuma(
                yBuf = planes[0].buffer,
                uBuf = planes[1].buffer,
                vBuf = planes[2].buffer,
                yRowStride = planes[0].rowStride,
                yPixelStride = planes[0].pixelStride,
                uvRowStride = planes[1].rowStride,
                uvPixelStride = planes[1].pixelStride,
                srcW = image.width,
                srcH = image.height,
                dstW = dstW,
                dstH = dstH,
                outArgb = camArgb,
                outLuma = gray,
                mapping = sideMapping,
            )
            bitmap.setPixels(camArgb, 0, dstW, 0, 0, dstW, dstH)

            // Fallback 1-surface mode (HAL refused dual-surface TextureView): render the active
            // viewAngle ROI + rotation + flips for preview display while scheduled 4-way AI keeps running.
            var fallbackOverride: Bitmap? = null
            var bypassStaticSkip = signalChanged
            if (!DetectGate.previewActive) {
                val viewMapping = quadConfig.viewMapping()
                if (viewMapping != lastFallbackViewMapping) {
                    lastFallbackViewMapping = viewMapping
                    bypassStaticSkip = true
                }
                if (viewMapping != sideMapping) {
                    if (fallbackPreviewArgb.size != pxCount) fallbackPreviewArgb = IntArray(pxCount)
                    if (fallbackPreviewLuma.size != pxCount) fallbackPreviewLuma = IntArray(pxCount)
                    val fbPair = fallbackPreviewBitmaps ?: arrayOf(
                        createBitmap(dstW, dstH),
                        createBitmap(dstW, dstH),
                    ).also { fallbackPreviewBitmaps = it }
                    fallbackPreviewToggle = fallbackPreviewToggle xor 1
                    val fbBitmap = fbPair[fallbackPreviewToggle]
                    yuv420ToRgbAndLuma(
                        yBuf = planes[0].buffer,
                        uBuf = planes[1].buffer,
                        vBuf = planes[2].buffer,
                        yRowStride = planes[0].rowStride,
                        yPixelStride = planes[0].pixelStride,
                        uvRowStride = planes[1].rowStride,
                        uvPixelStride = planes[1].pixelStride,
                        srcW = image.width,
                        srcH = image.height,
                        dstW = dstW,
                        dstH = dstH,
                        outArgb = fallbackPreviewArgb,
                        outLuma = fallbackPreviewLuma,
                        mapping = viewMapping,
                    )
                    fbBitmap.setPixels(fallbackPreviewArgb, 0, dstW, 0, 0, dstW, dstH)
                    fallbackOverride = fbBitmap
                }
            }
            val bandM = speedBand.update(speedKmh, now)
            val crop = farCropForBand(bandM)
            val includeFar = shouldIncludeFarTile(side, frontFrames, pacer)

            // When the Camera2 front quadrant has >= 640×360 native pixels, extract the far tile
            // straight from raw YUV (rotated & flipped upright) so distant highway vehicles stay above the
            // 21 px SSD300 readability floor instead of suffering a double downscale.
            var nativeFarBitmap: Bitmap? = null
            var nativeFarRoi: Roi? = null
            if (side == SurroundSide.FRONT && includeFar) {
                val quadW = image.width * sideMapping.roi.width
                val quadH = image.height * sideMapping.roi.height
                if (quadW >= HIGH_RES_QUAD_MIN_W && quadH >= HIGH_RES_QUAD_MIN_H) {
                    val fRoi = farRoi(dstW, dstH, crop.widthPx)
                    val normFar = NormalizedRoi(
                        left = fRoi.x.toFloat() / dstW,
                        top = fRoi.y.toFloat() / dstH,
                        right = (fRoi.x + fRoi.w).toFloat() / dstW,
                        bottom = (fRoi.y + fRoi.h).toFloat() / dstH,
                    )
                    val srcFarRoi = subRoiInSource(
                        parentRoi = sideMapping.roi,
                        subNormalized = normFar,
                        rotationDeg = sideMapping.rotation,
                        flipX = sideMapping.flipX,
                        flipY = sideMapping.flipY,
                    )
                    val farPxCount = FAR_TILE_PX * FAR_TILE_PX
                    if (farTileArgb.size != farPxCount) farTileArgb = IntArray(farPxCount)
                    val fBmp = farTileBitmap ?: createBitmap(FAR_TILE_PX, FAR_TILE_PX).also { farTileBitmap = it }
                    yuv420ToRgbAndLuma(
                        yBuf = planes[0].buffer,
                        uBuf = planes[1].buffer,
                        vBuf = planes[2].buffer,
                        yRowStride = planes[0].rowStride,
                        yPixelStride = planes[0].pixelStride,
                        uvRowStride = planes[1].rowStride,
                        uvPixelStride = planes[1].pixelStride,
                        srcW = image.width,
                        srcH = image.height,
                        dstW = FAR_TILE_PX,
                        dstH = FAR_TILE_PX,
                        outArgb = farTileArgb,
                        outLuma = null,
                        roiLeft = srcFarRoi.left,
                        roiTop = srcFarRoi.top,
                        roiRight = srcFarRoi.right,
                        roiBottom = srcFarRoi.bottom,
                        rotationDeg = sideMapping.rotation,
                        flipX = sideMapping.flipX,
                        flipY = sideMapping.flipY,
                    )
                    fBmp.setPixels(farTileArgb, 0, FAR_TILE_PX, 0, 0, FAR_TILE_PX, FAR_TILE_PX)
                    nativeFarBitmap = fBmp
                    nativeFarRoi = fRoi
                }
            }

            runSurroundCameraInference(
                side = side,
                bitmap = bitmap,
                luma = gray,
                speedKmh = speedKmh,
                leftSig = leftSig,
                rightSig = rightSig,
                now = now,
                crop = crop,
                includeFar = includeFar,
                farTileFrame = nativeFarBitmap,
                farTileRoi = nativeFarRoi,
                publishedBitmapOverride = fallbackOverride,
                bypassStaticSkip = bypassStaticSkip,
            )
        } catch (e: IllegalStateException) {
            Log.w(TAG, "camera frame dropped: ${e.message}")
        } finally {
            image.close()
        }
    }

    private fun extractCarCenteredQuadPreview(
        image: Image,
        quadConfig: QuadCameraConfig,
        fullScreen360Open: Boolean,
        fullScreen360Angle: CameraViewAngle,
        now: Long,
    ) {
        if (now - lastQuadPreviewMs < QUAD_PREVIEW_INTERVAL_MS) return
        val planes = image.planes
        if (planes.size < 3) return
        lastQuadPreviewMs = now

        val srcW = image.width
        val srcH = image.height
        val targetMaxDim = quadPreviewTargetMaxDim(srcW, srcH, fullScreen360Open, fullScreen360Angle)
        val fMap = quadConfig.previewMapping(CameraViewAngle.FRONT)
        val rMap = quadConfig.previewMapping(CameraViewAngle.REAR)
        val lMap = quadConfig.previewMapping(CameraViewAngle.LEFT)
        val riMap = quadConfig.previewMapping(CameraViewAngle.RIGHT)

        val (fW, fH) = computePreviewBufferSize(srcW, srcH, fMap, targetMaxDim)
        val (rW, rH) = computePreviewBufferSize(srcW, srcH, rMap, targetMaxDim)
        val (lW, lH) = computePreviewBufferSize(srcW, srcH, lMap, targetMaxDim)
        val (riW, riH) = computePreviewBufferSize(srcW, srcH, riMap, targetMaxDim)

        val existing = quadPreviewBuffers
        val sizeMatches = existing != null &&
            existing[0].front.width == fW && existing[0].front.height == fH &&
            existing[0].rear.width == rW && existing[0].rear.height == rH &&
            existing[0].left.width == lW && existing[0].left.height == lH &&
            existing[0].right.width == riW && existing[0].right.height == riH
        val sets = if (sizeMatches) {
            existing
        } else {
            val fresh = arrayOf(
                QuadPreviewSet(
                    front = createBitmap(fW, fH),
                    rear = createBitmap(rW, rH),
                    left = createBitmap(lW, lH),
                    right = createBitmap(riW, riH),
                ),
                QuadPreviewSet(
                    front = createBitmap(fW, fH),
                    rear = createBitmap(rW, rH),
                    left = createBitmap(lW, lH),
                    right = createBitmap(riW, riH),
                ),
            )
            quadPreviewBuffers = fresh
            if (existing != null) {
                handler.postDelayed({ existing.forEach { it.recycleAll() } }, 150L)
            }
            fresh
        }
        quadPreviewToggle = quadPreviewToggle xor 1
        val dst = sets[quadPreviewToggle]

        val yBuf = planes[0].buffer
        val uBuf = planes[1].buffer
        val vBuf = planes[2].buffer
        val yRowStride = planes[0].rowStride
        val yPixelStride = planes[0].pixelStride
        val uvRowStride = planes[1].rowStride
        val uvPixelStride = planes[1].pixelStride

        fun extractInto(mapping: CameraMapping, dstBitmap: Bitmap) {
            val dstW = dstBitmap.width
            val dstH = dstBitmap.height
            val px = dstW * dstH
            if (quadTileArgb.size < px) quadTileArgb = IntArray(px)
            yuv420ToRgbAndLuma(
                yBuf = yBuf, uBuf = uBuf, vBuf = vBuf,
                yRowStride = yRowStride, yPixelStride = yPixelStride,
                uvRowStride = uvRowStride, uvPixelStride = uvPixelStride,
                srcW = srcW, srcH = srcH,
                dstW = dstW, dstH = dstH,
                outArgb = quadTileArgb, outLuma = null,
                mapping = mapping,
            )
            dstBitmap.setPixels(quadTileArgb, 0, dstW, 0, 0, dstW, dstH)
        }

        extractInto(fMap, dst.front)
        extractInto(rMap, dst.rear)
        extractInto(lMap, dst.left)
        extractInto(riMap, dst.right)

        CameraPreviewBridge.publishSurroundPreview(
            QuadSurroundPreview(
                front = dst.front,
                rear = dst.rear,
                left = dst.left,
                right = dst.right,
                frameSeq = ++quadPreviewSeq,
                sourceConfig = quadConfig,
                sourceWidth = srcW,
                sourceHeight = srcH,
            ),
        )
    }

    private fun releaseCarCenteredQuadPreview(deferRecycle: Boolean) {
        // Always emit null FIRST so Compose stops referencing bitmaps before any recycle().
        CameraPreviewBridge.publishSurroundPreview(null)
        lastQuadPreviewMs = 0L
        val old = quadPreviewBuffers ?: return
        quadPreviewBuffers = null
        if (deferRecycle) {
            handler.postDelayed(
                { old.forEach { it.recycleAll() } },
                150L,
            )
        } else {
            old.forEach { it.recycleAll() }
        }
    }

    private fun extractSideCamPreview(
        image: Image,
        quadConfig: QuadCameraConfig,
        side: SurroundSide,
        trial: TurnCameraTrial?,
        now: Long,
    ) {
        if (now - lastSideCamMs < SIDE_CAM_INTERVAL_MS) return
        val planes = image.planes
        if (planes.size < 3) return
        lastSideCamMs = now
        val dvr = trial?.dvrLayout ?: CameraPreviewBridge.turnCameraDvrLayout
        val sourceMap = trial?.cameraMap ?: quadConfig.cameraMap
        val crop = turnCameraCrop(quadConfig, side, trial)
        val (dstW, dstH) = computePreviewBufferSize(image.width, image.height, crop, SIDE_CAM_MAX_DIM)
        val count = dstW * dstH
        if (sideCamArgb.size < count) sideCamArgb = IntArray(count)
        val existing = sideCamBitmaps
        val pair = if (existing != null && existing[0].width == dstW && existing[0].height == dstH) {
            existing
        } else {
            val fresh = arrayOf(createBitmap(dstW, dstH), createBitmap(dstW, dstH))
            sideCamBitmaps = fresh
            if (existing != null) {
                handler.postDelayed({ existing.forEach { try { it.recycle() } catch (_: Throwable) {} } }, 150L)
            }
            fresh
        }
        sideCamToggle = sideCamToggle xor 1
        val dst = pair[sideCamToggle]
        val previous = CameraPreviewBridge.sideCamPreviewFlow.value
        if (lastSideCamConfig != quadConfig || lastTurnCameraCrop != crop || previous?.side != side ||
            previous.calibration !== trial || previous.dvrLayout != dvr
        ) {
            log(
                "cam turn crop source=Camera2-YUV size=${image.width}x${image.height} dst=${dstW}x${dstH} " +
                    "side=$side mode=${quadConfig.feedMode} roi=${crop.roi} rotation=${crop.rotation} " +
                    "flipX=${crop.flipX} flipY=${crop.flipY} dvr=$dvr trial=${trial != null} " +
                    "slot=${sourceMap.slot(side.toCameraViewAngle())} map=${sourceMap.order()}",
            )
            lastSideCamConfig = quadConfig
            lastTurnCameraCrop = crop
        }
        renderTurnCameraYuv(
            crop, planes[0].buffer, planes[1].buffer, planes[2].buffer,
            planes[0].rowStride, planes[0].pixelStride, planes[1].rowStride, planes[1].pixelStride,
            image.width, image.height, dstW, dstH, sideCamArgb,
        )
        dst.setPixels(sideCamArgb, 0, dstW, 0, 0, dstW, dstH)
        if (trial != null && (CameraPreviewBridge.turnCameraTrial.value !== trial || !isParkedForTurnCamera())) return
        CameraPreviewBridge.publishSideCamPreview(
            SideCamPreviewFrame(side = side, bitmap = dst, frameSeq = ++sideCamSeq, calibration = trial, dvrLayout = dvr),
        )
    }

    private fun releaseSideCamPreview(deferRecycle: Boolean) {
        CameraPreviewBridge.publishSideCamPreview(null)
        lastSideCamMs = 0L
        val old = sideCamBitmaps ?: return
        sideCamBitmaps = null
        if (deferRecycle) {
            handler.postDelayed(
                { old.forEach { try { it.recycle() } catch (_: Throwable) {} } },
                150L,
            )
        } else {
            old.forEach { try { it.recycle() } catch (_: Throwable) {} }
        }
    }

    private fun extractFull360MainPreview(
        image: Image,
        quadConfig: QuadCameraConfig,
        angle: CameraViewAngle,
        now: Long,
    ) {
        if (angle == CameraViewAngle.ALL_4 || now - lastFull360Ms < FULL_360_MAIN_INTERVAL_MS) return
        val planes = image.planes
        if (planes.size < 3) return
        lastFull360Ms = now
        val side = angle.toSurroundSide()
        val mapping = quadConfig.full360Mapping(angle)
        val (dstW, dstH) = computePreviewBufferSize(image.width, image.height, mapping, FULL_360_MAIN_MAX_DIM)
        val count = dstW * dstH
        if (full360Argb.size < count) full360Argb = IntArray(count)
        val existing = full360Bitmaps
        val pair = if (existing != null && existing[0].width == dstW && existing[0].height == dstH) {
            existing
        } else {
            val fresh = arrayOf(createBitmap(dstW, dstH), createBitmap(dstW, dstH))
            full360Bitmaps = fresh
            if (existing != null) {
                handler.postDelayed({ existing.forEach { try { it.recycle() } catch (_: Throwable) {} } }, 150L)
            }
            fresh
        }
        full360Toggle = full360Toggle xor 1
        val dst = pair[full360Toggle]
        yuv420ToRgbAndLuma(
            yBuf = planes[0].buffer,
            uBuf = planes[1].buffer,
            vBuf = planes[2].buffer,
            yRowStride = planes[0].rowStride,
            yPixelStride = planes[0].pixelStride,
            uvRowStride = planes[1].rowStride,
            uvPixelStride = planes[1].pixelStride,
            srcW = image.width,
            srcH = image.height,
            dstW = dstW,
            dstH = dstH,
            outArgb = full360Argb,
            outLuma = null,
            mapping = mapping,
        )
        dst.setPixels(full360Argb, 0, dstW, 0, 0, dstW, dstH)
        CameraPreviewBridge.publishFullScreen360Preview(
            SideCamPreviewFrame(side = side, bitmap = dst, frameSeq = ++full360Seq),
        )
    }

    private fun releaseFull360Preview(deferRecycle: Boolean) {
        CameraPreviewBridge.publishFullScreen360Preview(null)
        lastFull360Ms = 0L
        val old = full360Bitmaps ?: return
        full360Bitmaps = null
        if (deferRecycle) {
            handler.postDelayed(
                { old.forEach { try { it.recycle() } catch (_: Throwable) {} } },
                150L,
            )
        } else {
            old.forEach { try { it.recycle() } catch (_: Throwable) {} }
        }
    }

    private fun publishParkedFallbackPreview(image: Image, now: Long) {
        val planes = image.planes
        if (planes.size < 3) return
        val dstW = CAMERA_DETECT_W
        val dstH = CAMERA_DETECT_H
        val pxCount = dstW * dstH
        if (fallbackPreviewArgb.size != pxCount) fallbackPreviewArgb = IntArray(pxCount)
        if (fallbackPreviewLuma.size != pxCount) fallbackPreviewLuma = IntArray(pxCount)
        val fbPair = fallbackPreviewBitmaps ?: arrayOf(
            createBitmap(dstW, dstH),
            createBitmap(dstW, dstH),
        ).also { fallbackPreviewBitmaps = it }
        fallbackPreviewToggle = fallbackPreviewToggle xor 1
        val fbBitmap = fbPair[fallbackPreviewToggle]
        val viewMapping = CameraPreviewBridge.quadConfig.viewMapping()
        yuv420ToRgbAndLuma(
            yBuf = planes[0].buffer,
            uBuf = planes[1].buffer,
            vBuf = planes[2].buffer,
            yRowStride = planes[0].rowStride,
            yPixelStride = planes[0].pixelStride,
            uvRowStride = planes[1].rowStride,
            uvPixelStride = planes[1].pixelStride,
            srcW = image.width,
            srcH = image.height,
            dstW = dstW,
            dstH = dstH,
            outArgb = fallbackPreviewArgb,
            outLuma = fallbackPreviewLuma,
            mapping = viewMapping,
        )
        fbBitmap.setPixels(fallbackPreviewArgb, 0, dstW, 0, 0, dstW, dstH)
        DetectionBus.latest = Frame(
            bitmap = fbBitmap,
            tracks = emptyList(),
            ghosts = emptyList(),
            lane = null,
            detectMs = 0L,
            capturedAtMs = now,
            frameWidth = dstW,
            frameHeight = dstH,
        )
    }

    private fun runSurroundCameraInference(
        side: SurroundSide,
        bitmap: Bitmap,
        luma: IntArray,
        speedKmh: Float?,
        leftSig: Boolean,
        rightSig: Boolean,
        now: Long,
        crop: FarCrop,
        includeFar: Boolean,
        farTileFrame: Bitmap?,
        farTileRoi: Roi?,
        publishedBitmapOverride: Bitmap?,
        bypassStaticSkip: Boolean,
    ) {
        val sideIdx = side.ordinal
        val sig = signature(luma, bitmap.width, bitmap.height)
        if (!bypassStaticSkip && sig == sideSignatures[sideIdx]) {
            skipped++
            if (skipWhy != WHY_STATIC) {
                skipWhy = WHY_STATIC
                log("detect skip=$WHY_STATIC")
            }
            return
        }
        sideSignatures[sideIdx] = sig
        lastDetectMs = now
        skipWhy = null

        val started = SystemClock.elapsedRealtime()
        val warnings = detector?.detect(
            frame = bitmap,
            crop = crop,
            includeFar = includeFar,
            side = side,
            farTileFrame = farTileFrame,
            farTileRoi = farTileRoi,
        ).orEmpty()

        val fw = bitmap.width.toFloat()
        when (side) {
            SurroundSide.FRONT -> {
                lastFrontScene = tracker.update(warnings, now, fw)
                lastFrontLane = lanes.update(findLane(luma, bitmap.width, bitmap.height))
                lastFrontRangeM = crop.distanceM
                frontFrames++
                logRange(speedKmh, crop)
                logWarnings(lastFrontScene, lastFrontLane)
            }
            SurroundSide.LEFT -> {
                lastLeftTracks = leftTracker.update(warnings, now, fw).tracks
            }
            SurroundSide.RIGHT -> {
                lastRightTracks = rightTracker.update(warnings, now, fw).tracks
            }
            SurroundSide.REAR -> {
                lastRearTracks = rearTracker.update(warnings, now, fw).tracks
            }
        }
        sideUpdatedMs[sideIdx] = now

        // Expire stale secondary sides if scheduler stayed locked on FRONT longer than 2× SURROUND_HOLD_MS.
        val staleCutoffMs = SURROUND_HOLD_MS * 2L
        if (lastLeftTracks.isNotEmpty() && now - sideUpdatedMs[SurroundSide.LEFT.ordinal] > staleCutoffMs) {
            lastLeftTracks = emptyList()
            leftTracker.reset()
        }
        if (lastRightTracks.isNotEmpty() && now - sideUpdatedMs[SurroundSide.RIGHT.ordinal] > staleCutoffMs) {
            lastRightTracks = emptyList()
            rightTracker.reset()
        }
        if (lastRearTracks.isNotEmpty() && now - sideUpdatedMs[SurroundSide.REAR.ordinal] > staleCutoffMs) {
            lastRearTracks = emptyList()
            rearTracker.reset()
        }

        val detectMs = SystemClock.elapsedRealtime() - started
        pacer.onFrame(detectMs)
        msSum += detectMs
        msCount++
        if (detectMs > msMax) msMax = detectMs
        lastTiles = detector?.lastTiles ?: 0
        lastSrc = "cam"

        val frontSummary = evaluateSideRisk(
            side = SurroundSide.FRONT,
            tracks = lastFrontScene.tracks,
            updatedAtMs = sideUpdatedMs[SurroundSide.FRONT.ordinal],
        )
        val leftSummary = evaluateSideRisk(
            side = SurroundSide.LEFT,
            tracks = lastLeftTracks,
            updatedAtMs = sideUpdatedMs[SurroundSide.LEFT.ordinal],
            signalActive = leftSig,
        )
        val rightSummary = evaluateSideRisk(
            side = SurroundSide.RIGHT,
            tracks = lastRightTracks,
            updatedAtMs = sideUpdatedMs[SurroundSide.RIGHT.ordinal],
            signalActive = rightSig,
        )
        val rearSummary = evaluateSideRisk(
            side = SurroundSide.REAR,
            tracks = lastRearTracks,
            updatedAtMs = sideUpdatedMs[SurroundSide.REAR.ordinal],
        )
        val surroundSnapshot = buildSurroundSnapshot(
            front = frontSummary,
            left = leftSummary,
            right = rightSummary,
            rear = rearSummary,
            leftSignalActive = leftSig,
            rightSignalActive = rightSig,
        )

        val publishedBitmap = if (DetectGate.previewActive) null else (publishedBitmapOverride ?: bitmap)
        DetectionBus.latest = Frame(
            bitmap = publishedBitmap,
            tracks = lastFrontScene.tracks,
            ghosts = lastFrontScene.ghosts,
            lane = lastFrontLane,
            detectMs = detectMs,
            rangeM = lastFrontRangeM,
            sourceRect = null,
            capturedAtMs = now,
            frameWidth = bitmap.width,
            frameHeight = bitmap.height,
            arTracks = frontSummary.topTracks,
            surround = surroundSnapshot,
        )
        frames++
        lastObjs = lastFrontScene.tracks.size + lastLeftTracks.size + lastRightTracks.size + lastRearTracks.size
        laneShown = lastFrontLane != null
    }

    private fun start(resultCode: Int, data: Intent, trigger: String): Boolean {
        if (projection != null || virtualDisplay != null) {
            log("cap start ignored trigger=$trigger already live")
            return true
        }
        if (cameraMode) {
            cameraMode = false
            handler.removeCallbacks(cameraRetryRunnable)
            closeCameraPipeline()
        }
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return false
        val mediaProjection = runCatching { manager.getMediaProjection(resultCode, data) }
            .onFailure { log("cap projection err=${it.javaClass.name}: ${it.message}") }
            .getOrNull() ?: return false
        projection = mediaProjection
        val cb = object : MediaProjection.Callback() {
            override fun onStop() = stopSelf()
        }
        projectionCallback = cb
        mediaProjection.registerCallback(cb, handler)

        val reader = ImageReader.newInstance(CAPTURE_W, CAPTURE_H, PixelFormat.RGBA_8888, 3)
        imageReader = reader
        // CRITICAL: register the listener BEFORE createVirtualDisplay() and build FrameDetector
        // off the main thread before attaching the surface. Creating VirtualDisplay while the main
        // thread blocks ~180 ms loading TFLite fills ImageReader's buffer queue before any listener
        // is attached, permanently deadlocking onImageAvailable (frames=0 skipped=0 forever).
        reader.setOnImageAvailableListener({ r -> onFrame(r) }, handler)
        val densityDpi = resources.displayMetrics.densityDpi
        val widthPx = resources.displayMetrics.widthPixels
        val heightPx = resources.displayMetrics.heightPixels
        DetectGate.live = true
        DetectGate.source = AdasSource.SCREEN
        overlay = OverlayWindow.add(this, ::log, trigger = trigger)
        handler.post {
            if (projection !== mediaProjection) return@post
            detector = FrameDetector(applicationContext)
            val vd = runCatching {
                mediaProjection.createVirtualDisplay(
                    "za002-detect",
                    CAPTURE_W,
                    CAPTURE_H,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    handler,
                )
            }.onFailure {
                log("cap virtualDisplay err=${it.javaClass.name}: ${it.message}")
            }.getOrNull()
            if (vd == null) {
                stopSelf()
                return@post
            }
            virtualDisplay = vd
            log("cap started display=${widthPx}x${heightPx} detect max=50m model=ssd300 trigger=$trigger")
            // Drain any frame queued immediately on surface attach.
            handler.postDelayed({ imageReader?.let(::onFrame) }, 120L)
            handler.postDelayed(heartbeat, DETECT_HEARTBEAT_MS)
        }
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
        // Prune expired track IDs so `warned` never leaks memory over 8–10 h/day driving.
        if (warned.size > scene.tracks.size || warned.size > MAX_WARNED_IDS) {
            val it = warned.keys.iterator()
            while (it.hasNext()) {
                val id = it.next()
                if (scene.tracks.none { t -> t.id == id }) it.remove()
            }
            if (warned.size > MAX_WARNED_IDS) warned.clear()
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
            if (LiveCanBus.reversing) return  // skip ADAS inference; image closed in finally below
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
            runInferenceOnBitmap(bitmap, luma, sourceRect, now)
        } catch (e: IllegalStateException) {
            // Image too long in flight / closed under us: drop this frame, the next one is 333 ms away.
            Log.w(TAG, "frame dropped: ${e.message}")
        } finally {
            image.close()
        }
    }

    private fun runInferenceOnBitmap(
        bitmap: Bitmap,
        luma: IntArray,
        sourceRect: Rect?,
        now: Long,
        publishedBitmapOverride: Bitmap? = null,
        bypassStaticSkip: Boolean = false,
    ) {
        val signature = signature(luma, bitmap.width, bitmap.height)
        if (!bypassStaticSkip && signature == lastSignature) {
            skipped++
            if (skipWhy != WHY_STATIC) {
                skipWhy = WHY_STATIC
                log("detect skip=$WHY_STATIC")
            }
            // In MediaProjection mode each frame allocates a fresh Bitmap; recycle immediately on skip.
            if (!cameraMode && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            return
        }
        lastSignature = signature
        lastDetectMs = now
        skipWhy = null

        val started = SystemClock.elapsedRealtime()
        // Prefer live VF3 USB-CAN speed; fall back to AutoCan Settings.System (ignoring static 0).
        val speedKmh = LiveCanBus.speedKmh?.toFloat()
            ?: resolveCanSpeed(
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
        // Aggregate latency into the 10 s heartbeat instead of logging & mirroring to MediaStore every frame.
        msSum += detectMs
        msCount++
        if (detectMs > msMax) msMax = detectMs
        lastTiles = detector?.lastTiles ?: 0
        lastSrc = if (cameraMode) "cam" else "scr"
        logRange(speedKmh, crop)
        // When hardware 30 fps TextureView preview is streaming, UI never reads Frame.bitmap pixels;
        // omit bitmap reference to avoid any RenderThread/pool mutation race.
        val publishedBitmap = if (cameraMode && DetectGate.previewActive) {
            null
        } else {
            publishedBitmapOverride ?: bitmap
        }
        val frontSummary = evaluateSideRisk(SurroundSide.FRONT, scene.tracks, now)
        DetectionBus.latest = Frame(
            bitmap = publishedBitmap,
            tracks = scene.tracks,
            ghosts = scene.ghosts,
            lane = lane,
            detectMs = detectMs,
            rangeM = crop.distanceM,
            sourceRect = sourceRect,
            capturedAtMs = now,
            frameWidth = bitmap.width,
            frameHeight = bitmap.height,
            rawBoxCount = detector?.lastRawCount ?: 0,
            filteredBoxCount = detector?.lastFilteredCount ?: 0,
            maxBoxAreaFrac = detector?.lastMaxBoxAreaFrac ?: 0f,
            topScore = detector?.lastTopScore ?: 0f,
            arTracks = frontSummary.topTracks,
            surround = buildSurroundSnapshot(
                front = frontSummary,
                left = SideRiskSummary(SurroundSide.LEFT),
                right = SideRiskSummary(SurroundSide.RIGHT),
                rear = SideRiskSummary(SurroundSide.REAR),
            ),
        )
        logWarnings(scene, lane)
        frames++
        lastObjs = scene.tracks.size
        laneShown = lane != null
        // The overlay lives in the window manager, so it has to be told a frame is ready.
        overlay?.post { overlay?.invalidate() }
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
                NotificationChannel(CHANNEL, "Cảnh báo ADAS", NotificationManager.IMPORTANCE_MIN).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Đang nhận diện ADAS")
            .setContentText("Phát hiện làn đường & phương tiện")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        cameraDestroying = true
        cameraMode = false
        serviceScope.cancel()
        CameraPreviewBridge.yieldCamera2 = null
        if (CameraPreviewBridge.onSurfaceChanged === surfaceChangeCallback) {
            CameraPreviewBridge.onSurfaceChanged = null
        }
        surfaceChangeCallback = null
        // Clear DetectionBus & surround preview BEFORE any bitmap cleanup so Compose/RenderThread never reads a recycled bitmap.
        CameraPreviewBridge.publishSurroundPreview(null)
        CameraPreviewBridge.publishSideCamPreview(null)
        CameraPreviewBridge.publishFullScreen360Preview(null)
        DetectionBus.latest = null
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
            screenReceiverRegistered = false
        }
        handler.removeCallbacks(heartbeat)
        handler.removeCallbacks(cameraRetryRunnable)
        overlay?.let { view ->
            OverlayWindow.remove(applicationContext, view, ::log, "stop")
            overlay = null
        }
        // A session the system ended (consent revoked, projection stopped) still gets its line.
        if (!stopLogged) log("cap stopped why=projection ended")
        stopLogged = true
        DetectGate.live = false
        val reader = imageReader
        val vd = virtualDisplay
        val proj = projection
        val projCb = projectionCallback
        val det = detector
        val bitmaps = camBitmaps
        val fbBitmaps = fallbackPreviewBitmaps
        val qBuffers = quadPreviewBuffers
        val sideBuffers = sideCamBitmaps
        val f360Buffers = full360Bitmaps
        val farBmp = farTileBitmap
        val detectThread = thread
        imageReader = null
        virtualDisplay = null
        projection = null
        projectionCallback = null
        detector = null
        camBitmaps = null
        fallbackPreviewBitmaps = null
        quadPreviewBuffers = null
        sideCamBitmaps = null
        full360Bitmaps = null
        farTileBitmap = null
        thread = null
        reader?.setOnImageAvailableListener(null, null)
        // Release camera/reader/virtualDisplay/TFLite asynchronously on the detect HandlerThread
        // (never block Main Thread with CountDownLatch.await — eliminates lifecycle ANR risk).
        val cleanup = Runnable {
            warned.clear()
            closeCameraPipeline()
            try { reader?.close() } catch (_: Throwable) {}
            try { vd?.release() } catch (_: Throwable) {}
            if (proj != null && projCb != null) {
                try { proj.unregisterCallback(projCb) } catch (_: Throwable) {}
            }
            try { proj?.stop() } catch (_: Throwable) {}
            try { det?.close() } catch (_: Throwable) {}
            bitmaps?.forEach { try { it.recycle() } catch (_: Throwable) {} }
            fbBitmaps?.forEach { try { it.recycle() } catch (_: Throwable) {} }
            qBuffers?.forEach { it.recycleAll() }
            sideBuffers?.forEach { try { it.recycle() } catch (_: Throwable) {} }
            f360Buffers?.forEach { try { it.recycle() } catch (_: Throwable) {} }
            try { farBmp?.recycle() } catch (_: Throwable) {}
            CameraPreviewBridge.notifyCameraReleasedForStock360()
            detectThread?.quitSafely()
        }
        val posted = handler.post(cleanup)
        if (!posted) {
            cleanup.run()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** One probe line into the same file log the launcher writes; logcat gets it too. */
    private fun log(text: String) {
        Log.i(TAG, text)
        appLog.writeProbe(text)
    }
}
