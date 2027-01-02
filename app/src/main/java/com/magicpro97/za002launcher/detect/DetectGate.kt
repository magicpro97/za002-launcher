package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraMapping
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** Which input pipeline currently feeds [DetectionBus]. */
enum class AdasSource {
    NONE,
    CAMERA_OPENING,
    CAMERA,
    CAMERA_YIELDED,
    CAMERA_ERROR,
    SCREEN,
}

/**
 * Thread-safe snapshot of quad-camera routing shared between UI (`TextureView` GPU Matrix),
 * `HomeViewModel` (DataStore), and `ScreenCaptureService` (`HandlerThread` YUV ROI crop) so
 * switching feed mode, 4-angle quadrant map, or camera angle takes 0 ms with zero Camera2 restarts.
 */
@Immutable
internal data class QuadCameraConfig(
    val feedMode: CameraFeedMode = CameraFeedMode.QUAD_2X2,
    val cameraMap: CameraMap = CameraMap.DEFAULT,
    val viewAngle: CameraViewAngle = CameraViewAngle.FRONT,
    val surroundEnabled: Boolean = true,
    val bodyLines: Map<CameraViewAngle, BodyLine> = emptyMap(),
) {
    fun effectiveQuadOrder(): List<Int> = cameraMap.order()

    fun frontRoi(): NormalizedRoi = cameraMap.normalizedRoi(feedMode, CameraViewAngle.FRONT)
    fun frontRotationDeg(): Int = cameraMap.rotationFor(feedMode, CameraViewAngle.FRONT)

    fun roiFor(side: SurroundSide): NormalizedRoi = cameraMap.normalizedRoi(feedMode, side.toCameraViewAngle())
    fun rotationFor(side: SurroundSide): Int = cameraMap.rotationFor(feedMode, side.toCameraViewAngle())
    fun flipXFor(side: SurroundSide): Boolean = cameraMap.flipXFor(feedMode, side.toCameraViewAngle())
    fun flipYFor(side: SurroundSide): Boolean = cameraMap.flipYFor(feedMode, side.toCameraViewAngle())
    fun mappingFor(side: SurroundSide): CameraMapping = cameraMap.mappingFor(feedMode, side.toCameraViewAngle())

    /** Source crop, CW rotation, and post-rotation flips for one camera or the uncropped overview. */
    fun previewMapping(angle: CameraViewAngle = viewAngle): CameraMapping =
        cameraMap.mappingFor(feedMode, angle)

    /**
     * What the detector looks at. With the ivicar quadrant layout and an unrotated FRONT and REAR the camera
     * already delivers LEFT and RIGHT upright; their 270/90 degrees only lay the picture along the car's body
     * for the driver. SSD fed that picture kept no vehicle in 776 LEFT looks on the car (2026-12-26/27).
     */
    fun analysisMapping(side: SurroundSide): CameraMapping =
        if (sidesLieAlongBody) mappingFor(side).copy(rotation = 0) else mappingFor(side)

    /** Clockwise turn from [analysisMapping] to the picture on screen, where boxes and body lines live. */
    fun displayTurn(side: SurroundSide): Int = mappingFor(side).rotation - analysisMapping(side).rotation

    private val sidesLieAlongBody: Boolean
        get() = cameraMap.slot(CameraViewAngle.FRONT) == CameraSlot(0, 0) &&
            cameraMap.slot(CameraViewAngle.REAR) == CameraSlot(1, 0) &&
            cameraMap.slot(CameraViewAngle.LEFT) == CameraSlot(2, 270) &&
            cameraMap.slot(CameraViewAngle.RIGHT) == CameraSlot(3, 90)

    fun viewMapping(): CameraMapping = previewMapping(viewAngle)
    fun viewRoi(): NormalizedRoi = viewMapping().roi
    fun viewRotationDeg(): Int = viewMapping().rotation
    fun viewFlipX(): Boolean = viewMapping().flipX
    fun viewFlipY(): Boolean = viewMapping().flipY
}

internal fun QuadCameraConfig.quadPaneAngle(position: CameraQuadrant): CameraViewAngle =
    cameraMap.angleOf(position.index)

internal fun QuadCameraConfig.full360Mapping(angle: CameraViewAngle): CameraMapping =
    previewMapping(angle.toSurroundSide().toCameraViewAngle())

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
    fun bitmapFor(expected: SideCamOverlay, turnCameraDvrLayout: Boolean): Bitmap? =
        bitmap.takeIf { calibration == null && dvrLayout == turnCameraDvrLayout &&
            side == expected.toSurroundSideOrNull() && !it.isRecycled }
}

