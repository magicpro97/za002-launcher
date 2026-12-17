package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.detect.gl.CameraGlEngine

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
import android.util.Range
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
    private var generation = 0L

    @Synchronized
    internal fun beginSession(): Long {
        _frames.value = null
        return ++generation
    }

    @Synchronized
    internal fun publish(session: Long, frame: Frame?) {
        if (session == generation) _frames.value = frame
    }

    @Synchronized
    internal fun ownsSession(session: Long): Boolean = session == generation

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
    private var projectionRequested = false
    @Volatile private var sourceGeneration = 0L
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val glEngine by lazy { CameraGlEngine.shared }
    @Volatile private var cameraMode = false
    @Volatile private var previewOnlyMode = false
    @Volatile private var cameraOpening = false
    // @Volatile so the main-thread reverse fast-path can read and close them without data races.
    @Volatile private var cameraDevice: CameraDevice? = null
    private var cameraOpenGeneration = 0
    @Volatile private var cameraSession: CameraCaptureSession? = null
    private var sessionGen: Long = 0L
    private var cameraRetryMs = CAMERA_RETRY_MIN_MS
    @Volatile private var cameraDestroying = false
    private var detectionGeneration = 0L
    private var camBitmaps: Array<Bitmap>? = null
    private var camBitmapToggle = 0
    private var camArgb = IntArray(0)
    private var fallbackMosaicBitmap: Bitmap? = null
    private var fallbackMosaicArgb = IntArray(0)
    private var lastFallbackMosaicMs = -66L
    private var lastAnalysisMap: CameraMap? = null
    private var lastAnalysisFeed: CameraFeedMode? = null
    private var farTileBitmap: Bitmap? = null
    private var farTileArgb = IntArray(0)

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
                    glEngine.setScreenOff(true)
                    if (cameraMode && cameraDevice != null) {
                        handler.post {
                            log("cam yield reason=screen-off")
                            closeCameraPipeline()
                            DetectGate.source = AdasSource.CAMERA_YIELDED
                            DetectionBus.publish(detectionGeneration, null)
                        }
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOff = false
                    glEngine.setScreenOff(false)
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
        detectionGeneration = DetectionBus.beginSession()
        thread = HandlerThread("detect").also { it.start() }
        handler = Handler(thread!!.looper)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenReceiverRegistered = true
        // ponytail: single-entry-point for all Camera2 release callers (turn signal, 360, R, pause).
        CameraPreviewBridge.yieldCamera2 = ::yieldCamera2Impl
        glEngine.setScreenOff(false)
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
            if (!projectionRequested) {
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
        glEngine.setCameraYielded(true)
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
        if (cameraDestroying || !cameraMode) return
        handler.removeCallbacks(cameraRetryRunnable)
        DetectionBus.publish(detectionGeneration, null)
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
        val generation = ++sourceGeneration
        projectionRequested = false
        removeProjectionOverlay("switch-camera")
        val alreadyLive = cameraMode && cameraDevice != null && DetectGate.source == AdasSource.CAMERA && !forceRetry
        cameraMode = true
        previewOnlyMode = previewOnly
        cameraRetryMs = CAMERA_RETRY_MIN_MS
        if (!previewOnly) {
            DetectGate.live = true
        }
        if (!alreadyLive) {
            DetectGate.source = AdasSource.CAMERA_OPENING
        }
        serviceScope.launch(Dispatchers.IO) { loadIviCameraMapOnce(appLog) }
        handler.post {
            if (cameraDestroying || generation != sourceGeneration) return@post
            stopProjectionPipeline()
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
        if (projection == null && virtualDisplay == null) return
        val vd = virtualDisplay
        val proj = projection
        val projCb = projectionCallback
        virtualDisplay = null
        projection = null
        projectionCallback = null
        val reader = imageReader
        imageReader = null
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        try { vd?.release() } catch (_: Throwable) {}
        if (proj != null && projCb != null) {
            try { proj.unregisterCallback(projCb) } catch (_: Throwable) {}
        }
        try { proj?.stop() } catch (_: Throwable) {}
        DetectionBus.publish(detectionGeneration, null)
    }

    private fun removeProjectionOverlay(reason: String) {
        val view = overlay ?: return
        overlay = null
        OverlayWindow.remove(applicationContext, view, ::log, reason)
    }

    @SuppressLint("MissingPermission")
    private fun openCameraOnDetectThread(trigger: String) {
        if (cameraDestroying || !cameraMode || screenOff) return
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
        val characteristics = runCatching { manager.getCameraCharacteristics(targetId) }.getOrNull()
        val fps = characteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper == 30 }?.maxByOrNull { it.lower }
        val yuvSizes = runCatching {
            val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            map?.getOutputSizes(ImageFormat.YUV_420_888)?.map { it.width to it.height }.orEmpty()
        }.getOrDefault(emptyList())
        val feedMode = CameraPreviewBridge.quadConfig.feedMode
        val displayW = resources.displayMetrics.widthPixels
        val displayH = resources.displayMetrics.heightPixels
        val (chosenSize, tileW, tileH) = pickCameraCaptureSizeForDisplayMode(yuvSizes, feedMode, displayW, displayH)
        val initialPlan = buildCameraNegotiationPlan(yuvSizes, feedMode, hasPreviewSurface = true, displayW = displayW, displayH = displayH)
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
                        tryCameraSessionPlan(device, initialPlan, attemptIdx = 0, fps = fps)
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

    @Suppress("DEPRECATION")
    private fun tryCameraSessionPlan(
        device: CameraDevice,
        plan: List<CameraSessionAttempt>,
        attemptIdx: Int,
        fps: Range<Int>?,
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
        val preview = if (attempt.dualSurface) glEngine.prepareCameraInput(attempt.width, attempt.height)?.takeIf { it.isValid } else null
        if (attempt.dualSurface && preview == null) {
            // Surface became invalid before this attempt; skip straight to next attempt.
            tryCameraSessionPlan(device, plan, attemptIdx + 1, fps)
            return
        }

        val gen = ++sessionGen
        val oldSession = cameraSession
        cameraSession = null
        DetectGate.previewActive = false
        glEngine.setCameraStreaming(false)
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
                if (fps != null) set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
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
                        try {
                            session.setRepeatingRequest(reqBuilder.build(), null, handler)
                            DetectGate.source = AdasSource.CAMERA
                            DetectGate.previewActive = preview != null
                            glEngine.setCameraYielded(false)
                            glEngine.setCameraStreaming(preview != null)
                            log(
                                "cam started id=${device.id} step=${attemptIdx + 1}/${plan.size} " +
                                    "chosenSize=${attempt.width}x${attempt.height} surfaces=$surfaceLabel " +
                                    "detect=${CAMERA_DETECT_W}x${CAMERA_DETECT_H} " +
                                    "preview=${if (preview != null) "gl30fps" else "gl2d"} model=ssd300",
                            )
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
                                    fps,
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
                            fps,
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
                    fps,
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
        cameraOpening = false
        val ownsPreview = DetectionBus.ownsSession(detectionGeneration)
        if (ownsPreview) DetectGate.launcherHoldingCamera0 = false
        val sess = cameraSession
        val dev = cameraDevice
        val reader = imageReader
        cameraSession = null
        cameraDevice = null
        imageReader = null
        if (ownsPreview) {
            DetectGate.previewActive = false
            glEngine.setCameraStreaming(false)
        }
        runCatching { reader?.setOnImageAvailableListener(null, null) }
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

            if (!DetectGate.previewActive && glEngine.hasVisibleTargets && now - lastFallbackMosaicMs >= 66L) {
                if (uploadFallbackMosaic(image)) lastFallbackMosaicMs = now
            }
            if (previewOnlyMode || shouldPauseSurroundInference(gear, screenOff)) return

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
                bypassStaticSkip = signalChanged,
            )
        } catch (e: IllegalStateException) {
            Log.w(TAG, "camera frame dropped: ${e.message}")
        } finally {
            image.close()
        }
    }

    private fun uploadFallbackMosaic(image: Image): Boolean {
        val planes = image.planes
        if (planes.size < 3) return false
        val width = minOf(image.width, 640)
        val height = (image.height * width / image.width).coerceAtLeast(1)
        if (fallbackMosaicArgb.size != width * height) fallbackMosaicArgb = IntArray(width * height)
        val bitmap = fallbackMosaicBitmap?.takeIf { it.width == width && it.height == height }
            ?: createBitmap(width, height).also {
                fallbackMosaicBitmap?.recycle()
                fallbackMosaicBitmap = it
            }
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
            dstW = width,
            dstH = height,
            outArgb = fallbackMosaicArgb,
            outLuma = null,
        )
        bitmap.setPixels(fallbackMosaicArgb, 0, width, 0, 0, width, height)
        return glEngine.uploadFallbackMosaic(bitmap)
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

        publishFrame(Frame(
            bitmap = null,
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
        ))
        frames++
        lastObjs = lastFrontScene.tracks.size + lastLeftTracks.size + lastRightTracks.size + lastRearTracks.size
        laneShown = lastFrontLane != null
    }

    private fun publishFrame(frame: Frame) {
        if (!cameraDestroying) DetectionBus.publish(detectionGeneration, frame)
    }

    private fun start(resultCode: Int, data: Intent, trigger: String): Boolean {
        if (projectionRequested) {
            log("cap start ignored trigger=$trigger already live")
            return true
        }
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return false
        val generation = ++sourceGeneration
        projectionRequested = true
        cameraMode = false
        DetectGate.live = true
        DetectGate.source = AdasSource.SCREEN
        overlay = OverlayWindow.add(this, ::log, trigger = trigger)
        val metrics = resources.displayMetrics
        val densityDpi = metrics.densityDpi
        val widthPx = metrics.widthPixels
        val heightPx = metrics.heightPixels
        handler.post {
            if (cameraDestroying || generation != sourceGeneration) return@post
            handler.removeCallbacks(cameraRetryRunnable)
            handler.removeCallbacks(heartbeat)
            closeCameraPipeline()
            try {
                val capture = checkNotNull(manager.getMediaProjection(resultCode, data))
                projection = capture
                val cb = object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (generation == sourceGeneration && projection === capture) stopSelf()
                    }
                }
                projectionCallback = cb
                capture.registerCallback(cb, handler)
                val reader = ImageReader.newInstance(CAPTURE_W, CAPTURE_H, PixelFormat.RGBA_8888, 3)
                imageReader = reader
                reader.setOnImageAvailableListener({ onFrame(it) }, handler)
                if (detector == null) detector = FrameDetector(applicationContext)
                if (cameraDestroying || generation != sourceGeneration) {
                    stopProjectionPipeline()
                    return@post
                }
                virtualDisplay = checkNotNull(
                    capture.createVirtualDisplay(
                        "za002-detect", CAPTURE_W, CAPTURE_H, densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, handler,
                    ),
                )
                log("cap started display=${widthPx}x${heightPx} detect max=50m model=ssd300 trigger=$trigger")
                handler.postDelayed({ onFrame(reader) }, 120L)
                handler.postDelayed(heartbeat, DETECT_HEARTBEAT_MS)
            } catch (failure: RuntimeException) {
                log("cap projection err=${failure.javaClass.name}: ${failure.message}")
                stopProjectionPipeline()
                if (!cameraDestroying && generation == sourceGeneration) stopSelf()
            }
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
        if (cameraDestroying || cameraMode || reader !== imageReader) return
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
                    DetectionBus.publish(detectionGeneration, null)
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
        publishFrame(Frame(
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
        ))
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
        ++sourceGeneration
        cameraMode = false
        serviceScope.cancel()
        CameraPreviewBridge.yieldCamera2 = null
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        handler.removeCallbacks(heartbeat)
        handler.removeCallbacks(cameraRetryRunnable)
        removeProjectionOverlay("stop")
        if (!stopLogged) log("cap stopped why=projection ended")
        stopLogged = true
        DetectGate.live = false
        val detectThread = thread
        thread = null
        handler.post {
            try {
                warned.clear()
                stopProjectionPipeline()
                closeCameraPipeline()
                runCatching { detector?.close() }
                detector = null
                camBitmaps?.forEach { it.recycle() }
                camBitmaps = null
                fallbackMosaicBitmap?.recycle()
                fallbackMosaicBitmap = null
                farTileBitmap?.recycle()
                farTileBitmap = null
                if (DetectionBus.ownsSession(detectionGeneration)) {
                    CameraPreviewBridge.notifyCameraReleasedForStock360()
                }
            } finally {
                DetectionBus.publish(detectionGeneration, null)
                detectThread?.quitSafely()
            }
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
