package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.camera.CameraStages
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.data.speed.readMirroredSpeed
import com.magicpro97.za002launcher.domain.adas.AdasFrame
import com.magicpro97.za002launcher.domain.adas.COLLISION_TTC_S
import com.magicpro97.za002launcher.domain.adas.FarCrop
import com.magicpro97.za002launcher.domain.adas.Ghost
import com.magicpro97.za002launcher.domain.adas.LIVE_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.LaneDeparture
import com.magicpro97.za002launcher.domain.adas.LaneLevel
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.Scene
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SpeedBand
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.farCropForBand
import com.magicpro97.za002launcher.di.applicationLog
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
import com.magicpro97.za002launcher.data.readPersistedAdasEnabled
import com.magicpro97.za002launcher.data.camera.readPersistedQuadCameraPrefs
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
import com.magicpro97.za002launcher.domain.speed.adasSpeed
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.thermal.ThermalDemand
import com.magicpro97.za002launcher.thermal.ThermalDemandOwner
import com.magicpro97.za002launcher.thermal.ThermalTier
import com.magicpro97.za002launcher.thermal.inferenceGapMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton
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
@Singleton
class LauncherWindow @Inject constructor() {
    @Volatile var visible = false

    private val _foreground = MutableStateFlow(true)

    /** [visible] as state, so the driving bubble can follow the Activity foreground lifecycle. */
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    fun setForeground(value: Boolean) {
        visible = value
        _foreground.value = value
    }

    /** The app window on top of this launcher, screen px; null when no real app window is up. */
    @Volatile var appPane: Rect? = null
    @Volatile var panePackage: String? = null
}

/**
 * One analysed frame. The launcher's top-down map reads [tracks] and [lane]; ghosts, trails and
 * lane are drawn on the camera overlay. When captured from an app pane, [sourceRect] holds the
 * screen-px bounds that [bitmap] was cropped from.
 */
data class Frame(
    val bitmap: Bitmap?,
    override val tracks: List<Track>,
    val ghosts: List<Ghost>,
    val lane: LaneFit?,
    override val detectMs: Long,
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
    override val rawBoxCount: Int = 0,
    /** Number of boxes rejected by isValidBox filter in this frame. */
    override val filteredBoxCount: Int = 0,
    /** Largest box-to-frame area fraction among raw NMS detections (0..1). */
    override val maxBoxAreaFrac: Float = 0f,
    /** Top raw detection score after NMS (0..1). */
    override val topScore: Float = 0f,
    /** Pre-sorted top-4 highest-risk tracks for zero-allocation AR HUD rendering. */
    val arTracks: List<Track> = tracks
        .sortedWith(compareByDescending<Track> { it.warning.level.ordinal }.thenBy { it.warning.distanceM })
        .take(4),
    /** Pre-computed 4-way Surround ADAS snapshot (0 sorting/allocations on Compose UI thread). */
    override val surround: SurroundSnapshot = SurroundSnapshot(),
) : AdasFrame {
    override val laneLevel: LaneLevel? get() = lane?.level
    override val laneHasPair: Boolean? get() = lane?.hasPair
    val warnings: List<Warning> get() = tracks.map { it.warning }
    val scene: Scene get() = Scene(tracks, ghosts)
}

/**
 * Newest detected frame, backed by a thread-safe [StateFlow] so updates emitted from the detect
 * [HandlerThread] reliably recompose Compose UI and invalidate the overlay window.
 */
@Singleton
class DetectionBus @Inject constructor() {
    private val _frames = MutableStateFlow<Frame?>(null)
    val frames: StateFlow<Frame?> = _frames.asStateFlow()
    private val _laneDeparture = MutableStateFlow<LaneDeparture?>(null)
    internal val laneDeparture = _laneDeparture.asStateFlow()

    /** `elapsedRealtime` of the last "xe trước đã đi", 0 when there is none to show. */
    internal val leadLeftAtMs = MutableStateFlow(0L)
    private var generation = 0L

    @Synchronized
    internal fun publishLane(session: Long, departure: LaneDeparture?) {
        if (session == generation) _laneDeparture.value = departure
    }

    @Synchronized
    internal fun beginSession(): Long {
        _frames.value = null
        _laneDeparture.value = null
        leadLeftAtMs.value = 0L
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
        @Volatile internal var beforeCameraInferenceForTest: (() -> Unit)? = null
        @Volatile internal var cameraDrainsForTest = 0L
            private set
        @Volatile internal var cameraCapturesForTest = 0L
            private set
        const val ACTION_RECONCILE_CAMERA = "camera-reconcile"
        const val EXTRA_STOCK_TOKEN = "stock-token"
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
        /** Standing behind a vehicle in D: often enough to see it leave, still half the load of driving. */
        private const val LEAD_WATCH_INTERVAL_MS = 600L
        private const val MAX_WARNED_IDS = 256
        private const val FAR_TILE_PX = 300
        private const val HIGH_RES_QUAD_MIN_W = 640
        private const val HIGH_RES_QUAD_MIN_H = 360
        private const val SIDE_CAM_INTERVAL_MS = 60L
        private const val FULL_360_MAIN_INTERVAL_MS = 60L
    }

    /** The one process-wide probe log, so cap/detect lines land beside the launcher's lines once. */
    private val resourceManager by lazy { appEntryPoints().resourceManager() }
    private val appLog by lazy { this.applicationLog() }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var projectionRequested = false
    @Volatile private var sourceGeneration = 0L
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var cameraReader: ImageReader? = null
    // Owned by cameraHandler, including session callbacks and drainCamera.
    private var quadRealtime = false
    private var quadSessionStartNs = 0L
    private lateinit var cameraThread: HandlerThread
    private lateinit var cameraHandler: Handler
    private var closingCamera: CameraDevice? = null
    private var cameraLease = false
    private var reopenOnClose = false
    @Volatile private var cameraFrameEpoch = 0L
    @Volatile private var cameraCaptureAtMs = 0L
    private var cameraFallbackSeq = 0L
    private val cameraFrames = CameraFrameMailbox(::CopiedCameraFrame)
    private var cameraSampleAtNs = 0L
    private var cameraLastDrainNs = 0L
    private var cameraMaxGapNs = 0L
    private var cameraDrainCount = 0L
    private val glEngine by lazy { appEntryPoints().cameraGlEngine() }
    private val stock360 by lazy { appEntryPoints().stock360Handover() }
    private val detectionBus by lazy { appEntryPoints().detectionBus() }
    private val launcherWindow by lazy { appEntryPoints().launcherWindow() }
    private val cameraPreviewBridge by lazy { appEntryPoints().cameraPreviewBridge() }
    private val detectGate by lazy { appEntryPoints().detectGate() }
    private val gearSource by lazy { appEntryPoints().gearSource() }
    private val usbSpeed by lazy { appEntryPoints().usbSpeed() }
    private val turnSignals by lazy { appEntryPoints().turnSignals() }
    private val adasInputs by lazy { appEntryPoints().adasInputs() }
    private val overlayWindow by lazy { appEntryPoints().overlayWindow() }
    @Volatile private var cameraMode = false
    @Volatile private var previewOnlyMode = false
    @Volatile private var cameraOpening = false
    // @Volatile so the main-thread reverse fast-path can read and close them without data races.
    @Volatile private var cameraDevice: CameraDevice? = null
    @Volatile private var cameraOpenGeneration = 0L
    @Volatile private var cameraSession: CameraCaptureSession? = null
    @Volatile private var sessionGen: Long = 0L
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
    private val displayLanes = LaneStabilizer()
    private val frontLens by lazy { Vf3Fisheye() }
    private val bevLane by lazy { BevLaneTracker(frontLens) }
    private var primaryLaneFits = 0
    private var faintLaneFits = 0
    private var missedLaneFits = 0
    private var dimRearFrames = 0
    private var dimRearBoxes = 0
    private var fisheyeSample: FisheyeSample? = null
    private var rangeSample: Warning? = null
    private val fisheyeRange by lazy {
        val file = getExternalFilesDir(null)?.let { java.io.File(it, FisheyeRange.FILE_NAME) }
        val calibration = try {
            file?.takeIf { it.isFile }?.let(FisheyeRange::load).also {
                log("fisheye config=${if (it != null) "csv-override" else if (file?.exists() == true) "invalid" else "missing"}")
            }
        } catch (_: java.io.IOException) {
            log("fisheye config=unreadable")
            null
        } catch (_: SecurityException) {
            log("fisheye config=inaccessible")
            null
        }
        calibration
    }
    private val sideSignatures = LongArray(4)
    private val sideUpdatedMs = LongArray(4)
    private var lastFrontScene = Scene(emptyList(), emptyList())