/** Identity changes with each selection, so another trial's frame cannot confirm it. */
internal class TurnCameraTrial(
    val side: SideCamOverlay,
    val dvrLayout: Boolean = false,
    val cameraMap: CameraMap = CameraMap.DEFAULT,
)

internal fun canCalibrateTurnCamera(parkedFrameAtMs: Long, nowMs: Long): Boolean =
    parkedFrameAtMs > 0L && nowMs - parkedFrameAtMs in 0L..1_000L

internal fun isParkedForTurnCamera(gearSource: GearSource, drivingLock: DrivingLock): Boolean =
    !gearSource.reversing && canCalibrateTurnCamera(drivingLock.parkedFrameAtMs.value, SystemClock.elapsedRealtime())

/**
 * Shares active Camera2 dimensions, canonical routing, and preview requests with the service and UI.
 */
@Singleton
internal class CameraPreviewBridge @Inject constructor() {
    // Only samples from a verified hardware path may feed the driver-facing guide.
    val verifiedReverseSteering = com.magicpro97.za002launcher.ReverseSteeringSession()

    /** True while the launcher's `Cam AR` viewport is actively mounted on screen. */
    @Volatile var arModeActive: Boolean = false

    /** Atomic producer-owned overlay snapshot: a pending side request is a veto even
     * before CameraCoordinator reconciles the demand or the window is drawn. */
    internal data class OverlaySnapshot(
        val side: SideCamOverlay = SideCamOverlay.NONE, val full360: Boolean = false,
        val covered: Boolean = false, val generation: Long = 0,
    ) {
        val blocked: Boolean get() = side != SideCamOverlay.NONE || full360 || covered
    }
    private val _overlay = MutableStateFlow(OverlaySnapshot())
    val overlayChanges = _overlay.asStateFlow()

    /** Active turn-signal side overlay requested by MainActivity (`NONE`, `LEFT`, or `RIGHT`). */
    var requestedSideOverlay: SideCamOverlay
        get() = _overlay.value.side
        set(value) { _overlay.update { old ->
            if (old.side == value) old else old.copy(side = value, generation = old.generation + 1)
        } }

    @Volatile var turnCameraDvrLayout: Boolean = false
    private val _turnCameraTrial = MutableStateFlow<TurnCameraTrial?>(null)
    val turnCameraTrial = _turnCameraTrial.asStateFlow()

    fun setTurnCameraTrial(trial: TurnCameraTrial?) {
        _turnCameraTrial.value = trial
    }

    /** True while the built-in Full-Screen 360 overlay is open. */
    // Main-thread draw receipt for the reverse entry probe.
    internal var reverseDraw: String? = null

    var fullScreen360Open: Boolean
        get() = _overlay.value.full360
        set(value) { _overlay.update { old ->
            if (old.full360 == value) old else old.copy(full360 = value, generation = old.generation + 1)
        } }

    /** A camera window covers the car column of Home, so whatever moves there only takes pictures from the camera. */
    private val _homeCovered = MutableStateFlow(false)
    val homeCovered = _homeCovered.asStateFlow()
    @Synchronized fun setHomeCovered(value: Boolean) {
        _overlay.update { old ->
            if (old.covered == value) old else old.copy(covered = value, generation = old.generation + 1)
        }
        _homeCovered.value = value
    }

    /** The driver closed the rear view and is still in R: analyse and beep as if it were open. */
    @Volatile var rearWatch: Boolean = false

    /** Currently selected large camera angle inside Full-Screen 360 (`FRONT`/`REAR`/`LEFT`/`RIGHT`). */
    @Volatile var fullScreen360Angle: CameraViewAngle = CameraViewAngle.FRONT

