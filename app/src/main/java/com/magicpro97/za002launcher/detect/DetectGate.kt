package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Surface
import androidx.compose.runtime.Immutable
import com.magicpro97.za002launcher.LiveCanBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Which input pipeline currently feeds [DetectionBus]. */
enum class AdasSource {
    NONE,
    CAMERA_OPENING,
    CAMERA,
    CAMERA_YIELDED,
    CAMERA_ERROR,
    SCREEN,
}

/** Visual presentation mode for the center car ADAS viewport (1-tap toggle). */
enum class AdasViewMode {
    /** Live 30 fps front-camera hardware preview with AR lane & bounding-box HUD overlay. */
    AR,

    /** Top-down speed-adaptive vehicle & lane simulation with the VF3 model. */
    SIMULATION,
}

/**
 * Thread-safe snapshot of quad-camera routing shared between UI (`TextureView` GPU Matrix),
 * `HomeViewModel` (DataStore), and `ScreenCaptureService` (`HandlerThread` YUV ROI crop) so
 * switching feed mode, 4-angle quadrant map, or camera angle takes 0 ms with zero Camera2 restarts.
 */
@Immutable
internal data class QuadCameraConfig(
    val feedMode: CameraFeedMode = CameraFeedMode.QUAD_2X2,
    val frontQuadrantOverride: CameraQuadrant? = null,
    val customQuadOrder: List<Int>? = null,
    val customQuadRotations: List<Int>? = null,
    val viewAngle: CameraViewAngle = CameraViewAngle.FRONT,
    val surroundEnabled: Boolean = true,
    val quadOrder: List<Int> = DEFAULT_QUAD_ORDER_LIST,
    /** Persisted user override: quadrant index (0-3) for the LEFT turn-signal camera; null = use quad order. */
    val turnSignalLeftCamIndex: Int? = null,
    /** Persisted user override: CW rotation in degrees for the LEFT turn-signal camera; null = use slot default. */
    val turnSignalLeftRotation: Int? = null,
    /** Persisted user override: quadrant index (0-3) for the RIGHT turn-signal camera; null = use quad order. */
    val turnSignalRightCamIndex: Int? = null,
    /** Persisted user override: CW rotation in degrees for the RIGHT turn-signal camera; null = use slot default. */
    val turnSignalRightRotation: Int? = null,
) {
    /** Active `[FRONT, REAR, LEFT, RIGHT]` quadrant permutation applied to both GPU preview and YUV AI. */
    fun effectiveQuadOrder(): List<Int> = resolveEffectiveQuadOrder(
        hardwareOrder = quadOrder,
        customOrder = customQuadOrder,
        frontQuadrantOverride = frontQuadrantOverride,
    )

    /** Active `[FRONT, REAR, LEFT, RIGHT]` clockwise rotation degrees applied to GPU preview and YUV AI. */
    fun effectiveQuadRotations(): List<Int> = resolveEffectiveQuadRotations(customQuadRotations)

    /** ROI for ADAS AI: ALWAYS the front road camera (or full frame in SINGLE_FULL). */
    fun frontRoi(): NormalizedRoi = normalizedRoi(
        feedMode = feedMode,
        angle = CameraViewAngle.FRONT,
        frontQuadrant = null,
        quadOrder = effectiveQuadOrder(),
    )

    /** Clockwise rotation in degrees for the front road ADAS camera. */
    fun frontRotationDeg(): Int = rotationForAngle(
        feedMode = feedMode,
        angle = CameraViewAngle.FRONT,
        rotations = effectiveQuadRotations(),
    )

    /** ROI for one of the 4 physical surround camera sides (`FRONT`/`LEFT`/`RIGHT`/`REAR`). */
    fun roiFor(side: SurroundSide): NormalizedRoi = normalizedRoi(
        feedMode = feedMode,
        angle = side.toCameraViewAngle(),
        frontQuadrant = null,
        quadOrder = effectiveQuadOrder(),
    )

    /** Clockwise rotation in degrees for one of the 4 physical surround camera sides. */
    fun rotationFor(side: SurroundSide): Int = rotationForAngle(
        feedMode = feedMode,
        angle = side.toCameraViewAngle(),
        rotations = effectiveQuadRotations(),
    )

    /** Source crop and CW rotation for the single AR view or one tile of the 4 Cam view. */
    fun previewMapping(angle: CameraViewAngle = viewAngle): CameraMapping = CameraMapping(
        roi = normalizedRoi(feedMode, angle, frontQuadrant = null, quadOrder = effectiveQuadOrder()),
        rotation = rotationForAngle(feedMode, angle, effectiveQuadRotations()),
    )

    fun viewRoi(): NormalizedRoi = previewMapping().roi
    fun viewRotationDeg(): Int = previewMapping().rotation
}