    /** [lastFrontScene] with metres to show. */
    private var lastFrontShown = emptyList<Track>()
    private val frontNearHold = FrontNearHold()
    private val shownStats = ShownStats()
    private var lastLeftTracks: List<Track> = emptyList()
    private var lastRightTracks: List<Track> = emptyList()
    private var lastRearTracks: List<Track> = emptyList()

    /** Last reverse frame as published (capped) and as measured. Detect thread only. */
    private var reverseFrame: Pair<Frame, Frame>? = null
    private val rearNearHold = RearNearHold()
    private val reverseLog = ReverseAnalysisLog(::log)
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
    private val cameraStats = Array(SurroundSide.entries.size) { DetectionStats() }
    private var lastTiles = 0
    private var lastIncludedFar = false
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
                    if (cameraMode) yieldCamera2Impl("screen-off")
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOff = false
                    glEngine.setScreenOff(false)
                    reconcileCameraDemand(cameraPreviewBridge.cameraDemand)
                }
            }
        }
    }

    /** Per-frame work and the frame gap, both read from the last frame's measured cost. */
    private val pacer = DetectPacer()

    /** Last warn level logged per track id, so a steady object logs once, not 3x a second. */
    private val warned = HashMap<Int, WarnLevel>()
    private val laneDepartureTracker = LaneDepartureTracker()
    private val leadDeparture = LeadDeparture(::log)
    private val looks = LookStats()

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
            val surr = cameraPreviewBridge.quadConfig.let {
                it.surroundEnabled && it.feedMode == CameraFeedMode.QUAD_2X2
            }
            val range = rangeSample?.let {
                "raw=${it.rawDistanceM}/cal=${it.distanceM}/${it.fisheyeEstimate?.source ?: "BOX"}"
            } ?: "-"
            log(
                "detect frames=$frames skipped=$skipped objs=$lastObjs ids=${tracker.issuedIds} " +
                    "lane=${if (laneShown) "ok" else "off"} avgMs=$avg maxMs=$msMax tiles=$lastTiles includeFar=${lastIncludedFar} " +
                    "range=$range src=$lastSrc surr=${if (surr) "4way" else "front"} " +
                    "laneFits=$primaryLaneFits/$faintLaneFits/$missedLaneFits dimRear=$dimRearFrames/$dimRearBoxes",
            )
            if (lastSrc == "cam" && surr) {
                val map = cameraPreviewBridge.quadConfig.cameraMap
                log("ssd " + SurroundSide.entries.joinToString(" ") { side ->
                    val slot = map.slot(side.toCameraViewAngle())
                    val flips = (if (slot.flipX) "x" else "") + (if (slot.flipY) "y" else "")
                    val tracks = when (side) {
                        SurroundSide.FRONT -> lastFrontScene.tracks
                        SurroundSide.LEFT -> lastLeftTracks
                        SurroundSide.RIGHT -> lastRightTracks
                        SurroundSide.REAR -> lastRearTracks
                    }
                    "$side@${slot.quadrant}r${slot.rotationDeg}$flips=${cameraStats[side.ordinal].drain(tracks)}"
                })
            }
            if (lastSrc == "cam") {
                log("looks ${looks.drain(SystemClock.elapsedRealtime())}")
                log("shown ${shownStats.drain()}")
                log("lane why ${synchronized(laneDepartureTracker) { laneDepartureTracker.stats.drain() }}")
            }
            fisheyeSample?.let {
                val estimate = it.reading.estimate
                val status = if (estimate == null) "fallback" else "estimate"
                log("fisheye $status y=${it.y} pinholeM=${it.legacyM} valueM=${estimate?.metres} " +
                    "sigmaM=${estimate?.sigmaM} source=${estimate?.source} validity=${it.reading.validity}")
            }
            fisheyeSample = null
            rangeSample = null
            primaryLaneFits = 0
            faintLaneFits = 0
            missedLaneFits = 0
            dimRearFrames = 0
            dimRearBoxes = 0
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

    private var cameraThermalDemand: ThermalDemandOwner.Handle? = null
    @Volatile private var thermalPolicyGen = 0L
    private var thermalSkippedInferences = 0L
    private var lastThermalSummaryMs = 0L

    override fun onCreate() {
        super.onCreate()
        detectionGeneration = detectionBus.beginSession()
        thread = HandlerThread("detect").also { it.start() }
        handler = Handler(thread!!.looper)
        val processThermal = appEntryPoints().processThermalMonitor()
        cameraThermalDemand = processThermal.open(ThermalDemand.CAMERA, initial = true)
        val heat = processThermal.heat
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(heat, resourceManager.pressure) { temperature, memory ->
                maxOf(temperature, memory)
            }.collect { tier ->
                if (tier == detectGate.thermalTier.value) return@collect
                log("resource effective=$tier heat=${heat.value} memory=${resourceManager.pressure.value}")
                overlay?.invalidate()
                detectGate.thermalTier.value = tier
                if (tier == ThermalTier.SUSPENDED) {
                    thermalPolicyGen++
                    detectionBus.publish(detectionGeneration, null)
                    detectionBus.publishLane(detectionGeneration, null)
                    handler.post {
                        resetSurroundState()
                        tracker.reset()
                        laneDepartureTracker.reset()
                    }
                }
            }
        }
        serviceScope.launch {
            while (true) {
                delay(30_000)
                if (processThermal.cameraAwaitingWorker.value)
                    log("thermal monitor unavailable; camera inference remains suspended")
                if (projectionRequested && !screenOff && !gearSource.reversing &&
                    overlay?.isAttachedToWindow != true && android.provider.Settings.canDrawOverlays(this@ScreenCaptureService)
                ) {
                    removeProjectionOverlay("detached")
                    overlay = overlayWindow.add(this@ScreenCaptureService, ::log, trigger = "watchdog")
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenReceiverRegistered = true
        cameraThread = HandlerThread("camera2").also { it.start() }
        cameraHandler = Handler(cameraThread.looper)
        getSystemService(CameraManager::class.java)?.registerAvailabilityCallback(cameraAvailability, cameraHandler)
        cameraPreviewBridge.reconcileCamera = ::reconcileCameraDemand
        screenOff = getSystemService(android.os.PowerManager::class.java)?.isInteractive == false
        glEngine.setScreenOff(screenOff)
        serviceScope.launch {
            gearSource.reverseChanges.collect { reversing ->
                if (reversing) cameraHandler.post { reopenIfBusy("reverse") }
                handler.post { if (reversing) reverseLog.begin(SystemClock.elapsedRealtime()) else releaseRearCap() }
            }
        }
        serviceScope.launch {
            adasInputs.laneDriving.collect { refreshLaneDeparture(); handler.post(::refreshLead) }
        }
        serviceScope.launch {
            while (true) {
                delay(100L)
                refreshLaneDeparture()
                if (adasInputs.laneDriving.value?.speedKmh != 0) detectionBus.leadLeftAtMs.value = 0L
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
                detectGate.enabled = enabled
                val quadPrefs = applicationContext.readPersistedQuadCameraPrefs()
                cameraPreviewBridge.updateUserConfig(
                    feedMode = quadPrefs.feedMode,
                    viewAngle = quadPrefs.viewAngle,
                    surroundEnabled = quadPrefs.surroundEnabled,
                    cameraMap = quadPrefs.cameraMap,
                    bodyLines = quadPrefs.bodyLines,
                )
                val hasCam = ContextCompat.checkSelfPermission(
                    this@ScreenCaptureService,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                if (enabled && hasCam && !cameraDestroying && cameraPreviewBridge.cameraDemand == CameraDemand.FullAdas) {
                    log("cam sticky-restart restoring enabled=true")
                    if (!startCamera("sticky-restart")) {
                        detectGate.live = false
                        stopSelf()
                    }
                } else {
                    log("cam sticky-restart skipped enabled=$enabled camPerm=$hasCam")
                    stopLogged = true
                    detectGate.live = false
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
            detectGate.live = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_YIELD_FOR_STOCK_360) {
            val token = intent.getLongExtra(EXTRA_STOCK_TOKEN, 0L)
            if (stock360.isPending(token)) yieldCamera2Impl("stock-360")
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_RECONCILE_CAMERA, ACTION_START_CAMERA, ACTION_START_CAMERA_PREVIEW_ONLY, ACTION_RETRY_CAMERA -> {
                startCameraForeground()
                val demand = cameraPreviewBridge.cameraDemand
                if (intent.action == ACTION_RETRY_CAMERA && demand == CameraDemand.FullAdas) {
                    startCamera(trigger, forceRetry = true)
                } else {
                    reconcileCameraDemand(demand)
                }
                return if (demand == CameraDemand.FullAdas) START_STICKY else START_NOT_STICKY
            }
            ACTION_RELEASE_PREVIEW_ONLY -> {
                reconcileCameraDemand(cameraPreviewBridge.cameraDemand)
                return START_NOT_STICKY
            }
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
                detectGate.live = false
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun reverseAnalysis() = reverseAnalysisEnabled(
        gearSource.reversing, cameraPreviewBridge.fullScreen360Open,
        cameraPreviewBridge.fullScreen360Angle, cameraPreviewBridge.quadConfig.feedMode,
        cameraPreviewBridge.rearWatch,
    )

    private fun cameraWanted() = !cameraDestroying && cameraMode && !screenOff &&
        !stock360.blocked() && cameraPreviewBridge.cameraDemand != CameraDemand.Idle

    private val cameraRetryRunnable = Runnable { openCameraOnOwner("retry") }

    private val cameraAvailability = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) = reopenIfBusy("available")
    }

    private fun reopenIfBusy(trigger: String) {
        if (detectGate.cameraBusy.value) openCameraOnOwner(trigger)
    }

    private fun reconcileCameraDemand(demand: CameraDemand) {
        if (cameraDestroying) return
        when {
            demand == CameraDemand.Idle || screenOff || stock360.blocked() -> {
                if (cameraMode) yieldCamera2Impl("demand-idle")
            }
            else -> {
                if (projectionRequested) {
                    try {
                        startCameraForeground()
                    } catch (failure: RuntimeException) {
                        log("cam foreground failed: ${failure.javaClass.simpleName}")
                        detectGate.reportCameraError("foreground-start")
                        return
                    }
                }
                startCamera("demand", previewOnly = demand == CameraDemand.PreviewOnly)
            }
        }
    }

    private fun yieldCamera2Impl(reason: String) {
        cameraMode = false
        detectGate.live = false
        ++sourceGeneration
        cameraFrameEpoch++
        cameraCaptureAtMs = 0L
        cameraFallbackSeq = 0L
        handler.removeCallbacks(heartbeat)
        glEngine.setCameraYielded(true)
        detectGate.source = AdasSource.CAMERA_YIELDED
        cameraHandler.post {
            log("cam yield reason=$reason atNs=${SystemClock.elapsedRealtimeNanos()}")
            cameraHandler.removeCallbacks(cameraRetryRunnable)
            reopenOnClose = false
            detectGate.setCameraBusy(false)
            closeCameraPipeline()
        }
        handler.post { resetSurroundState(); detectionBus.publish(detectionGeneration, null) }
    }

    private fun startCamera(
        trigger: String,
        forceRetry: Boolean = false,
        previewOnly: Boolean = false,
    ): Boolean {
        if (stock360.blocked() || screenOff || cameraPreviewBridge.cameraDemand == CameraDemand.Idle) return true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            log("cam start fail trigger=$trigger reason=no-permission")
            detectGate.reportCameraError("no-permission")
            return false
        }
        if (cameraMode && previewOnlyMode == previewOnly && !forceRetry) return true
        val generation = ++sourceGeneration
        val alreadyCamera = cameraMode
        projectionRequested = false
        removeProjectionOverlay("switch-camera")
        cameraMode = true
        previewOnlyMode = previewOnly
        cameraFrameEpoch++
        cameraCaptureAtMs = 0L
        cameraFallbackSeq = 0L
        detectGate.setAnalysisLive(!previewOnly)
        if (!alreadyCamera) detectGate.source = AdasSource.CAMERA_OPENING
        serviceScope.launch(Dispatchers.IO) { loadIviCameraMapOnce(appLog, cameraPreviewBridge) }
        handler.post {
            if (cameraDestroying || generation != sourceGeneration) return@post
            stopProjectionPipeline()
            resetSurroundState()
            detectionBus.publish(detectionGeneration, null)
            handler.removeCallbacks(heartbeat)
            if (!previewOnlyMode) handler.postDelayed(heartbeat, DETECT_HEARTBEAT_MS)
        }
        cameraHandler.post {
            if (generation != sourceGeneration || !cameraWanted()) return@post
            cameraHandler.removeCallbacks(cameraRetryRunnable)
            cameraRetryMs = CAMERA_RETRY_MIN_MS
            if (forceRetry) closeCameraPipeline()
            openCameraOnOwner(trigger)
        }
        return true
    }

    private fun stopProjectionPipeline() {
        if (projection == null && virtualDisplay == null && imageReader == null) return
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
        detectionBus.publish(detectionGeneration, null)
    }

    private fun removeProjectionOverlay(reason: String) {
        val view = overlay ?: return
        overlay = null
        overlayWindow.remove(applicationContext, view, ::log, reason)
    }

    @SuppressLint("MissingPermission")
    private fun openCameraOnOwner(trigger: String) {
        if (!cameraWanted()) return
        if (cameraOpening || closingCamera != null) {
            reopenOnClose = true
            return
        }
        if (cameraDevice != null) return
        val manager = getSystemService(CameraManager::class.java)
        if (manager == null) {
            log("cam fail trigger=$trigger reason=no-camera-manager")
            detectGate.reportCameraError("no-manager")
            return
        }
        val ids = runCatching { manager.cameraIdList }.getOrDefault(emptyArray())
        if (ids.isEmpty()) {
            log("cam none trigger=$trigger ids=empty")
            detectGate.reportCameraError("no-camera")
            return
        }
        val candidates = ids.map { id ->
            val facing = runCatching {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ?: FACING_BACK
            }.getOrDefault(FACING_BACK)
            CameraCandidate(id, facing)
        }
        // In R a held camera is retried twice a second; the refusal line below is enough then.
        val repeat = trigger == "retry" && detectGate.cameraBusy.value
        if (!repeat) log("cam list trigger=$trigger ${candidates.joinToString(",") { "${it.id}:f${it.facing}" }}")
        val targetId = selectAdasCameraId(candidates) ?: run {
            detectGate.reportCameraError("no-id")
            return
        }
        val characteristics = runCatching { manager.getCameraCharacteristics(targetId) }.getOrNull()
        quadRealtime = runCatching {
            characteristics?.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        }.getOrDefault(false)
        val fps = characteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper == 30 }?.maxByOrNull { it.lower }
        val yuvSizes = runCatching {
            val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            map?.getOutputSizes(ImageFormat.YUV_420_888)?.map { it.width to it.height }.orEmpty()
        }.getOrDefault(emptyList())
        val feedMode = cameraPreviewBridge.quadConfig.feedMode
        val displayW = resources.displayMetrics.widthPixels
        val displayH = resources.displayMetrics.heightPixels
        val (chosenSize, tileW, tileH) = pickCameraCaptureSizeForDisplayMode(yuvSizes, feedMode, displayW, displayH)
        val initialPlan = buildCameraNegotiationPlan(yuvSizes, feedMode, hasPreviewSurface = true, displayW = displayW, displayH = displayH)
        val first = initialPlan.first()
        val availList = yuvSizes.joinToString(",") { "${it.first}x${it.second}" }
        val modeTag = if (feedMode == CameraFeedMode.QUAD_2X2) "QUAD" else "SINGLE"
        if (!repeat) log(
            "cam open id=$targetId trigger=$trigger mode=$feedMode " +
                "first=${first.width}x${first.height}:${if (first.dualSurface) "dual" else "single"} " +
                "plan=${initialPlan.size} avail=[$availList]",
        )
        val csW = chosenSize?.first ?: first.width
        val csH = chosenSize?.second ?: first.height
        if (!repeat) log("cam size=${csW}x${csH} tile=${tileW}x${tileH} mode=$modeTag")

        if (!stock360.acquireCamera()) {
            scheduleCameraRetry()
            return
        }
        cameraLease = true
        detectGate.source = AdasSource.CAMERA_OPENING
        detectGate.launcherHoldingCamera0 = targetId == "0"
        cameraOpening = true
        val generation = ++cameraOpenGeneration

        try {
            manager.openCamera(
                targetId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        cameraOpening = false
                        cameraDevice = device
                        if (generation != cameraOpenGeneration || !cameraWanted()) {
                            closeCameraPipeline()
                            return
                        }
                        reopenOnClose = false
                        detectGate.setCameraBusy(false)
                        cameraRetryMs = CAMERA_RETRY_MIN_MS
                        tryCameraSessionPlan(device, initialPlan, attemptIdx = 0, fps = fps)
                    }

                    override fun onClosed(camera: CameraDevice) {
                        if (closingCamera !== camera) return
                        closingCamera = null
                        releaseCameraLease()
                        log("cam closed id=${camera.id} gen=$generation atNs=${SystemClock.elapsedRealtimeNanos()}")
                        if (cameraDestroying) cameraThread.quitSafely()
                        else if (reopenOnClose) openCameraOnOwner("after-close")
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        fail(device, AdasSource.CAMERA_YIELDED, "evicted-by-other-app")
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        val (state, reason) = classifyCameraDeviceError(error)
                        fail(device, state, reason)
                    }

                    private fun fail(device: CameraDevice, state: AdasSource, reason: String) {
                        if (closingCamera === device) return
                        cameraOpening = false
                        cameraDevice = device
                        closeCameraPipeline()
                        if (!cameraWanted()) return
                        log("cam failure id=$targetId reason=$reason nextState=$state")
                        detectGate.setCameraBusy(state == AdasSource.CAMERA_YIELDED)
                        if (state == AdasSource.CAMERA_YIELDED) detectGate.source = state
                        else detectGate.reportCameraError(reason)
                        scheduleCameraRetry()
                    }
                },
                cameraHandler,
            )
        } catch (e: CameraAccessException) {
            cameraOpening = false
            releaseCameraLease()
            val (nextState, reason) = classifyCameraAccessError(e.reason)
            log("cam open CameraAccessException errorCode=${e.reason} reason=$reason nextState=$nextState msg=${e.message}")
            closeCameraPipeline()
            detectGate.setCameraBusy(nextState == AdasSource.CAMERA_YIELDED)
            if (nextState == AdasSource.CAMERA_YIELDED) {
                detectGate.source = AdasSource.CAMERA_YIELDED
            } else {
                detectGate.reportCameraError(reason)
            }
            scheduleCameraRetry()
        } catch (e: Throwable) {
            cameraOpening = false
            releaseCameraLease()
            log("cam open exception ${e.javaClass.simpleName}: ${e.message} nextState=CAMERA_ERROR")
            closeCameraPipeline()
            detectGate.setCameraBusy(false)
            detectGate.reportCameraError(e.javaClass.simpleName)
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
        if (cameraDestroying || !cameraWanted() || cameraDevice !== device) return
        if (attemptIdx >= plan.size) {
            log("cam configure exhausted id=${device.id} attempts=${plan.size} nextState=CAMERA_ERROR")
            closeCameraPipeline()
            detectGate.reportCameraError("config-failed")
            scheduleCameraRetry()
            return
        }
        val attempt = plan[attemptIdx]
        if (attempt.dualSurface) {
            val generation = cameraOpenGeneration
            glEngine.prepareCameraInput(attempt.width, attempt.height) { surface ->
                cameraHandler.post {
                    if (!cameraWanted() || generation != cameraOpenGeneration || cameraDevice !== device) return@post
                    if (surface?.isValid == true) configureCameraSession(device, plan, attemptIdx, fps, surface)
                    else tryCameraSessionPlan(device, plan, attemptIdx + 1, fps)
                }
            }
        } else {
            configureCameraSession(device, plan, attemptIdx, fps, null)
        }
    }

    @Suppress("DEPRECATION")
    private fun configureCameraSession(
        device: CameraDevice,
        plan: List<CameraSessionAttempt>,
        attemptIdx: Int,
        fps: Range<Int>?,
        preview: android.view.Surface?,
    ) {
        val attempt = plan[attemptIdx]
        val gen = ++sessionGen
        quadSessionStartNs = 0L
        val oldSession = cameraSession
        cameraSession = null
        detectGate.previewActive = false
        glEngine.setCameraStreaming(false)
        try { oldSession?.close() } catch (_: Throwable) {}

        val existingReader = cameraReader
        val reader = if (existingReader != null && existingReader.width == attempt.width && existingReader.height == attempt.height) {
            existingReader
        } else {
            existingReader?.setOnImageAvailableListener(null, null)
            try { existingReader?.close() } catch (_: Throwable) {}
            ImageReader.newInstance(attempt.width, attempt.height, ImageFormat.YUV_420_888, 3).also {
                cameraReader = it
                it.setOnImageAvailableListener({ r -> drainCamera(r) }, cameraHandler)
            }
        }
        cameraPreviewBridge.updateCameraSize(attempt.width, attempt.height)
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
                        if (!cameraWanted() || cameraDevice !== device || gen != sessionGen) {
                            try { session.close() } catch (_: Throwable) {}
                            return
                        }
                        cameraSession = session
                        quadSessionStartNs = SystemClock.elapsedRealtimeNanos()
                        val stages = CameraStages(quadSessionStartNs, GlTargetId.entries.size)
                        try {
                            session.setRepeatingRequest(
                                reqBuilder.build(),
                                object : CameraCaptureSession.CaptureCallback() {
                                    override fun onCaptureStarted(
                                        session: CameraCaptureSession,
                                        request: CaptureRequest,
                                        timestamp: Long,
                                        frameNumber: Long,
                                    ) {
                                        if (session !== cameraSession) return
                                        val callbackNs = SystemClock.elapsedRealtimeNanos()
                                        stages.capture.event(callbackNs)
                                        cameraCaptureAtMs = callbackNs / 1_000_000
                                        cameraCapturesForTest++
                                        if (frameNumber % 300L == 0L) {
                                            log("cam sensor frame=$frameNumber sensorNs=$timestamp atNs=${SystemClock.elapsedRealtimeNanos()}")
                                        }
                                    }
                                },
                                cameraHandler,
                            )
                            detectGate.source = AdasSource.CAMERA
                            detectGate.previewActive = preview != null
                            glEngine.setCameraYielded(false)
                            glEngine.setCameraStreaming(preview != null, realtime = quadRealtime, stages = stages)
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
                        if (!cameraWanted() || cameraDevice !== device || gen != sessionGen) return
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
                cameraHandler,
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
        if (!cameraWanted()) return
        cameraHandler.removeCallbacks(cameraRetryRunnable)
        cameraHandler.postDelayed(
            cameraRetryRunnable,
            cameraRetryDelayMs(detectGate.cameraBusy.value, gearSource.reversing, cameraRetryMs),
        )
        cameraRetryMs = (cameraRetryMs * 2).coerceAtMost(CAMERA_RETRY_MAX_MS)
    }

    private fun releaseCameraLease() {
        if (!cameraLease) return
        cameraLease = false
        if (detectionBus.ownsSession(detectionGeneration)) detectGate.launcherHoldingCamera0 = false
        stock360.releaseCamera()
    }

    private fun closeCameraPipeline() {
        cameraOpenGeneration++
        sessionGen++
        val sess = cameraSession
        val dev = cameraDevice
        val reader = cameraReader
        cameraSession = null
        cameraDevice = null
        cameraReader = null
        cameraFrames.clear()
        if (detectionBus.ownsSession(detectionGeneration)) {
            detectGate.previewActive = false
            glEngine.setCameraStreaming(false)
        }
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { sess?.abortCaptures() }
        runCatching { sess?.close() }
        if (dev != null) {
            closingCamera = dev
            runCatching { dev.close() }.onFailure { log("cam close failed: ${it.message}") }
        }
        runCatching { reader?.close() }
    }

    private fun resetSurroundState() {
        cameraStats.forEach { it.drain() }
        tracker.reset()
        leftTracker.reset()
        rightTracker.reset()
        rearTracker.reset()
        rearNearHold.reset()
        lanes.reset()
        displayLanes.reset()
        bevLane.reset()
        fisheyeSample = null
        rangeSample = null
        synchronized(laneDepartureTracker) {
            laneDepartureTracker.reset()
            detectionBus.publishLane(detectionGeneration, null)
        }
        surroundScheduler.reset()
        sideSignatures.fill(0L)
        sideUpdatedMs.fill(0L)
        lastFrontScene = Scene(emptyList(), emptyList())
        lastFrontShown = emptyList()
        frontNearHold.reset()
        lastLeftTracks = emptyList()
        lastRightTracks = emptyList()
        lastRearTracks = emptyList()
        lastFrontLane = null
        lastSignalBits = 0
        leadDeparture.reset()
        looks.reset()
    }

    private fun resetSecondarySurroundState() {
        cameraStats.forEach { it.drain() }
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

    private class CopiedPlane {
        var buffer: java.nio.ByteBuffer = java.nio.ByteBuffer.allocateDirect(0)
        var rowStride = 0
        var pixelStride = 0

        fun copy(plane: Image.Plane) {
            val source = plane.buffer
            if (buffer.capacity() < source.remaining()) {
                buffer = java.nio.ByteBuffer.allocateDirect(source.remaining())
            }
            buffer.clear()
            buffer.put(source).flip()
            rowStride = plane.rowStride
            pixelStride = plane.pixelStride
        }
    }

    private class CopiedCameraFrame {
        val planes = Array(3) { CopiedPlane() }
        var width = 0
        var height = 0
        var receivedAtMs = 0L
        var epoch = 0L
        var sequence = 0L
        var generation = 0L
        var config: QuadCameraConfig? = null
    }

    private val consumeCameraFrames = object : Runnable {
        override fun run() {
            if (cameraFrames.take(::onCameraFrame)) handler.post(this)
        }
    }

    private val parkQuad by lazy {
        val driving = appEntryPoints().drivingLock().driving
        ParkQuadCapture(applicationContext, serviceScope, { driving.value },
            { cameraPreviewBridge.quadConfig }, { sessionGen },
            { cameraWanted() && !gearSource.reversing &&
                detectGate.thermalTier.value == ThermalTier.NORMAL }, ::log)
    }

    private fun drainCamera(reader: ImageReader) {
        if (reader !== cameraReader) return
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtimeNanos()
        try {
            parkQuad.offer(image, now, quadRealtime, quadSessionStartNs)
        } catch (_: RuntimeException) {
            // Optional calibration must not interrupt camera drain or normal image ownership.
        }
        val previous = cameraLastDrainNs
        cameraLastDrainNs = now
        if (previous != 0L) cameraMaxGapNs = maxOf(cameraMaxGapNs, now - previous)
        cameraDrainCount++
        cameraDrainsForTest++
        if (cameraDrainCount % 300L == 0L) {
            log("cam cadence drain=$cameraDrainCount atNs=$now maxGapNs=$cameraMaxGapNs drops=${cameraFrames.drops}")
            cameraMaxGapNs = 0L
        }
        val thermalSuspendedOesLive = detectGate.previewActive && detectGate.thermalTier.value == ThermalTier.SUSPENDED
        val reverse = reverseAnalysis()
        if (!cameraWanted() || (detectGate.previewActive && previewOnlyMode && !reverse) || thermalSuspendedOesLive ||
            image.planes.size < 3 ||
            now - cameraSampleAtNs < when {
                reverse && detectGate.previewActive -> REVERSE_INTERVAL_MS * 1_000_000L
                previewOnlyMode -> 66_000_000L
                detectGate.previewActive && detectGate.thermalTier.value == ThermalTier.REDUCED -> 200_000_000L
                else -> 30_000_000L
            }
        ) {
            if (thermalSuspendedOesLive) recordThermalSkip(now / 1_000_000L, detectGate.thermalTier.value, "oes-live")
            image.close()
            return
        }
        cameraSampleAtNs = now
        val schedule = try {
            cameraFrames.offer { frame ->
                try {
                    frame.width = image.width
                    frame.height = image.height
                    frame.receivedAtMs = now / 1_000_000L
                    frame.epoch = cameraFrameEpoch
                    frame.sequence = ++cameraFallbackSeq
                    frame.generation = cameraOpenGeneration
                    frame.config = cameraPreviewBridge.quadConfig
                    val planes = image.planes
                    frame.planes.forEachIndexed { index, plane -> plane.copy(planes[index]) }
                } finally {
                    image.close()
                }
            }
        } catch (failure: RuntimeException) {
            log("cam copy dropped: ${failure.javaClass.simpleName}")
            false
        }
        if (schedule) handler.post(consumeCameraFrames)
    }

    private fun onCameraFrame(image: CopiedCameraFrame) {
        if (!cameraWanted() || image.epoch != cameraFrameEpoch || image.generation != cameraOpenGeneration ||
            image.config != cameraPreviewBridge.quadConfig) return
        try {
            val gear = gearSource.gear
            val now = SystemClock.elapsedRealtime()
            val quadConfig = image.config ?: return

            if (!detectGate.previewActive && glEngine.hasVisibleTargets && now - lastFallbackMosaicMs >= 66L) {
                if (uploadFallbackMosaic(image)) lastFallbackMosaicMs = now
            }
            val reverse = reverseAnalysis()
            if (!reverse && (previewOnlyMode || gearSource.reversing || shouldPauseSurroundInference(gear, screenOff))) return

            val liveSpeed = usbSpeed.kmh.value
            val minGapMs = if (reverse) REVERSE_INTERVAL_MS else if (liveSpeed != null && liveSpeed == 0) {
                if (zeroSpeedSinceMs == 0L) zeroSpeedSinceMs = now
                if (now - zeroSpeedSinceMs >= IDLE_ZERO_SPEED_DELAY_MS) {
                    maxOf(pacer.intervalMs, if (leadDeparture.watching) LEAD_WATCH_INTERVAL_MS else IDLE_ZERO_SPEED_INTERVAL_MS)
                } else {
                    pacer.intervalMs
                }
            } else {
                zeroSpeedSinceMs = 0L
                pacer.intervalMs
            }
            val thermalTier = detectGate.thermalTier.value
            val thermalGapMs = thermalTier.inferenceGapMs(minGapMs)
            if (now - lastDetectMs < thermalGapMs) {
                if (thermalTier != ThermalTier.NORMAL) recordThermalSkip(now, thermalTier, "cam")
                return
            }
            val policyGen = thermalPolicyGen
            if (detector == null) detector = FrameDetector(applicationContext)
            val planes = image.planes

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

            val speedKmh = adasSpeed(liveSpeed) { readMirroredSpeed() }?.toFloat()
            val leftSig = turnSignals.left.value
            val rightSig = turnSignals.right.value
            val signalBits = (if (leftSig) 1 else 0) or (if (rightSig) 2 else 0)
            val signalChanged = signalBits != lastSignalBits
            lastSignalBits = signalBits

            val frontMaxLevel = lastFrontScene.tracks.maxOfOrNull { it.warning.level } ?: WarnLevel.NONE
            val side = if (reverse) SurroundSide.REAR else surroundScheduler.nextSide(
                surroundEnabled = quadConfig.surroundEnabled,
                feedMode = quadConfig.feedMode,
                frontLevel = frontMaxLevel,
                leftSignal = leftSig,
                rightSignal = rightSig,
                speedKmh = speedKmh,
                nowMs = now,
                imminent = lastFrontScene.tracks.any {
                    it.warning.level == WarnLevel.RED && !it.warning.blind && (it.warning.ttcS ?: 9f) <= COLLISION_TTC_S
                },
            )
            val sideMapping = quadConfig.analysisMapping(side)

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
            val includeFar = shouldIncludeFarTile(side, frontFrames, pacer) || side == SurroundSide.FRONT && leadDeparture.watching

            // When the Camera2 front quadrant has >= 640×360 native pixels, extract the far tile
            // straight from raw YUV (rotated & flipped upright) so distant highway vehicles stay above the
            // 21 px SSD300 readability floor instead of suffering a double downscale.
            var nativeFarBitmap: Bitmap? = null
            var nativeFarRoi: Roi? = null
            if (side == SurroundSide.FRONT && includeFar) {
                val quadW = image.width * sideMapping.roi.width
                val quadH = image.height * sideMapping.roi.height
                if (quadW >= HIGH_RES_QUAD_MIN_W && quadH >= HIGH_RES_QUAD_MIN_H) {
                    val fRoi = cameraFarRoi(dstW, dstH, crop.widthPx, quadConfig.cameraMap.slot(CameraViewAngle.FRONT))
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
                bodyLine = if (quadConfig.feedMode == CameraFeedMode.QUAD_2X2)
                    quadConfig.bodyLines[side.toCameraViewAngle()] else null,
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
                bypassStaticSkip = reverse || signalChanged,
                reverse = reverse,
                epoch = image.epoch,
                config = quadConfig,
                frameAtMs = image.receivedAtMs,
                policyGen = policyGen,
            )
        } catch (e: IllegalStateException) {
            Log.w(TAG, "camera frame dropped: ${e.message}")
        }
    }

    private fun uploadFallbackMosaic(image: CopiedCameraFrame): Boolean {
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
        return glEngine.uploadFallbackMosaic(bitmap, image.epoch, image.sequence)
    }

    private fun runSurroundCameraInference(
        bodyLine: BodyLine?,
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
        epoch: Long,
        config: QuadCameraConfig,
        frameAtMs: Long,
        reverse: Boolean = false,
        policyGen: Long = thermalPolicyGen,
    ) {
        val sideIdx = side.ordinal
        val sig = signature(luma, bitmap.width, bitmap.height)
        val previousSignature = sideSignatures[sideIdx]
        if (!bypassStaticSkip && sig == previousSignature) {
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
        if (com.magicpro97.za002launcher.BuildConfig.DEBUG) beforeCameraInferenceForTest?.invoke()
        val dimRear = side == SurroundSide.REAR && isDimRearFrame(luma, bitmap.width, bitmap.height)
        val frontSlot = config.cameraMap.slot(CameraViewAngle.FRONT)
        val quadFront = side == SurroundSide.FRONT && config.feedMode == CameraFeedMode.QUAD_2X2
        val frontRange = if (quadFront) fisheyeRange?.takeIf { it.slot == frontSlot } else null
        val factoryFront = CameraMap.DEFAULT.slot(CameraViewAngle.FRONT)
        val studiedFront = CameraSlot(1, 270)
        val useBev = quadFront && (frontSlot == factoryFront || frontSlot == studiedFront)
        val useRangePose = quadFront && supportsFrontRange(frontSlot)
        val rangeLens = if (useRangePose || frontRange != null) frontLens else null
        val warnings = detector?.detect(
            frame = bitmap,
            crop = crop,
            includeFar = includeFar,
            side = side,
            farTileFrame = farTileFrame,
            farTileRoi = farTileRoi,
            rearLowLight = dimRear,
            cameraSlot = config.cameraMap.slot(side.toCameraViewAngle()),
            bodyLine = bodyLine,
            bodyTurnDeg = config.displayTurn(side),
            fisheyeRange = frontRange,
            frontLens = rangeLens,
            useDefaultFisheyePose = useRangePose,
            stats = if (reverse || config.surroundEnabled && config.feedMode == CameraFeedMode.QUAD_2X2) cameraStats[sideIdx] else null,
        ).orEmpty()

        if (epoch != cameraFrameEpoch || policyGen != thermalPolicyGen ||
            detectGate.thermalTier.value == ThermalTier.SUSPENDED ||
            config != cameraPreviewBridge.quadConfig || !cameraWanted() || reverse != reverseAnalysis()
        ) {
            if (reverse) reverseLog.drop(
                when {
                    epoch != cameraFrameEpoch -> "epoch"
                    config != cameraPreviewBridge.quadConfig -> "config"
                    !cameraWanted() -> "camera"
                    !reverseAnalysis() -> "view"
                    else -> "thermal"
                },
            )
            return
        }
        looks.look(side, now, if (side == SurroundSide.LEFT || side == SurroundSide.RIGHT) edgeLuma(luma, bitmap.width, bitmap.height) else null)
        val fw = bitmap.width.toFloat()
        val fh = bitmap.height.toFloat()
        val nearEvidence = detector?.lastNearEvidence.orEmpty()
        when (side) {
            SurroundSide.FRONT -> {
                // Pair the same hit before tracker smoothing. Keep one sample per heartbeat.
                warnings.minByOrNull { it.distanceM }?.let { rangeSample = it }
                fisheyeSample = detector?.lastFisheyeSample
                lastFrontScene = tracker.update(warnings, now, fw)
                val shown = frontNearHold.update(lastFrontScene.tracks, now, fw, speedKmh)
                shownStats.front(shown)
                lastFrontShown = shown.map { it.first }
                val rawLane = findLane(luma, bitmap.width, bitmap.height)
                val primary = lanes.update(rawLane)
                if (useBev) {
                    val driving = adasInputs.laneDriving.value?.takeIf { now - it.atMs in 0L..5_000L }
                    lastFrontLane = bevLane.update(
                        luma, bitmap.width, bitmap.height, frameAtMs,
                        parked = driving?.gear == "P",
                        moving = driving?.let { it.speedKmh > 2 },
                    )
                    when {
                        lastFrontLane?.hasPair == true -> primaryLaneFits++
                        lastFrontLane != null -> faintLaneFits++
                        else -> missedLaneFits++
                    }
                } else if (config.feedMode == CameraFeedMode.QUAD_2X2) {
                    val faint = if (rawLane == null) findFaintLane(luma, bitmap.width, bitmap.height) else null
                    val display = displayLanes.update(rawLane ?: faint)
                    lastFrontLane = primary ?: display
                    when {
                        rawLane != null -> primaryLaneFits++
                        faint != null -> faintLaneFits++
                        else -> missedLaneFits++
                    }
                } else {
                    lastFrontLane = primary
                }
                if (sig != previousSignature) updateLaneDeparture(rawLane, primary, frameAtMs, epoch)
                refreshLead()
                if (quadFront && leadDeparture.look(now, warnings, fw)) detectionBus.leadLeftAtMs.value = now
                lastFrontRangeM = crop.distanceM
                frontFrames++
                logRange(speedKmh, crop)
                logWarnings(lastFrontShown)
            }
            SurroundSide.LEFT -> {
                lastLeftTracks = leftTracker.update(warnings, now, fw, nearEvidence).tracks
            }
            SurroundSide.RIGHT -> {
                lastRightTracks = rightTracker.update(warnings, now, fw, nearEvidence).tracks
            }
            SurroundSide.REAR -> {
                if (dimRear) {
                    dimRearFrames++
                    dimRearBoxes += warnings.count { it.confidence < NEAR_THRESHOLD }
                }
                lastRearTracks = rearTracker.update(warnings, now, fw, nearEvidence).tracks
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
        lastIncludedFar = detector?.lastIncludedFar == true
        lastSrc = "cam"

        // Cap only the report. lastRearTracks and the tracker keep the original distances.
        val rearTracks = if (reverse) rearNearHold.update(lastRearTracks, now, fw) else lastRearTracks
        val rearReports = rearTracks.rearReports(reversing = reverse)
        if (reverse) {
            fun rearFrame(tracks: List<Track>): Frame {
                val risk = evaluateSideRisk(SurroundSide.REAR, tracks, now)
                return Frame(
                    bitmap = null, tracks = emptyList(), ghosts = emptyList(), lane = null,
                    detectMs = detectMs, capturedAtMs = now, frameWidth = bitmap.width, frameHeight = bitmap.height,
                    surround = SurroundSnapshot(rear = risk, highestRiskSide = SurroundSide.REAR, highestRiskLevel = risk.level),
                )
            }
            val capped = rearFrame(rearReports)
            reverseFrame = capped to rearFrame(lastRearTracks)
            publishFrame(capped, reverse = true)
            reverseLog.frame(now, detectMs, capped.surround.rear, rearNearHold.holding) {
                cameraStats[sideIdx].drain(lastRearTracks)
            }
            return
        }

        val frontSummary = evaluateSideRisk(
            side = SurroundSide.FRONT,
            tracks = lastFrontShown,
            updatedAtMs = sideUpdatedMs[SurroundSide.FRONT.ordinal],
        )
        val leftSummary = evaluateSideRisk(
            side = SurroundSide.LEFT,
            tracks = lastLeftTracks,
            updatedAtMs = sideUpdatedMs[SurroundSide.LEFT.ordinal],
            signalActive = leftSig,
            wasNear = sideLogged[SurroundSide.LEFT.ordinal] != null,
        ).turned(config.displayTurn(SurroundSide.LEFT), fw, fh)
        val rightSummary = evaluateSideRisk(
            side = SurroundSide.RIGHT,
            tracks = lastRightTracks,
            updatedAtMs = sideUpdatedMs[SurroundSide.RIGHT.ordinal],
            signalActive = rightSig,
            wasNear = sideLogged[SurroundSide.RIGHT.ordinal] != null,
        ).turned(config.displayTurn(SurroundSide.RIGHT), fw, fh)
        logSides(leftSummary, rightSummary)
        listOf(leftSummary, rightSummary).firstOrNull { it.side == side }?.farRawM?.let { shownStats.far(side.name, it) }
        val rearSummary = evaluateSideRisk(
            side = SurroundSide.REAR,
            tracks = rearReports,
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

        if (epoch != cameraFrameEpoch || policyGen != thermalPolicyGen ||
            detectGate.thermalTier.value == ThermalTier.SUSPENDED
        ) return
        publishFrame(Frame(
            bitmap = null,
            tracks = lastFrontShown,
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

    private fun recordThermalSkip(nowMs: Long, tier: ThermalTier, branch: String) {
        thermalSkippedInferences++
        if (lastThermalSummaryMs == 0L || nowMs - lastThermalSummaryMs >= 60_000L) {
            lastThermalSummaryMs = nowMs
            log(
                "thermal summary tier=$tier branch=$branch skipped=$thermalSkippedInferences " +
                    "pacerMs=${pacer.intervalMs} previewPresents=${glEngine.presentedFrames}",
            )
        }
    }

    /** The bus holds its last frame, so leaving R must replace a capped one still on it. */
    private fun releaseRearCap() {
        rearNearHold.reset()
        reverseLog.end(
            SystemClock.elapsedRealtime(),
            "open=${cameraPreviewBridge.fullScreen360Open} angle=${cameraPreviewBridge.fullScreen360Angle} " +
                "feed=${cameraPreviewBridge.quadConfig.feedMode} tier=${detectGate.thermalTier.value}",
        )
        val (capped, original) = reverseFrame ?: return
        reverseFrame = null
        if (detectionBus.latest === capped) detectionBus.publish(detectionGeneration, original)
    }

    private fun publishFrame(frame: Frame, reverse: Boolean = false) {
        if (reverse && !reverseAnalysis()) return
        if (!cameraDestroying && (!cameraMode || (cameraWanted() && (!previewOnlyMode || reverse)))) {
            if (detectGate.thermalTier.value != ThermalTier.SUSPENDED) detectionBus.publish(detectionGeneration, frame)
        }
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
        cameraFrameEpoch++
        cameraCaptureAtMs = 0L
        cameraFallbackSeq = 0L
        detectGate.live = true
        detectGate.source = AdasSource.SCREEN
        overlay = overlayWindow.add(this, ::log, trigger = trigger)
        val metrics = resources.displayMetrics
        val densityDpi = metrics.densityDpi
        val widthPx = metrics.widthPixels
        val heightPx = metrics.heightPixels
        handler.post {
            if (cameraDestroying || generation != sourceGeneration) return@post
            cameraHandler.post {
                cameraHandler.removeCallbacks(cameraRetryRunnable)
                closeCameraPipeline()
            }
            handler.removeCallbacks(heartbeat)
            resetSurroundState()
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

    private fun logWarnings(tracks: List<Track>) {
        for (t in tracks) {
            val w = t.warning
            if (warned[t.id] == w.level) continue
            warned[t.id] = w.level
            when {
                w.blind -> log("warn bs cam=FRONT dist=${w.distanceM.roundToInt()}")
                w.ttcS != null -> log(
                    "warn fc dist=${w.distanceM.roundToInt()} ttc=${"%.1f".format(w.ttcS)}",
                )
            }
        }
        // Prune expired track IDs so `warned` never leaks memory over 8–10 h/day driving.
        if (warned.size > tracks.size || warned.size > MAX_WARNED_IDS) {
            val it = warned.keys.iterator()
            while (it.hasNext()) {
                val id = it.next()
                if (tracks.none { t -> t.id == id }) it.remove()
            }
            if (warned.size > MAX_WARNED_IDS) warned.clear()
        }
    }

    private val sideLogged = arrayOfNulls<WarnLevel>(SurroundSide.entries.size)

    /** One line when a side warning starts, grows or ends. "warn bs" is only the corners of the FRONT picture. */
    private fun logSides(vararg sides: SideRiskSummary) {
        for (s in sides) {
            val level = s.level.takeIf { it >= WarnLevel.ORANGE }
            if (sideLogged[s.side.ordinal] == level) continue
            sideLogged[s.side.ordinal] = level
            log("warn side=${s.side} level=${level ?: "none"} dist=${s.closestRoundedM} staying=${s.staying} " +
                "what=${s.topTracks.firstOrNull()?.warning?.objectClass} " +
                "raw=${s.topTracks.firstOrNull()?.warning?.rawDistanceM?.let { "%.1f".format(it) }} farRaw=${s.farRawM?.let { "%.1f".format(it) }}")
        }
    }

    private fun laneDepartureEnabled(): Boolean =
        !cameraDestroying && !screenOff && !gearSource.reversing &&
            (projectionRequested || (cameraWanted() && !previewOnlyMode))

    private fun refreshLead() {
        if (!detectGate.leadReminder || !cameraMode || previewOnlyMode) return leadDeparture.reset()
        leadDeparture.refresh(SystemClock.elapsedRealtime(), adasInputs.laneDriving.value, gearSource.reversing)
    }

    private fun refreshLaneDeparture() = synchronized(laneDepartureTracker) {
        laneDepartureTracker.refresh(SystemClock.elapsedRealtime(), adasInputs.laneDriving.value, laneDepartureEnabled())
        detectionBus.publishLane(detectionGeneration, laneDepartureTracker.active)
    }

    private fun updateLaneDeparture(raw: LaneFit?, stable: LaneFit?, frameAt: Long, epoch: Long) {
        synchronized(laneDepartureTracker) {
            if (epoch != cameraFrameEpoch) return
            val now = SystemClock.elapsedRealtime()
            val driving = adasInputs.laneDriving.value
            val offset = raw?.offset?.takeIf { stable != null && it * stable.offset > 0f }
            val event = laneDepartureTracker.sample(now, frameAt, offset, driving,
                laneDepartureEnabled() && detectGate.thermalTier.value != ThermalTier.SUSPENDED)
            detectionBus.publishLane(detectionGeneration, laneDepartureTracker.active)
            if (event != null) {
                log("warn lane side=${event.side} off=$offset driving=$driving frameAtMs=$frameAt")
            }
        }
    }

    private fun onFrame(reader: ImageReader) {
        if (cameraDestroying || cameraMode || reader !== imageReader) return
        val image = reader.acquireLatestImage() ?: return
        try {
            if (gearSource.reversing) return  // skip ADAS inference; image closed in finally below
            val now = SystemClock.elapsedRealtime()
            // Frame gap from the last frame's cost: the reader itself fires at screen rate.
            val thermalTier = detectGate.thermalTier.value
            val thermalGapMs = thermalTier.inferenceGapMs(pacer.intervalMs)
            if (now - lastDetectMs < thermalGapMs) {
                if (thermalTier != ThermalTier.NORMAL) recordThermalSkip(now, thermalTier, "screen")
                return
            }
            // A real app window on screen is the only frame worth reading; the launcher alone is not.
            val pane = launcherWindow.appPane
            if (launcherWindow.visible && pane == null) {
                skipped++
                if (skipWhy != WHY_LAUNCHER) {
                    skipWhy = WHY_LAUNCHER
                    log("detect skip=$WHY_LAUNCHER")
                }
                // Let recent detections expire naturally instead of flash-wiping on launcher focus.
                val prev = detectionBus.latest
                if (prev != null && prev.capturedAtMs > 0L && now - prev.capturedAtMs > STALE_HOLD_MS) {
                    detectionBus.publish(detectionGeneration, null)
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
        val newPixels = signature != lastSignature
        lastSignature = signature
        val epoch = cameraFrameEpoch
        val policyGen = thermalPolicyGen
        lastDetectMs = now
        skipWhy = null

        val started = SystemClock.elapsedRealtime()
        // Prefer live VF3 USB-CAN speed; fall back to AutoCan Settings.System (ignoring static 0).
        val speedKmh = adasSpeed(usbSpeed.kmh.value) { readMirroredSpeed() }?.toFloat()
        val bandM = speedBand.update(speedKmh, now)
        val crop = farCropForBand(bandM)
        val warnings = detector?.detect(
            bitmap,
            crop = crop,
            includeFar = pacer.includeFar(frames.toLong()),
        ).orEmpty()
        if (policyGen != thermalPolicyGen || detectGate.thermalTier.value == ThermalTier.SUSPENDED) {
            if (!cameraMode && !bitmap.isRecycled) bitmap.recycle()
            return
        }
        val scene = tracker.update(warnings, now, bitmap.width.toFloat())
        val rawLane = findLane(luma, bitmap.width, bitmap.height)
        val lane = lanes.update(rawLane)
        if (newPixels) updateLaneDeparture(rawLane, lane, now, epoch)
        val detectMs = SystemClock.elapsedRealtime() - started
        pacer.onFrame(detectMs)
        // Aggregate latency into the 10 s heartbeat instead of logging & mirroring to MediaStore every frame.
        msSum += detectMs
        msCount++
        if (detectMs > msMax) msMax = detectMs
        lastTiles = detector?.lastTiles ?: 0
        lastIncludedFar = detector?.lastIncludedFar == true
        lastSrc = if (cameraMode) "cam" else "scr"
        logRange(speedKmh, crop)
        // When hardware 30 fps TextureView preview is streaming, UI never reads Frame.bitmap pixels;
        // omit bitmap reference to avoid any RenderThread/pool mutation race.
        val publishedBitmap = if (cameraMode && detectGate.previewActive) {
            null
        } else {
            publishedBitmapOverride ?: bitmap
        }
        val shown = scene.tracks.map { it.copy(warning = it.warning.copy(distanceM = it.warning.frontMetres().first)) }
        val frontSummary = evaluateSideRisk(SurroundSide.FRONT, shown, now)
        publishFrame(Frame(
            bitmap = publishedBitmap,
            tracks = shown,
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
        logWarnings(shown)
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
        cameraThermalDemand?.close()
        cameraThermalDemand = null
        detectGate.thermalTier.value = ThermalTier.NORMAL
        serviceScope.cancel()
        cameraPreviewBridge.reconcileCamera = null
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        handler.removeCallbacks(heartbeat)
        getSystemService(CameraManager::class.java)?.unregisterAvailabilityCallback(cameraAvailability)
        cameraHandler.post {
            cameraHandler.removeCallbacks(cameraRetryRunnable)
            detectGate.setCameraBusy(false)
            closeCameraPipeline()
            if (!cameraLease) cameraThread.quitSafely()
        }
        removeProjectionOverlay("stop")
        if (!stopLogged) log("cap stopped why=projection ended")
        stopLogged = true
        detectGate.live = false
        val detectThread = thread
        thread = null
        handler.post {
            try {
                warned.clear()
                stopProjectionPipeline()
                runCatching { detector?.close() }
                detector = null
                camBitmaps?.forEach { it.recycle() }
                camBitmaps = null
                fallbackMosaicBitmap?.recycle()
                fallbackMosaicBitmap = null
                farTileBitmap?.recycle()
                farTileBitmap = null
            } finally {
                detectionBus.publish(detectionGeneration, null)
                detectionBus.publishLane(detectionGeneration, null)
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