    /** Settings requests the same quad preview from an already-running Camera2 session. */
    @Volatile var quadCalibrationPreviewOpen: Boolean = false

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
        viewAngle: CameraViewAngle,
        surroundEnabled: Boolean,
        cameraMap: CameraMap,
        bodyLines: Map<CameraViewAngle, BodyLine> = emptyMap(),
    ) {
        _quadConfig.value = QuadCameraConfig(feedMode, cameraMap, viewAngle, surroundEnabled, bodyLines)
    }

    internal data class DemandSnapshot(val demand: CameraDemand, val generation: Long)
    private val _cameraDemand = MutableStateFlow(DemandSnapshot(CameraDemand.Idle, 0))
    val cameraDemandChanges = _cameraDemand.asStateFlow()
    internal var cameraDemand: CameraDemand
        get() = _cameraDemand.value.demand
        set(value) { _cameraDemand.update { old ->
            if (old.demand == value) old else DemandSnapshot(value, old.generation + 1)
        } }
    @Volatile internal var reconcileCamera: ((CameraDemand) -> Unit)? = null


}

/**
 * Process-local reactive gate for the ADAS capture service.
 *
 * The durable owner preference (`adasEnabled`) lives exclusively in Preferences DataStore
 * ([com.magicpro97.za002launcher.data.CarPrefsRepository]) and is mirrored here into [enabled]
 * so synchronous lifecycle hooks see the latest persisted state without touching SharedPreferences.
 */
@Singleton
internal class DetectGate @Inject constructor() {

    @Volatile
    var consent: Intent? = null

    /** In-memory mirror of DataStore's `adasEnabled` preference. */
    @Volatile
    var enabled: Boolean = false

    /** In-memory mirror of the owner's "xe trước đã đi" switch. */
    @Volatile
    var leadReminder: Boolean = true

    /**
     * True while this launcher's [ScreenCaptureService] is opening or actively holding Camera `"0"`,
     * so [com.magicpro97.za002launcher.BootHomeGuard] never confuses our own camera open with
     * stock `ivicar`'s boot-time 360 sweep.
     */
    @Volatile
    var launcherHoldingCamera0: Boolean = false

    /** One atomic camera/ADAS interruption snapshot for optional engine controls.
     * Retains every actual transition even when a bool observer conflates true/false. */
    internal data class EngineInterruption(val generation: Long = 0, val mask: Int = 0) {
        val blocked: Boolean get() = mask != 0
    }
    private val _engineInterruption = MutableStateFlow(EngineInterruption())
    val engineInterruption = _engineInterruption.asStateFlow()

    // Serialize the existing Boolean publication with its interruption generation. The
    // snapshot is authoritative for engine admission, not the asynchronously read mirrors.
    @Synchronized
    private fun publishInterruption(bit: Int, value: Boolean, mirror: MutableStateFlow<Boolean>) {
        val before = _engineInterruption.value
        val mask = if (value) before.mask or bit else before.mask and bit.inv()
        if (mask == before.mask) return
        _engineInterruption.value = EngineInterruption(before.generation + 1, mask)
        mirror.value = value
    }

    private val _live = MutableStateFlow(false)
    val liveFlow: StateFlow<Boolean> = _live.asStateFlow()

    private val _source = MutableStateFlow(AdasSource.NONE)
    val sourceFlow: StateFlow<AdasSource> = _source.asStateFlow()

    internal val thermalTier = MutableStateFlow(com.magicpro97.za002launcher.thermal.ThermalTier.NORMAL)
    internal val optionalThermal = com.magicpro97.za002launcher.thermal.OptionalThermalEvidence()

    private val _previewActive = MutableStateFlow(false)
    val previewActiveFlow: StateFlow<Boolean> = _previewActive.asStateFlow()

    private val _cameraErrorReason = MutableStateFlow<String?>(null)
    val cameraErrorReasonFlow: StateFlow<String?> = _cameraErrorReason.asStateFlow()

    var live: Boolean
        get() = _live.value
        set(value) {
            publishInterruption(1, value, _live)
            if (!value) {
                _source.value = AdasSource.NONE
                previewActive = false
                _cameraErrorReason.value = null
            }
        }

    /** True while we want the camera and another app holds it, across every refused retry. */
    private val _cameraBusy = MutableStateFlow(false)
    val cameraBusy = _cameraBusy.asStateFlow()
    fun setCameraBusy(value: Boolean) = publishInterruption(4, value, _cameraBusy)

    /** Analysis mode can change while the existing Camera2 preview remains streaming. */
    fun setAnalysisLive(value: Boolean) {
        publishInterruption(1, value, _live)
    }

    var source: AdasSource
        get() = _source.value
        set(value) {
            _source.value = value
            if (value != AdasSource.CAMERA) previewActive = false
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
        previewActive = false
    }

    var previewActive: Boolean
        get() = _previewActive.value
        set(value) {
            publishInterruption(2, value, _previewActive)
        }
}