@Immutable
internal data class CameraMapping(val roi: NormalizedRoi, val rotation: Int) {
    fun uprightAspect(bufferWidth: Int, bufferHeight: Int): Float {
        val aspect = bufferWidth * roi.width / (bufferHeight * roi.height)
        return if (rotation == 90 || rotation == 270) 1f / aspect else aspect
    }
}

/**
 * Lightweight snapshot of 4 pre-allocated, upright-rotated surround bitmaps published at ~10 fps
 * for the car-centered `4 Cam` (`ALL_4`) viewport without opening a 3rd Camera2 hardware surface.
 */
@Immutable
internal data class QuadSurroundPreview(
    val front: Bitmap,
    val rear: Bitmap,
    val left: Bitmap,
    val right: Bitmap,
    val frameSeq: Long,
    val sourceConfig: QuadCameraConfig,
    val sourceWidth: Int,
    val sourceHeight: Int,
) {
    fun uprightAspect(angle: CameraViewAngle): Float =
        sourceConfig.previewMapping(angle).uprightAspect(sourceWidth, sourceHeight)
}

/**
 * Lightweight snapshot of one upright-rotated camera frame published via ping-pong buffers for the
 * Turn-Signal side overlay (~16 fps) or the Full-Screen 360 main viewport (~16 fps).
 */
@Immutable
internal data class SideCamPreviewFrame(
    val side: SurroundSide,
    val bitmap: Bitmap,
    val frameSeq: Long,
    val calibration: TurnCameraTrial? = null,
    val dvrLayout: Boolean = false,
) {
    fun bitmapFor(expected: SideCamOverlay): Bitmap? =
        bitmap.takeIf { calibration == null && dvrLayout == CameraPreviewBridge.turnCameraDvrLayout &&
            side == expected.toSurroundSideOrNull() && !it.isRecycled }
}

/** Identity changes with each selection, so another trial's frame cannot confirm it. */
internal class TurnCameraTrial(
    val side: SideCamOverlay,
    val dvrLayout: Boolean = false,
    /** Draft camera quadrant index (0-3) for calibration preview; null = use config default. */
    val camIndex: Int? = null,
    /** Draft clockwise rotation for calibration preview; null = use config default. */
    val rotation: Int? = null,
)

internal fun canCalibrateTurnCamera(parkedFrameAtMs: Long, nowMs: Long): Boolean =
    parkedFrameAtMs > 0L && nowMs - parkedFrameAtMs in 0L..1_000L

internal fun isParkedForTurnCamera(): Boolean =
    !LiveCanBus.reversing && canCalibrateTurnCamera(LiveCanBus.parkedFrameAtMs, SystemClock.elapsedRealtime())

/**
 * Lightweight bridge passing the launcher's live AR [android.view.TextureView] [Surface], active
 * Camera2 buffer dimensions, live [QuadCameraConfig], and Turn-Signal / Full-Screen 360 preview
 * requests into [ScreenCaptureService] without adding CameraX or Activity lifecycle coupling.
 */
internal object CameraPreviewBridge {
    @Volatile var surface: Surface? = null
        private set

    /** True while the launcher's `Cam AR` viewport is actively mounted on screen. */
    @Volatile var arModeActive: Boolean = false

    /** Active turn-signal side overlay requested by MainActivity (`NONE`, `LEFT`, or `RIGHT`). */
    @Volatile var requestedSideOverlay: SideCamOverlay = SideCamOverlay.NONE

    @Volatile var turnCameraDvrLayout: Boolean = false
    private val _turnCameraTrial = MutableStateFlow<TurnCameraTrial?>(null)
    val turnCameraTrial = _turnCameraTrial.asStateFlow()

    fun setTurnCameraTrial(trial: TurnCameraTrial?) {
        _turnCameraTrial.value = trial
    }

    /** True while the built-in Full-Screen 360 overlay is open. */
    @Volatile var fullScreen360Open: Boolean = false

    /** Currently selected large camera angle inside Full-Screen 360 (`FRONT`/`REAR`/`LEFT`/`RIGHT`). */
    @Volatile var fullScreen360Angle: CameraViewAngle = CameraViewAngle.FRONT

    /**
     * One-shot callback invoked when Camera2 finishes closing (`onClosed` or pipeline teardown)
     * in response to `ACTION_YIELD_FOR_STOCK_360` so launching `ivicar.cn.ivicaravm` never hits a
     * black screen.
     */
    @Volatile var onCameraReleasedForStock360: (() -> Unit)? = null

    fun notifyCameraReleasedForStock360() {
        val cb = onCameraReleasedForStock360
        onCameraReleasedForStock360 = null
        cb?.invoke()
    }

    private val _surroundPreview = MutableStateFlow<QuadSurroundPreview?>(null)
    val surroundPreviewFlow: StateFlow<QuadSurroundPreview?> = _surroundPreview.asStateFlow()

    fun publishSurroundPreview(preview: QuadSurroundPreview?) {
        _surroundPreview.value = preview
    }

    private val _sideCamPreview = MutableStateFlow<SideCamPreviewFrame?>(null)
    val sideCamPreviewFlow: StateFlow<SideCamPreviewFrame?> = _sideCamPreview.asStateFlow()

    fun publishSideCamPreview(frame: SideCamPreviewFrame?) {
        _sideCamPreview.value = frame
    }

    private val _fullScreen360Preview = MutableStateFlow<SideCamPreviewFrame?>(null)
    val fullScreen360PreviewFlow: StateFlow<SideCamPreviewFrame?> = _fullScreen360Preview.asStateFlow()

    fun publishFullScreen360Preview(frame: SideCamPreviewFrame?) {
        _fullScreen360Preview.value = frame
    }

    private val _cameraSize = MutableStateFlow(CAMERA_DETECT_W to CAMERA_DETECT_H)
    val cameraSizeFlow: StateFlow<Pair<Int, Int>> = _cameraSize.asStateFlow()

    var cameraWidth: Int
        get() = _cameraSize.value.first
        set(value) {
            _cameraSize.update { value to it.second }
        }

    var cameraHeight: Int
        get() = _cameraSize.value.second
        set(value) {
            _cameraSize.update { it.first to value }
        }

    fun updateCameraSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            _cameraSize.value = width to height
        }
    }

    private val _quadConfig = MutableStateFlow(QuadCameraConfig())
    val quadConfigFlow: StateFlow<QuadCameraConfig> = _quadConfig.asStateFlow()

    val quadConfig: QuadCameraConfig
        get() = _quadConfig.value

    fun updateUserConfig(
        feedMode: CameraFeedMode,
        frontQuadrantOverride: CameraQuadrant?,
        viewAngle: CameraViewAngle,
        surroundEnabled: Boolean = _quadConfig.value.surroundEnabled,
        customQuadOrder: List<Int>? = _quadConfig.value.customQuadOrder,
        customQuadRotations: List<Int>? = _quadConfig.value.customQuadRotations,
        turnSignalLeftCamIndex: Int? = _quadConfig.value.turnSignalLeftCamIndex,
        turnSignalLeftRotation: Int? = _quadConfig.value.turnSignalLeftRotation,
        turnSignalRightCamIndex: Int? = _quadConfig.value.turnSignalRightCamIndex,
        turnSignalRightRotation: Int? = _quadConfig.value.turnSignalRightRotation,
    ) {
        val cleanCustom = customQuadOrder?.takeIf(::isValidQuadOrder)
        val cleanRotations = customQuadRotations?.takeIf(::isValidQuadRotations)
        _quadConfig.update { current ->
            if (
                current.feedMode == feedMode &&
                current.frontQuadrantOverride == frontQuadrantOverride &&
                current.customQuadOrder == cleanCustom &&
                current.customQuadRotations == cleanRotations &&
                current.viewAngle == viewAngle &&
                current.surroundEnabled == surroundEnabled &&
                current.turnSignalLeftCamIndex == turnSignalLeftCamIndex &&
                current.turnSignalLeftRotation == turnSignalLeftRotation &&
                current.turnSignalRightCamIndex == turnSignalRightCamIndex &&
                current.turnSignalRightRotation == turnSignalRightRotation
            ) {
                current
            } else {
                current.copy(
                    feedMode = feedMode,
                    frontQuadrantOverride = frontQuadrantOverride,
                    customQuadOrder = cleanCustom,
                    customQuadRotations = cleanRotations,
                    viewAngle = viewAngle,
                    surroundEnabled = surroundEnabled,
                    turnSignalLeftCamIndex = turnSignalLeftCamIndex,
                    turnSignalLeftRotation = turnSignalLeftRotation,
                    turnSignalRightCamIndex = turnSignalRightCamIndex,
                    turnSignalRightRotation = turnSignalRightRotation,
                )
            }
        }
    }

    /**
     * Set by [ScreenCaptureService.onCreate]; callable from the main thread to release Camera2
     * immediately before the launcher window goes hidden. [MainActivity.onPause] calls this so any
     * OEM app opened by the head unit's MCU (turn signal, 360 cam, audio EQ, etc.) never hits
     * ERROR_CAMERA_IN_USE and shows a black screen.
     */
    @Volatile var yieldCamera2: ((reason: String) -> Unit)? = null

    @Volatile var onSurfaceChanged: (() -> Unit)? = null

    fun attach(newSurface: Surface?) {
        if (surface === newSurface) return
        surface = newSurface
        onSurfaceChanged?.invoke()
    }

    fun detach(oldSurface: Surface?) {
        if (surface !== oldSurface) return
        surface = null
        onSurfaceChanged?.invoke()
    }
}

/**
 * Process-local reactive gate for the ADAS capture service.
 *
 * The durable owner preference (`adasEnabled`) lives exclusively in Preferences DataStore
 * ([com.magicpro97.za002launcher.data.CarPrefsRepository]) and is mirrored here into [enabled]
 * so synchronous lifecycle hooks see the latest persisted state without touching SharedPreferences.
 */
internal object DetectGate {

    @Volatile
    var consent: Intent? = null

    /** In-memory mirror of DataStore's `adasEnabled` preference. */
    @Volatile
    var enabled: Boolean = false

    /**
     * True while this launcher's [ScreenCaptureService] is opening or actively holding Camera `"0"`,
     * so [com.magicpro97.za002launcher.BootHomeGuard] never confuses our own camera open with
     * stock `ivicar`'s boot-time 360 sweep.
     */
    @Volatile
    var launcherHoldingCamera0: Boolean = false

    private val _live = MutableStateFlow(false)
    val liveFlow: StateFlow<Boolean> = _live.asStateFlow()

    private val _source = MutableStateFlow(AdasSource.NONE)
    val sourceFlow: StateFlow<AdasSource> = _source.asStateFlow()

    private val _previewActive = MutableStateFlow(false)
    val previewActiveFlow: StateFlow<Boolean> = _previewActive.asStateFlow()

    private val _cameraErrorReason = MutableStateFlow<String?>(null)
    val cameraErrorReasonFlow: StateFlow<String?> = _cameraErrorReason.asStateFlow()

    var live: Boolean
        get() = _live.value
        set(value) {
            _live.value = value
            if (!value) {
                _source.value = AdasSource.NONE
                _previewActive.value = false
                _cameraErrorReason.value = null
            }
        }

    var source: AdasSource
        get() = _source.value
        set(value) {
            _source.value = value
            if (value != AdasSource.CAMERA) _previewActive.value = false
            if (value != AdasSource.CAMERA_ERROR) _cameraErrorReason.value = null
        }

    var cameraErrorReason: String?
        get() = _cameraErrorReason.value
        set(value) {
            _cameraErrorReason.value = value
        }

    fun reportCameraError(reason: String) {
        _cameraErrorReason.value = reason
        _source.value = AdasSource.CAMERA_ERROR
        _previewActive.value = false
    }

    var previewActive: Boolean
        get() = _previewActive.value
        set(value) {
            _previewActive.value = value
        }
}
