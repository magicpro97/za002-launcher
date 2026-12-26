package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.di.applicationLog
import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.AdasAlertRateLimiter
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.magicpro97.za002launcher.R
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.magicpro97.za002launcher.camera.CameraFreshness
import com.magicpro97.za002launcher.detect.gl.CameraSignalMask
import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.unmeasuredOn
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.ui.DrivingStatusBar
import com.magicpro97.za002launcher.ui.TelemetryState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.detect.gl.CameraTargetTextureView
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.domain.CarColor
import com.magicpro97.za002launcher.detect.gl.RearFit
import com.magicpro97.za002launcher.detect.gl.rearFit
import kotlinx.coroutines.Dispatchers
import com.magicpro97.za002launcher.domain.Home
import com.magicpro97.za002launcher.ui.blue
import com.magicpro97.za002launcher.ui.swatch
import com.magicpro97.za002launcher.ui.launcherPalette
import com.magicpro97.za002launcher.paneSlotBounds
import com.magicpro97.za002launcher.ui.HomeUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Manages `TYPE_APPLICATION_OVERLAY` windows for:
 * 1. Turn-signal Side Camera Overlay (`SideCamOverlay.LEFT` / `SideCamOverlay.RIGHT`) floating
 *    cleanly above freeform pane apps (Google Maps / YouTube) without pausing or closing them.
 * 2. Built-in Full-Screen 360 Camera (`1600×720`) covering both Home and any active freeform app.
 *
 * Each window draws its Canvas HUD above one hardware-accelerated camera TextureView.
 */
internal class CameraOverlayHost(
    private val appLog: AppLog,
    private val detectionBus: DetectionBus,
    private val cameraPreviewBridge: CameraPreviewBridge,
    private val detectGate: DetectGate,
    private val context: Context,
    private val scope: CoroutineScope,
    private val onDismissTurnSignal: () -> Unit,
    private val onExpandSideToFull360: (CameraViewAngle) -> Unit,
    private val onSelectFull360Angle: (CameraViewAngle) -> Unit,
    private val uiState: StateFlow<HomeUiState>,
    private val telemetry: StateFlow<TelemetryState>,
    private val onCalibrateTile: (CameraViewAngle, QuadTileCalibration) -> Unit,
    private val onSwapTiles: (CameraViewAngle, CameraViewAngle) -> Unit = { _, _ -> },
    private val onRotateCamera: (CameraViewAngle, Int) -> Unit = { _, _ -> },
    private val onToggleFlipX: (CameraViewAngle) -> Unit = {},
    private val onToggleFlipY: (CameraViewAngle) -> Unit = {},
    private val onDismissFull360: () -> Unit,
    private val onRearTrim: (RearCameraTrim) -> Unit = {},
    private val onOpenStock360: () -> Unit,
    private val onHomeFromFull360: () -> Unit = {},
    private val onHardwareFallback: () -> Unit = {},
) {
    private val wm: WindowManager? = context.getSystemService(WindowManager::class.java)
    private var isNight: Boolean = false
    private val retry = CameraOverlayRetry()
    private var retryJob: Job? = null
    val overlayHardwareUnavailable get() = retry.hardwareUnavailable

    private var sideView: SideCamOverlayView? = null
    private var sideWindowSide: SideCamOverlay = SideCamOverlay.NONE
    private var sideCollectorJob: Job? = null

    private var full360View: FullScreen360OverlayView? = null
    private var full360CollectorJob: Job? = null
    private val openedByCar = MutableStateFlow(false)
    private var busyNote: View? = null
    private var rearTone: ToneGenerator? = null
    private val rearBeepLimiter = AdasAlertRateLimiter()

    fun clearDetachedWindows(): Boolean {
        val side = sideView?.parent == null && sideView != null
        val full = full360View?.parent == null && full360View != null
        if (side) hideSideOverlay()
        if (full) hideFull360()
        return side || full
    }

    fun canDrawOverlays(): Boolean = runCatching {
        Settings.canDrawOverlays(context)
    }.onFailure { appLog.writeProbe("cam overlay permission failed: $it") }.getOrDefault(false)

    fun requestTarget(target: GlTargetId?) {
        if (retry.select(target)) {
            retryJob?.cancel()
            retryJob = null
        }
    }

    private fun failed(target: GlTargetId, software: Boolean) {
        if (retry.fail(software)) {
            retryJob = scope.launch {
                delay(500)
                appLog.writeProbe("cam overlay retry target=$target")
                retry.resume()
                onHardwareFallback()
            }
        }
    }

    private fun onSoftwareOverlay(target: GlTargetId) {
        appLog.writeProbe("cam overlay target=$target reason=hwAccel=false after attach")
        failed(target, software = true)
        onHardwareFallback()
    }

    private fun addWindow(
        manager: WindowManager, view: View, params: WindowManager.LayoutParams, target: GlTargetId,
    ): Boolean = try {
        manager.addView(view, params)
        true
    } catch (e: RuntimeException) {
        appLog.writeProbe("cam overlay addView failed target=$target exception=$e")
        failed(target, software = false)
        false
    }

    fun setNightMode(night: Boolean) {
        if (isNight == night) return
        isNight = night
        sideView?.applyTheme(night)
        full360View?.applyTheme(night)
    }

    /**
     * Shows or updates the `TYPE_APPLICATION_OVERLAY` turn-signal side camera.
     * Returns `true` when rendered in WindowManager overlay; returns `false` if overlay permission
     * is missing so [HomeScreen] renders its Compose fallback automatically.
     */
    fun showOrUpdateSideOverlay(side: SideCamOverlay): Boolean {
        if (side == SideCamOverlay.NONE) {
            hideSideOverlay()
            return true
        }
        val manager = wm ?: return false
        if (retry.blocked || !canDrawOverlays()) {
            hideSideOverlay()
            return false
        }
        val slot = side.toPaneSlotOrNull() ?: return false
        val bounds = context.paneSlotBounds(slot)
        val params = WindowManager.LayoutParams(
            bounds.width(),
            bounds.height(),
            overlayWindowType(),
            TURN_CAM_OVERLAY_WINDOW_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bounds.left
            y = bounds.top
        }

        val existing = sideView
        if (existing != null) {
            existing.setSide(side)
            if (sideWindowSide != side) {
                sideWindowSide = side
                try { manager.updateViewLayout(existing, params) } catch (_: Throwable) {}
            }
            return true
        }

        val view = SideCamOverlayView(
            context = context,
            initialSide = side,
            isNight = isNight,
            onDismiss = onDismissTurnSignal,
            onExpand360 = { angle -> onExpandSideToFull360(angle) },
            onSoftwareRendering = { onSoftwareOverlay(GlTargetId.SIDE_CAM) },
            telemetry = telemetry,
        )
        view.setSpeedLimit(uiState.value.speedLimit)
        if (!addWindow(manager, view, params, GlTargetId.SIDE_CAM)) return false

        sideView = view
        sideWindowSide = side
        sideCollectorJob?.cancel()
        sideCollectorJob = scope.launch {
            launch {
                cameraPreviewBridge.quadConfigFlow.collect { sideView?.invalidate() }
            }
            launch {
                uiState.collect { sideView?.setSpeedLimit(it.speedLimit) }
            }
            launch {
                detectionBus.frames.collect { frame ->
                    sideView?.updateDetection(frame)
                }
            }
        }
        return true
    }

    fun hideSideOverlay() {
        sideCollectorJob?.cancel()
        sideCollectorJob = null
        sideWindowSide = SideCamOverlay.NONE
        val view = sideView ?: return
        sideView = null
        view.visibility = View.GONE
        view.clearBuffers()
        try {
            wm?.removeViewImmediate(view)
        } catch (_: Throwable) {
            try { wm?.removeView(view) } catch (_: Throwable) {}
        }
    }

    /**
     * Shows or updates the built-in Full-Screen 360 overlay (`TYPE_APPLICATION_OVERLAY`).
     * Returns `true` when shown via WindowManager; returns `false` if overlay permission is absent
     * so Compose renders its full-screen fallback automatically.
     */
    fun showOrUpdateFull360(open: Boolean, angle: CameraViewAngle, openedByCar: Boolean = false): Boolean {
        this.openedByCar.value = openedByCar
        if (!open) {
            hideFull360()
            return true
        }
        val manager = wm ?: return false
        if (retry.blocked || !canDrawOverlays()) {
            hideFull360()
            return false
        }
        val existing = full360View
        if (existing != null) {
            existing.setActiveAngle(angle)
            return true
        }
        @Suppress("DEPRECATION")
        // Keep keyboard focus in the pane while the overlay handles camera touches.
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_FULLSCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            flags,
            PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        val view = FullScreen360OverlayView(
            context = context,
            initialAngle = angle,
            isNight = isNight,
            onSelectAngle = onSelectFull360Angle,
            onClose = onDismissFull360,
            onRearTrim = onRearTrim,
            onCalibrateTile = onCalibrateTile,
            onSwapTiles = onSwapTiles,
            onRotateCamera = onRotateCamera,
            onToggleFlipX = onToggleFlipX,
            onToggleFlipY = onToggleFlipY,
            onOpenStock360 = onOpenStock360,
            onHome = onHomeFromFull360,
            onSoftwareRendering = { onSoftwareOverlay(GlTargetId.FULL360) },
            telemetry = telemetry,
        )
        view.setSpeedLimit(uiState.value.speedLimit)
        if (!addWindow(manager, view, params, GlTargetId.FULL360)) return false

        view.updateCalibration(uiState.value.quadTileCalibrations, uiState.value.quadTileInsets)
        view.updateCameraMap(cameraPreviewBridge.quadConfig.cameraMap)
        view.updateCarColor(uiState.value.carColor)
        view.updateDrivingState(uiState.value.drivingState)
        view.updateRearTrim(uiState.value.rearTrim)
        full360View = view
        full360CollectorJob?.cancel()
        full360CollectorJob = scope.launch {
            launch {
                uiState.collect {
                    view.updateCalibration(it.quadTileCalibrations, it.quadTileInsets)
                    view.updateCameraMap(it.cameraMap)
                    view.updateCarColor(it.carColor)
                    view.updateDrivingState(it.drivingState)
                    view.updateRearTrim(it.rearTrim)
                    view.setSpeedLimit(it.speedLimit)
                }
            }
            launch {
                cameraPreviewBridge.quadConfigFlow.collect { cfg ->
                    full360View?.updateCameraMap(cfg.cameraMap)
                }
            }
            launch {
                detectionBus.frames.collect { frame ->
                    full360View?.updateDetection(frame)
                    beepRear(frame)
                }
            }
            launch {
                combine(detectGate.cameraBusy, this@CameraOverlayHost.openedByCar) { busy, byCar -> busy && byCar }
                    .collect { stepAside(manager, view, it) }
            }
            launch {
                detectGate.sourceFlow.collect { source ->
                    full360View?.updateCameraSource(source)
                }
            }
        }
        return true
    }

    /**
     * While another app holds the camera our full screen would be black, and may cover the only rear picture there
     * is: that app's own. The window stays attached, so it is back at once when the camera is ours.
     */
    private fun stepAside(manager: WindowManager, view: View, aside: Boolean) {
        if (aside == (busyNote != null)) return
        appLog.writeProbe("cam overlay aside=$aside")
        view.visibility = if (aside) View.INVISIBLE else View.VISIBLE
        if (!aside) return removeBusyNote()
        val note = TextView(context).apply {
            text = context.getString(R.string.camera_busy_waiting)
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(0xCC09101E.toInt())
            setPadding(24, 12, 24, 12)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
        busyNote = note
        runCatching { manager.addView(note, params) }
            .onFailure { appLog.writeProbe("cam overlay note failed: $it") }
    }

    private fun removeBusyNote() {
        busyNote?.let { runCatching { wm?.removeViewImmediate(it) } }
        busyNote = null
    }

    /** The home screen's beeper needs live ADAS, which is off while reversing, so R beeps from here. */
    private fun beepRear(frame: Frame?) {
        if (frame == null || !context.appEntryPoints().gearSource().reversing || !uiState.value.adasAudioAlert) return
        if (!frame.surround.rear.rearBeep()) return
        if (!rearBeepLimiter.shouldBeep(AdasAlertKind.REAR_WARNING, android.os.SystemClock.elapsedRealtime())) return
        runCatching {
            val tone = rearTone ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85).also { rearTone = it }
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 240)
        }.onFailure { appLog.writeProbe("rear beep failed: $it") }
    }

    fun hideFull360() {
        full360CollectorJob?.cancel()
        full360CollectorJob = null
        rearTone?.release()
        rearTone = null
        removeBusyNote()
        val view = full360View ?: return
        full360View = null
        view.visibility = View.GONE
        view.clearBuffers()
        try {
            wm?.removeViewImmediate(view)
        } catch (_: Throwable) {
            try { wm?.removeView(view) } catch (_: Throwable) {}
        }
    }

    fun destroy() {
        requestTarget(null)
        hideSideOverlay()
        hideFull360()
    }

    private fun overlayWindowType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
}

/** One delayed retry per opening. A failed side window must never disable full 360. */
internal class CameraOverlayRetry {
    private var target: GlTargetId? = null
    private var retried = false
    var blocked = false
        private set
    var hardwareUnavailable = false
        private set

    fun select(next: GlTargetId?): Boolean {
        if (target == next) return false
        target = next
        retried = false
        resume()
        return true
    }

    fun fail(software: Boolean): Boolean {
        blocked = true
        hardwareUnavailable = software
        if (retried) return false
        retried = true
        return true
    }

    fun resume() {
        blocked = false
        hardwareUnavailable = false
    }
}

/** Dedicated lifecycle + saved-state owner for WindowManager overlay Compose layers. */
internal class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private var restored = false

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    fun attach() {
        if (!restored) {
            savedState.performAttach()
            savedState.performRestore(null)
            restored = true
        }
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun detach() {
        if (registry.currentState != Lifecycle.State.INITIALIZED && registry.currentState != Lifecycle.State.DESTROYED) {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}

/** Keeps HUD drawing and input in the overlay window above the shared GLES output. */
internal abstract class CameraHudLayout(
    context: Context,
    id: GlTargetId,
    private val telemetryFlow: StateFlow<TelemetryState>,
    onSoftwareRendering: (() -> Unit)?,
) : FrameLayout(context) {
    protected val cameraPreviewBridge = context.appEntryPoints().cameraPreviewBridge()
    val cameraTexture = CameraTargetTextureView(context, id, onSoftwareRendering = onSoftwareRendering)
    private var currentSpec: GlRenderSpec? = null
    private var overlayLifecycle: OverlayLifecycleOwner? = null
    private var limitKmh by mutableStateOf<Int?>(null)
    protected var cameraFreshness by mutableStateOf(CameraFreshness.WAITING)
        private set

    protected var drivingLocked by mutableStateOf(false)

    /** Top offset (dp) for the shared status bar: just below this host's own control bar. */
    protected open val statusBarTopDp: Int = 64

    fun setSpeedLimit(limit: Int?) {
        limitKmh = limit
    }

    private val signalMask = ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            cameraTexture.WatchFreshness {
                cameraFreshness = it
                this@CameraHudLayout.invalidate()
            }
            val telemetry by telemetryFlow.collectAsStateWithLifecycle()
            Box(Modifier.fillMaxSize()) {
                CameraSignalMask(cameraFreshness)
                DrivingStatusBar(
                    telemetry = telemetry,
                    speedLimit = limitKmh,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = statusBarTopDp.dp),
                )
                if (drivingLocked) {
                    androidx.compose.material3.Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                        color = androidx.compose.ui.graphics.Color(0xff211b15),
                        contentColor = androidx.compose.ui.graphics.Color.White,
                    ) {
                        androidx.compose.material3.Text(
                            stringResource(R.string.driving_settings_locked),
                            Modifier.padding(10.dp),
                        )
                    }
                }
            }
        }
    }
    private val hud = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawHud(canvas)
    }

    init {
        addView(cameraTexture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(signalMask, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(hud, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onAttachedToWindow() {
        val owner = OverlayLifecycleOwner().also {
            setViewTreeLifecycleOwner(it)
            setViewTreeSavedStateRegistryOwner(it)
            it.attach()
        }
        overlayLifecycle = owner
        super.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        signalMask.disposeComposition()
        super.onDetachedFromWindow()
        overlayLifecycle?.detach()
        overlayLifecycle = null
        setViewTreeLifecycleOwner(null)
        setViewTreeSavedStateRegistryOwner(null)
    }

    protected fun renderSpec(spec: GlRenderSpec) {
        if (spec == currentSpec) return
        currentSpec = spec
        cameraTexture.setRenderSpec(spec)
    }

    override fun invalidate() {
        super.invalidate()
        hud.invalidate()
    }

    protected fun signalMaskActive(): Boolean =
        cameraFreshness == CameraFreshness.WAITING || cameraFreshness == CameraFreshness.LOST

    protected abstract fun drawHud(canvas: Canvas)
}

private class CameraHudSource(bridge: CameraPreviewBridge, angle: CameraViewAngle, width: Float, height: Float) {
    private val config = bridge.quadConfig
    private val mapping = config.previewMapping(angle)
    private val sideways = mapping.rotation == 90 || mapping.rotation == 270
    private val rawW = bridge.cameraWidth * mapping.roi.width
    private val rawH = bridge.cameraHeight * mapping.roi.height
    val widthPx = if (sideways) rawH else rawW
    val heightPx = if (sideways) rawW else rawH
    val crop = CameraGlMath.computeSingleCamViewportTransform(angle, widthPx, heightPx, width, height)
}

/**
 * Zero-allocation Canvas overlay for the Left / Right Turn-Signal Side Camera (`464×660` scaled),
 * featuring a `64dp` header with `64×64 dp` touch targets (`⤢ 360`, `×`), live BSD blind-spot flashing red border & badge,
 * and AR track boxes scaled directly over the upright side-camera feed.
 */
@SuppressLint("ViewConstructor")
internal class SideCamOverlayView(
    context: Context,
    initialSide: SideCamOverlay,
    isNight: Boolean,
    private val onDismiss: () -> Unit,
    private val onExpand360: (CameraViewAngle) -> Unit,
    onSoftwareRendering: (() -> Unit)? = null,
    telemetry: StateFlow<TelemetryState>,
) : CameraHudLayout(context, GlTargetId.SIDE_CAM, telemetry, onSoftwareRendering) {

    private val density = context.resources.displayMetrics.density
    private var side: SideCamOverlay = initialSide
    private var latestDetect: Frame? = null
    private var blinkOn = true
    private val mainHandler = Handler(Looper.getMainLooper())
    private val blinkRunnable = object : Runnable {
        override fun run() {
            blinkOn = !blinkOn
            invalidate()
            mainHandler.postDelayed(this, 360L)
        }
    }

    private var bgArgb = 0xFF0A1120.toInt()
    private var headerBgArgb = 0xE60B1221.toInt()
    private var inkArgb = Color.WHITE
    private var accentArgb = 0xFF3378FF.toInt()
    private var orangeArgb = 0xFFFF9800.toInt()
    private var dangerArgb = 0xFFE53935.toInt()
    private var btnBgArgb = 0xFF1B2842.toInt()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val centerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val clipPath = Path()
    private val outerRect = RectF()
    private val expandBtnRect = RectF()
    private val closeBtnRect = RectF()
    private val badgeRect = RectF()
    private val boxRect = RectF()

    init {
        applyTheme(isNight)
    }

    fun applyTheme(night: Boolean) {
        val p = launcherPalette(night)
        bgArgb = if (night) 0xFF0A1120.toInt() else 0xFF10192A.toInt()
        headerBgArgb = if (night) 0xEB0B1221.toInt() else 0xEB152238.toInt()
        inkArgb = Color.WHITE
        accentArgb = Home.blue.toArgb()
        orangeArgb = p.amber.toArgb()
        dangerArgb = p.danger.toArgb()
        btnBgArgb = if (night) 0xFF1C2942.toInt() else 0xFF223352.toInt()
        invalidate()
    }

    fun setSide(newSide: SideCamOverlay) {
        if (side == newSide) return
        side = newSide
        invalidate()
    }

    fun updateDetection(frame: Frame?) {
        latestDetect = frame
        val risk = activeRiskSummary()
        if (risk != null && risk.level == WarnLevel.RED) {
            mainHandler.removeCallbacks(blinkRunnable)
            mainHandler.postDelayed(blinkRunnable, 360L)
        } else {
            mainHandler.removeCallbacks(blinkRunnable)
            blinkOn = true
        }
        invalidate()
    }

    fun clearBuffers() {
        mainHandler.removeCallbacks(blinkRunnable)
        latestDetect = null
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }

    private fun activeRiskSummary(): SideRiskSummary? {
        val target = side.toSurroundSideOrNull() ?: return null
        return latestDetect?.surround?.summaryFor(target)
    }

    override fun drawHud(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val corner = 18f * density
        val headerH = 64f * density
        val btnH = 64f * density
        val pad = 8f * density
        outerRect.set(0f, 0f, w, h)

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(outerRect, corner, corner, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val vidTop = headerH
        val vidH = (h - vidTop).coerceAtLeast(1f)
        val sideAngle = side.toCameraViewAngleOrNull() ?: CameraViewAngle.LEFT
        val config = cameraPreviewBridge.quadConfig
        renderSpec(GlRenderSpec(
            GlLayoutMode.SINGLE, config.feedMode, config.cameraMap, sideAngle,
            primaryRectPx = RegionRect(0f, vidTop, w, h),
            cornerRadiusPx = corner, bgArgb = 0x00000000, placeholderArgb = bgArgb,
        ))
        val source = CameraHudSource(cameraPreviewBridge, sideAngle, w, vidH)
        val tx = source.crop
        run {
            canvas.withClip(0f, vidTop, w, h) {
                // Draw live ADAS tracks for this side if present.
                val det = latestDetect
                val risk = activeRiskSummary()
                if (!signalMaskActive() && det != null && risk != null && risk.topTracks.isNotEmpty() && det.frameWidth > 0 && det.frameHeight > 0) {
                    val scaleX = (source.widthPx * tx.scale) / det.frameWidth.toFloat()
                    val scaleY = (source.heightPx * tx.scale) / det.frameHeight.toFloat()
                    strokePaint.strokeWidth = 2.5f * density
                    textPaint.textSize = 13f * density
                    for (track in risk.topTracks) {
                        val tr = track.warning
                        val col = when (tr.level) {
                            WarnLevel.RED -> dangerArgb
                            WarnLevel.ORANGE -> orangeArgb
                            else -> 0xFF4ADE80.toInt()
                        }
                        boxRect.set(
                            tx.offsetX + tr.left * scaleX,
                            vidTop + tx.offsetY + tr.top * scaleY,
                            tx.offsetX + tr.right * scaleX,
                            vidTop + tx.offsetY + tr.bottom * scaleY,
                        )
                        strokePaint.color = col
                        drawRoundRect(boxRect, 6f * density, 6f * density, strokePaint)
                        val distLabel = "${tr.distanceM.roundToInt()}m"
                        val tw = textPaint.measureText(distLabel) + 12f * density
                        val th = 22f * density
                        badgeRect.set(boxRect.left, (boxRect.top - th).coerceAtLeast(vidTop + 4f), boxRect.left + tw, (boxRect.top).coerceAtLeast(vidTop + 4f + th))
                        fillPaint.color = col
                        drawRoundRect(badgeRect, 5f * density, 5f * density, fillPaint)
                        textPaint.color = Color.WHITE
                        drawText(distLabel, badgeRect.left + 6f * density, badgeRect.bottom - 5f * density, textPaint)
                    }
                }
            }
        }

        // Top header bar (64dp with 64x64dp touch buttons)
        fillPaint.color = headerBgArgb
        canvas.drawRect(0f, 0f, w, headerH, fillPaint)

        val closeW = 64f * density
        val expandW = 96f * density
        val btnTop = (headerH - btnH) * 0.5f
        closeBtnRect.set(w - pad - closeW, btnTop, w - pad, btnTop + btnH)
        expandBtnRect.set(closeBtnRect.left - pad - expandW, btnTop, closeBtnRect.left - pad, btnTop + btnH)

        // Header title
        textPaint.color = inkArgb
        textPaint.textSize = 16f * density
        val title = if (side == SideCamOverlay.LEFT) "◀ CAM TRÁI" else "CAM PHẢI ▶"
        canvas.drawText(title, 14f * density, headerH * 0.5f + 6f * density, textPaint)

        // ⤢ 360 button
        fillPaint.color = accentArgb
        canvas.drawRoundRect(expandBtnRect, 12f * density, 12f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 14f * density
        canvas.drawText("⤢ 360", expandBtnRect.centerX(), expandBtnRect.centerY() + 5f * density, centerTextPaint)

        // × button
        fillPaint.color = btnBgArgb
        canvas.drawRoundRect(closeBtnRect, 12f * density, 12f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 20f * density
        canvas.drawText("×", closeBtnRect.centerX(), closeBtnRect.centerY() + 7f * density, centerTextPaint)

        // BSD Blind-spot alert badge & flashing border (suppressed while the signal-lost mask owns
        // the viewport — lost signal outranks any ADAS warning).
        val risk = if (signalMaskActive()) null else activeRiskSummary()
        val riskLevel = risk?.level ?: WarnLevel.NONE
        if (risk != null && riskLevel >= WarnLevel.ORANGE) {
            val isRed = riskLevel == WarnLevel.RED
            val dist = risk.closestRoundedM
            val badgeText = buildString {
                append(if (side == SideCamOverlay.LEFT) "ĐIỂM MÙ TRÁI" else "ĐIỂM MÙ PHẢI")
                if (dist != null) append(" · ${dist}m")
            }
            val badgeH = 38f * density
            val badgeW = (centerTextPaint.measureText(badgeText) + 32f * density).coerceAtMost(w - 24f * density)
            badgeRect.set((w - badgeW) * 0.5f, h - badgeH - 12f * density, (w + badgeW) * 0.5f, h - 12f * density)
            fillPaint.color = if (isRed) dangerArgb else orangeArgb
            canvas.drawRoundRect(badgeRect, 19f * density, 19f * density, fillPaint)
            centerTextPaint.color = Color.WHITE
            centerTextPaint.textSize = 15f * density
            canvas.drawText(badgeText, badgeRect.centerX(), badgeRect.centerY() + 5f * density, centerTextPaint)
        }

        canvas.restore()

        // Outer border (3dp flashing RED on critical BSD, 2.5dp ORANGE on warning, subtle accent otherwise)
        val borderColor = when {
            riskLevel == WarnLevel.RED && blinkOn -> dangerArgb
            riskLevel == WarnLevel.RED -> 0x44E53935
            riskLevel == WarnLevel.ORANGE -> orangeArgb
            else -> accentArgb
        }
        val borderW = if (riskLevel == WarnLevel.RED) 3.5f * density else 2f * density
        strokePaint.color = borderColor
        strokePaint.strokeWidth = borderW
        val inset = borderW * 0.5f
        outerRect.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(outerRect, corner, corner, strokePaint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            performClick()
            val x = event.x
            val y = event.y
            if (closeBtnRect.contains(x, y)) {
                onDismiss()
                return true
            }
            if (expandBtnRect.contains(x, y)) {
                val targetAngle = side.toCameraViewAngleOrNull() ?: CameraViewAngle.FRONT
                onExpand360(targetAngle)
                return true
            }
        }
        return true
    }
}

/** Canvas fullscreen 360 shared by the overlay window and permission fallback. */
@SuppressLint("ViewConstructor")
internal class FullScreen360OverlayView(
    context: Context,
    initialAngle: CameraViewAngle,
    isNight: Boolean,
    private val onSelectAngle: (CameraViewAngle) -> Unit,
    private val onCalibrateTile: (CameraViewAngle, QuadTileCalibration) -> Unit,
    private val onSwapTiles: (CameraViewAngle, CameraViewAngle) -> Unit = { _, _ -> },
    private val onRotateCamera: (CameraViewAngle, Int) -> Unit = { _, _ -> },
    private val onToggleFlipX: (CameraViewAngle) -> Unit = {},
    private val onToggleFlipY: (CameraViewAngle) -> Unit = {},
    private val onClose: () -> Unit,
    private val onOpenStock360: () -> Unit,
    private val onRearTrim: (RearCameraTrim) -> Unit = {},
    onSoftwareRendering: (() -> Unit)? = null,
    telemetry: StateFlow<TelemetryState>,
    private val onHome: () -> Unit = {},
) : CameraHudLayout(context, GlTargetId.FULL360, telemetry, onSoftwareRendering) {

    override val statusBarTopDp: Int = 68

    private val density = context.resources.displayMetrics.density
    private val gearSource = context.appEntryPoints().gearSource()
    private var activeAngle = initialAngle
    private var rearTrim = RearCameraTrim.ZERO
    private var rearDraft: RearCameraTrim? = null
    private var rearPending: RearCameraTrim? = null
    private var loggedReverseZoom: Boolean? = null
    private var loggedDanger: WarnLevel? = null
    private var rearHudJob: Job? = null
    private var rearFit: RearFit? = null
    private val editingRear get() = calibrating && activeAngle == CameraViewAngle.REAR

    fun updateRearTrim(trim: RearCameraTrim) {
        if (rearPending == trim) rearPending = null
        if (trim == rearTrim) return
        rearTrim = trim
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rearHudJob = CoroutineScope(Dispatchers.Main.immediate).launch {
            launch { cameraTexture.engine.fullSourceSize.collect { invalidate() } }
            launch { cameraPreviewBridge.verifiedReverseSteering.sample.collect { invalidate() } }
            launch { gearSource.reverseChanges.collect { invalidate(); syncHomeButton() } }
        }
    }
    private var latestDetect: Frame? = null
    private var cameraSource: AdasSource = AdasSource.NONE

    private var bgArgb = 0xFF080E1A.toInt()
    private var panelArgb = 0xFF121C30.toInt()
    private var inkArgb = Color.WHITE
    private var inkDimArgb = 0xFFAAB8CC.toInt()
    private var accentArgb = Home.blue.toArgb()
    private var dangerArgb = 0xFFE53935.toInt()
    private var amberArgb = 0xFFFFB300.toInt()
    private var greenArgb = 0xFF22C55E.toInt()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val centerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val tmpRect = RectF()
    private val guidePath = Path()
    private val regionPath = Path()
    private val vf3Paints = Vf3CarPaintSet()
    private var carColor: CarColor = CarColor.YELLOW
    private var quadOriginX = 0f
    private var quadOriginY = 0f
    private var quadWidth = 0f
    private var quadHeight = 0f
    private var quadLayout: QuadTwoPieceLayout? = null

    // Cached touch hit-rects updated on each layout/draw
    private val closeRect = RectF()
    private val stock360Rect = RectF()
    private val homeRect = RectF()
    private val homeLabel = context.getString(R.string.fullscreen_home_button)

    /**
     * Real [Button] instead of a Canvas-drawn hit rect so TalkBack/UIAutomator see it (role,
     * contentDescription from `fullscreen_home_button`, pressed state list) and it is hidden +
     * untouchable while [gearSource] reports reverse, exactly like the previous canvas hit rect.
     */
    private val homeButton = Button(context).apply {
        text = homeLabel
        contentDescription = homeLabel
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        setTypeface(typeface, Typeface.BOLD)
        isAllCaps = false
        minWidth = 0
        minHeight = 0
        minimumWidth = 0
        minimumHeight = 0
        setPadding(0, 0, 0, 0)
        stateListAnimator = null
        backgroundTintList = null
        isFocusable = false
        setOnClickListener { if (!gearSource.reversing) onHome() }
    }

    private fun homeButtonDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = 12f * density
        setColor(color)
    }

    private fun homeButtonBackground(): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), homeButtonDrawable(panelArgb))
        addState(intArrayOf(), homeButtonDrawable(accentArgb))
    }

    /** Home button bounds (px) for a control row [w] wide — shared with the canvas tab row. */
    private fun homeButtonBounds(w: Float, out: RectF) {
        val pad = 12f * density
        val topBarH = 68f * density
        val ctrlH = 64f * density
        val ctrlTop = (topBarH - ctrlH) * 0.5f
        val gap = 6f * density
        val closeW = minOf(118f * density, w * 0.12f)
        val stockW = minOf(148f * density, w * 0.16f)
        val calibrateW = minOf(132f * density, w * 0.15f)
        val calibrateLeft = w - pad - closeW - gap - stockW - gap - calibrateW
        val homeW = minOf(128f * density, w * 0.14f)
        val homeRight = calibrateLeft - gap
        out.set(homeRight - homeW, ctrlTop, homeRight, ctrlTop + ctrlH)
    }

    /** Keeps the real Home button in its 64 dp control-row slot and hides it while reversing. */
    private fun syncHomeButton(w: Float = width.toFloat()) {
        if (w <= 1f) return
        homeButtonBounds(w, homeRect)
        val reversing = gearSource.reversing
        homeButton.visibility = if (reversing) View.GONE else View.VISIBLE
        homeButton.isEnabled = !reversing
        val l = homeRect.left.toInt()
        val t = homeRect.top.toInt()
        val bw = homeRect.width().toInt()
        val bh = homeRect.height().toInt()
        val lp = homeButton.layoutParams as? FrameLayout.LayoutParams
            ?: FrameLayout.LayoutParams(bw, bh, Gravity.TOP or Gravity.START)
        if (lp.width == bw && lp.height == bh && lp.leftMargin == l && lp.topMargin == t) return
        lp.width = bw
        lp.height = bh
        lp.leftMargin = l
        lp.topMargin = t
        lp.gravity = Gravity.TOP or Gravity.START
        homeButton.layoutParams = lp
    }

    private val calibrateRect = RectF()
    private val railRect = RectF()
    private val rotCcwRect = RectF()
    private val rotCwRect = RectF()
    private val flipXRect = RectF()
    private val flipYRect = RectF()
    private val resetRect = RectF()
    private val doneRect = RectF()
    private val tabRects = Array(5) { RectF() }
    private var cameraMap: CameraMap = cameraPreviewBridge.quadConfig.cameraMap
    private var calibrations = QuadTileCalibration.defaults
    private var insets = emptyMap<CameraQuadrant, QuadTileInset>()
    private val pending = mutableMapOf<CameraViewAngle, QuadTileCalibration>()
    private var calibrating = false
    private var editsAllowed = false

    fun updateDrivingState(state: com.magicpro97.za002launcher.domain.DrivingState) {
        val allowed = state == com.magicpro97.za002launcher.domain.DrivingState.PARKED
        drivingLocked = !allowed
        if (allowed == editsAllowed) return
        editsAllowed = allowed
        if (!allowed) {
            calibrating = false
            selectedTile = null
            pending.clear()
            rearPending = null
            draft = null
            clearGesture()
        }
        invalidate()
    }
    private var selectedTile: CameraViewAngle? = null
    private var gesture: MotionEvent? = null
    private var draft: QuadTileCalibration? = null
    private var values = ""
    // ponytail: null = no active cross-tile drag; non-null = tile under finger during drag-to-swap
    private var swapTarget: CameraViewAngle? = null
    private val tabAngles = arrayOf(
        CameraViewAngle.FRONT,
        CameraViewAngle.REAR,
        CameraViewAngle.LEFT,
        CameraViewAngle.RIGHT,
        CameraViewAngle.ALL_4,
    )
    private val tabLabels = arrayOf("Trước", "Sau", "Trái", "Phải", "4 Cam")
    private val railAngleLabels = arrayOf("TRƯỚC", "SAU", "TRÁI", "PHẢI")

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        addView(homeButton, LayoutParams(0, 0))
        applyTheme(isNight)
    }

    fun applyTheme(night: Boolean) {
        val p = launcherPalette(night)
        bgArgb = if (night) 0xFF070C17.toInt() else 0xFF0F1829.toInt()
        panelArgb = if (night) 0xFF131F36.toInt() else 0xFF1B2B48.toInt()
        inkArgb = Color.WHITE
        inkDimArgb = 0xFFCBD5E1.toInt()
        accentArgb = Home.blue.toArgb()
        dangerArgb = p.danger.toArgb()
        amberArgb = p.amber.toArgb()
        greenArgb = p.green.toArgb()
        homeButton.background = homeButtonBackground()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // onSizeChanged runs after child measurement. With MATCH_PARENT the button then
        // paints over the entire right side until another layout happens to remeasure it.
        syncHomeButton(MeasureSpec.getSize(widthMeasureSpec).toFloat())
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun setActiveAngle(angle: CameraViewAngle) {
        if (activeAngle == angle) return
        activeAngle = angle
        loggedReverseZoom = null
        calibrating = false
        selectedTile = null
        clearGesture()
        invalidate()
    }

    fun updateCameraMap(map: CameraMap) {
        if (cameraMap == map) return
        cameraMap = map
        invalidate()
    }

    fun updateCarColor(color: CarColor) {
        if (carColor == color) return
        carColor = color
        invalidate()
    }

    fun updateCalibration(calibrations: Map<CameraViewAngle, QuadTileCalibration>, insets: Map<CameraQuadrant, QuadTileInset>) {
        if (this.calibrations == calibrations && this.insets == insets) return
        // Keep a just-released value visible until the matching preference update arrives.
        pending.entries.removeAll { (angle, warp) -> calibrations[angle] == warp }
        this.calibrations = calibrations
        this.insets = insets
        if (draft == null) refreshValues()
        invalidate()
    }

    /** Updates the camera pipeline state for the busy-camera message shown when no frame arrives. */
    fun updateCameraSource(source: AdasSource) {
        if (cameraSource == source) return
        cameraSource = source
        invalidate()
    }

    fun updateDetection(frame: Frame?) {
        latestDetect = frame
        if (gearSource.reversing && frame != null) postInvalidateDelayed(REVERSE_FRESH_MS + 1L)
        invalidate()
    }

    fun clearBuffers() {
        clearGesture()
        latestDetect = null
    }

    override fun onDetachedFromWindow() {
        rearHudJob?.cancel()
        rearHudJob = null
        clearGesture()
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            onClose()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun drawHud(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val pad = 12f * density
        val topBarH = 68f * density
        val all = activeAngle == CameraViewAngle.ALL_4
        val leftColW = if (all) w - pad * 2f else (w - pad * 3f) * 0.38f
        val rightColLeft = pad * 2f + leftColW
        val rightColW = w - rightColLeft - pad
        val contentTop = topBarH
        val railH = if (calibrating) 64f * density else 0f
        val contentH = (h - contentTop - pad - railH).coerceAtLeast(1f)

        val selected = effectiveCalibrationAngle()
        val edited = calibrations + pending
        val activeCalibrations = draft?.let { warp -> selectedTile?.let { edited + (it to warp) } } ?: edited
        val quadRect = RegionRect(pad, contentTop, pad + leftColW, contentTop + contentH)
        val singleRect = RegionRect(rightColLeft, contentTop, rightColLeft + rightColW, contentTop + contentH)
        val reversing = gearSource.reversing && activeAngle == CameraViewAngle.REAR
        val spec = GlRenderSpec(
            when {
                !all -> GlLayoutMode.FULL360_SPLIT
                calibrating -> GlLayoutMode.QUAD_TWO_PIECE_CALIB
                else -> GlLayoutMode.QUAD_TWO_PIECE_VIEW
            },
            cameraPreviewBridge.quadConfig.feedMode, cameraMap, activeAngle,
            insets = insets, calibrations = activeCalibrations,
            calibrateMiniQuad = calibrating && !editingRear, selectedCalibAngle = selected, swapSrcAngle = selectedTile?.takeIf { swapTarget != null },
            swapDstAngle = swapTarget, placeholderArgb = panelArgb, bgArgb = bgArgb,
            primaryRectPx = if (all) quadRect else singleRect, secondaryRectPx = if (all) null else quadRect,
            cornerRadiusPx = if (all) 0f else 18f * density,
            rearTrim = rearDraft ?: rearPending ?: rearTrim,
            reverseZoom = reversing && !editingRear,
        )
        renderSpec(spec)
        val (sourceW, sourceH) = cameraTexture.engine.fullSourceSize.value
        rearFit = spec.rearFit(sourceW, sourceH)

        val ctrlH = 64f * density
        val ctrlTop = (topBarH - ctrlH) * 0.5f
        val gap = 6f * density
        val closeW = minOf(118f * density, w * 0.12f)
        val stockW = minOf(148f * density, w * 0.16f)
        val calibrateW = minOf(132f * density, w * 0.15f)
        closeRect.set(w - pad - closeW, ctrlTop, w - pad, ctrlTop + ctrlH)
        stock360Rect.set(closeRect.left - gap - stockW, ctrlTop, closeRect.left - gap, ctrlTop + ctrlH)
        calibrateRect.set(stock360Rect.left - gap - calibrateW, ctrlTop, stock360Rect.left - gap, ctrlTop + ctrlH)
        if (editsAllowed) drawControl(canvas, calibrateRect, "Căn chỉnh", if (calibrating) accentArgb else panelArgb)
        // Home lives in a real Button (syncHomeButton) sharing this 64 dp row; the canvas tab row
        // still reserves its slot so tabs never jump when Home is hidden during reversing.
        homeButtonBounds(w, homeRect)
        val homeLeft = homeRect.left
        val tabsEnd = homeLeft - gap
        val tabsStart = if (tabsEnd > 670f * density) {
            textPaint.color = inkArgb
            textPaint.textSize = 20f * density
            canvas.drawText("CAMERA 360 · VF3", pad, topBarH * 0.5f + 7f * density, textPaint)
            pad + 200f * density
        } else pad
        val tabW = ((tabsEnd - tabsStart - gap * 4f) / 5f).coerceAtMost(140f * density)
        for (i in tabRects.indices) {
            val tl = tabsStart + i * (tabW + gap)
            tabRects[i].set(tl, ctrlTop, tl + tabW, ctrlTop + ctrlH)
            drawControl(canvas, tabRects[i], tabLabels[i], if (tabAngles[i] == activeAngle) accentArgb else panelArgb)
        }

        // App 360 gốc secondary button
        fillPaint.color = panelArgb
        canvas.drawRoundRect(stock360Rect, 14f * density, 14f * density, fillPaint)
        strokePaint.color = 0x55FFFFFF
        strokePaint.strokeWidth = 1.2f * density
        canvas.drawRoundRect(stock360Rect, 14f * density, 14f * density, strokePaint)
        centerTextPaint.color = inkDimArgb
        centerTextPaint.textSize = 14f * density
        canvas.drawText("App 360 gốc", stock360Rect.centerX(), stock360Rect.centerY() + 5f * density, centerTextPaint)

        // × Đóng button (64 dp control row)
        fillPaint.color = dangerArgb
        canvas.drawRoundRect(closeRect, 16f * density, 16f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 17f * density
        canvas.drawText("× Đóng", closeRect.centerX(), closeRect.centerY() + 6f * density, centerTextPaint)

        // While waiting for the texture keep the signal-loss message, but never paint old tracks.
        if (signalMaskActive()) {
            if (reversing) drawReverseHud(canvas, singleRect, rearFit, !editingRear)
            return
        }
        drawQuad(canvas, pad, contentTop, leftColW, contentH)
        if (!all) {
            tmpRect.set(singleRect.left, singleRect.top, singleRect.right, singleRect.bottom)

            guidePath.reset()
            val fit = rearFit
            val rearRisk = if (reversing) latestDetect?.surround?.rear?.takeIf {
                android.os.SystemClock.elapsedRealtime() - it.updatedAtMs in 0L..REVERSE_FRESH_MS
            } else null
            if (fit != null && loggedReverseZoom != spec.reverseZoom) {
                loggedReverseZoom = spec.reverseZoom
                context.applicationLog().writeProbe("cam rear-fit reverse=${spec.reverseZoom} feed=${spec.feedMode} roll=${fit.rollDeg} " +
                    "view=${width}x${height} density=$density slot=${cameraMap.slot(CameraViewAngle.REAR)} " +
                    "src=${fit.sourceWidth.toInt()}x${fit.sourceHeight.toInt()} renderedRect=${fit.renderedRearRect} scale=${fit.scale}")
            }

            if (activeAngle == CameraViewAngle.REAR) guidePath.addRect(tmpRect, Path.Direction.CW)
            else guidePath.addRoundRect(tmpRect, 18f * density, 18f * density, Path.Direction.CW)
            canvas.withSave {
                clipPath(guidePath)
                // Canvas.density can be zero on a hardware recording canvas.
                val hudDensity = if (reversing) this@FullScreen360OverlayView.density else density.toFloat()

                if (cameraSource == AdasSource.CAMERA || cameraTexture.isAvailable && latestDetect != null) {
                    val source = CameraHudSource(cameraPreviewBridge, activeAngle, tmpRect.width(), tmpRect.height())
                    val tx = source.crop
                    val image = fit?.imageRect
                    if (image != null) {
                        rotate(fit.rollDeg, image.left + image.width / 2f, image.top + image.height / 2f)
                        clipRect(image.left, image.top, image.right, image.bottom)
                    }
                    // Draw AR boxes for the active camera angle when ADAS detections exist
                    val det = latestDetect
                    val activeSide = when (activeAngle) {
                        CameraViewAngle.REAR -> SurroundSide.REAR
                        CameraViewAngle.LEFT -> SurroundSide.LEFT
                        CameraViewAngle.RIGHT -> SurroundSide.RIGHT
                        else -> SurroundSide.FRONT
                    }
                    val sideTracks = if (reversing) rearRisk?.topTracks.orEmpty()
                        else det?.surround?.summaryFor(activeSide)?.topTracks.orEmpty()
                    if (det != null && sideTracks.isNotEmpty() && det.frameWidth > 0 && det.frameHeight > 0) {
                        val sx = (image?.width ?: (source.widthPx * tx.scale)) / det.frameWidth.toFloat()
                        val sy = (image?.height ?: (source.heightPx * tx.scale)) / det.frameHeight.toFloat()
                        strokePaint.strokeWidth = 3f * hudDensity
                        textPaint.textSize = 14f * hudDensity
                        for (track in sideTracks) {
                            val tr = track.warning
                            val col = when (tr.level) {
                                WarnLevel.RED -> dangerArgb
                                WarnLevel.ORANGE -> amberArgb
                                else -> greenArgb
                            }
                            val (bl, br) = tr.screenSpan(
                                image?.left ?: (tmpRect.left + tx.offsetX), det.frameWidth * sx,
                                det.frameWidth.toFloat(), mirrored = spec.reverseZoom,
                            )
                            val bt = (image?.top ?: (tmpRect.top + tx.offsetY)) + tr.top * sy
                            val bb = (image?.top ?: (tmpRect.top + tx.offsetY)) + tr.bottom * sy
                            strokePaint.color = col
                            drawRoundRect(bl, bt, br, bb, 8f * hudDensity, 8f * hudDensity, strokePaint)
                            val metres = if (tr.unmeasuredOn(activeSide)) {
                                "?"
                            } else "${tr.distanceM.roundToInt()}m"
                            val tag = "${tr.objectClass.displayName} $metres"
                            val tw = textPaint.measureText(tag) + 14f * hudDensity
                            val th = 24f * hudDensity
                            fillPaint.color = col
                            drawRoundRect(bl, (bt - th).coerceAtLeast(tmpRect.top + 8f), bl + tw, bt.coerceAtLeast(tmpRect.top + 8f + th), 6f * hudDensity, 6f * hudDensity, fillPaint)
                            textPaint.color = Color.WHITE
                            drawText(tag, bl + 7f * hudDensity, bt.coerceAtLeast(tmpRect.top + 8f + th) - 6f * hudDensity, textPaint)
                        }
                    }
                } else {
                    centerTextPaint.textSize = 18f * hudDensity
                    when (cameraSource) {
                        AdasSource.CAMERA_YIELDED -> {
                            centerTextPaint.color = amberArgb
                            drawText(
                                "Camera đang được ứng dụng khác sử dụng",
                                tmpRect.centerX(), tmpRect.centerY() - 12f * hudDensity, centerTextPaint,
                            )
                            centerTextPaint.textSize = 14f * hudDensity
                            centerTextPaint.color = inkDimArgb
                            drawText(
                                "Đang chờ camera được giải phóng…",
                                tmpRect.centerX(), tmpRect.centerY() + 12f * hudDensity, centerTextPaint,
                            )
                        }
                        else -> {
                            centerTextPaint.color = inkDimArgb
                            drawText("Đang kết nối luồng Camera 360…", tmpRect.centerX(), tmpRect.centerY(), centerTextPaint)
                        }
                    }
                }

            }
            if (fit != null && (reversing || cameraSource == AdasSource.CAMERA)) {
                drawReverseHud(canvas, singleRect, fit, !editingRear)
            }
            val danger = rearRisk?.takeIf { it.isRearDanger() }?.topTracks?.firstOrNull()?.warning
            if (reversing && danger?.level != loggedDanger) {
                loggedDanger = danger?.level
                context.applicationLog().writeProbe("cam rear-warn shown=${danger?.level ?: "none"} " +
                    "ageMs=${latestDetect?.surround?.rear?.updatedAtMs?.let { android.os.SystemClock.elapsedRealtime() - it }}")
            }

            // Corner angle badge drawn outside clipPath so HWUI never culls text/pill over clipPath.
            val angleLabel = when (activeAngle) {
                CameraViewAngle.FRONT -> "CAMERA TRƯỚC"
                CameraViewAngle.REAR -> danger?.let {
                    "CẢNH BÁO SAU · " + if (it.unmeasuredOn(SurroundSide.REAR)) "${it.objectClass.displayName} ?" else it.label
                } ?: "CAMERA SAU · LÙI XE"
                CameraViewAngle.LEFT -> "CAMERA TRÁI"
                CameraViewAngle.RIGHT -> "CAMERA PHẢI"
                CameraViewAngle.ALL_4 -> "4 CAMERA"
            }
            textPaint.textSize = 15f * density
            val badgeW = textPaint.measureText(angleLabel) + 28f * density
            val badgeLeft = if (reversing) tmpRect.right - badgeW - 14f * density else tmpRect.left + 14f * density
            val badgeH = 34f * density
            fillPaint.color = when (danger?.level) {
                WarnLevel.RED -> dangerArgb
                WarnLevel.ORANGE -> amberArgb
                else -> 0xCC09101E.toInt()
            }
            canvas.drawRoundRect(
                badgeLeft,
                tmpRect.top + 14f * density,
                badgeLeft + badgeW,
                tmpRect.top + 14f * density + badgeH,
                10f * density,
                10f * density,
                fillPaint,
            )
            textPaint.color = Color.WHITE
            canvas.drawText(angleLabel, badgeLeft + 14f * density, tmpRect.top + 36f * density, textPaint)

            strokePaint.color = if (activeAngle == CameraViewAngle.REAR) amberArgb else accentArgb
            strokePaint.strokeWidth = 2f * density
            canvas.drawRoundRect(tmpRect, 18f * density, 18f * density, strokePaint)
        }

        // Calibration rail ALWAYS drawn LAST on top of z-order, outside tileRects & right column.
        if (calibrating) {
            drawCalibrationRail(canvas, pad, h - railH, w, railH)
        } else {
            railRect.setEmpty()
            rotCcwRect.setEmpty()
            rotCwRect.setEmpty()
            flipXRect.setEmpty()
            flipYRect.setEmpty()
            resetRect.setEmpty()
            doneRect.setEmpty()
        }
    }

    private fun drawControl(canvas: Canvas, rect: RectF, label: String, color: Int) {
        fillPaint.color = color
        canvas.drawRoundRect(rect, 12f * density, 12f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 15f * density
        canvas.drawText(label, rect.centerX(), rect.centerY() + 5f * density, centerTextPaint)
    }

    private fun drawQuad(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        quadOriginX = x
        quadOriginY = y
        quadWidth = w
        quadHeight = h

        val selected = effectiveCalibrationAngle()
        val swap = swapTarget
        val showFullReadout = activeAngle == CameraViewAngle.ALL_4
        val layout = quadTwoPieceLayout(w, h)
        quadLayout = layout

        // Calibration dim / active border / swap highlights strictly along each 2-piece polygon.
        if (calibrating && !editingRear) {
            for (region in layout.regionsInPaintOrder) {
                val angle = region.angle
                val isSwapSrc = swap != null && angle == selectedTile
                val isSwapDst = swap != null && angle == swap
                if (isSwapSrc) {
                    setPolygonPath(regionPath, x, y, region.polygon)
                    strokePaint.color = accentArgb
                    strokePaint.strokeWidth = 3f * density
                    canvas.drawPath(regionPath, strokePaint)
                }
                if (isSwapDst) {
                    setPolygonPath(regionPath, x, y, region.polygon)
                    strokePaint.color = greenArgb
                    strokePaint.strokeWidth = 3f * density
                    canvas.drawPath(regionPath, strokePaint)
                }
            }
            if (swap == null) {
                val selRegion = layout.region(selected)
                setPolygonPath(regionPath, x, y, selRegion.polygon)
                strokePaint.color = accentArgb
                strokePaint.strokeWidth = 2.5f * density
                canvas.drawPath(regionPath, strokePaint)
            }
        }

        // Transparent-background top-down VF3 car centered over the 2-piece composite.
        val car = layout.centerCar
        val carRectAbs = RegionRect(
            left = x + car.left,
            top = y + car.top,
            right = x + car.right,
            bottom = y + car.bottom,
        )
        drawTopDownVf3Car(
            canvas = canvas,
            rect = carRectAbs,
            bodyArgb = carColor.swatch.toArgb(),
            leftSignal = false,
            rightSignal = false,
            blinkAlpha = 0f,
            density = density,
            paints = vf3Paints,
        )

        // Calibration readout pills drawn last at visibleAnchor so they are never obscured by the VF3 car.
        if (calibrating && !editingRear) {
            if (swap == null) {
                val selRegion = layout.region(selected)
                val slot = cameraMap.slot(selected)
                val info = buildString {
                    append("Cam ${slot.quadrant} · ${slot.rotationDeg}°")
                    if (slot.flipX) append(" · Lật H")
                    if (slot.flipY) append(" · Lật V")
                }
                val anchorX = x + selRegion.visibleAnchor.x
                val anchorY = y + selRegion.visibleAnchor.y

                textPaint.textSize = 12f * density
                val infoW = textPaint.measureText(info) + 14f * density
                val infoH = 22f * density
                val infoL = (x + selRegion.bounds.right - infoW - 8f * density)
                    .coerceIn(x + 6f * density, (x + w - infoW - 6f * density).coerceAtLeast(x + 6f * density))
                val infoT = (y + selRegion.bounds.top + 8f * density)
                    .coerceIn(y + 6f * density, (y + h - infoH - 6f * density).coerceAtLeast(y + 6f * density))
                fillPaint.color = 0xCC09101E.toInt()
                canvas.drawRoundRect(infoL, infoT, infoL + infoW, infoT + infoH, 6f * density, 6f * density, fillPaint)
                textPaint.color = Color.WHITE
                canvas.drawText(info, infoL + 7f * density, infoT + 15f * density, textPaint)

                if (showFullReadout && values.isNotEmpty()) {
                    centerTextPaint.color = Color.WHITE
                    centerTextPaint.textSize = 14f * density
                    fillPaint.color = 0xCC09101E.toInt()
                    val half = centerTextPaint.measureText(values) * 0.5f + 10f * density
                    val pillCx = anchorX.coerceIn(x + half + 6f * density, (x + w - half - 6f * density).coerceAtLeast(x + half + 6f * density))
                    val pillCy = anchorY.coerceIn(y + 18f * density, (y + h - 18f * density).coerceAtLeast(y + 18f * density))
                    canvas.drawRoundRect(
                        pillCx - half,
                        pillCy - 14f * density,
                        pillCx + half,
                        pillCy + 14f * density,
                        8f * density,
                        8f * density,
                        fillPaint,
                    )
                    canvas.drawText(values, pillCx, pillCy + 5f * density, centerTextPaint)
                }
            } else {
                val dstRegion = layout.region(swap)
                val ax = x + dstRegion.visibleAnchor.x
                val ay = y + dstRegion.visibleAnchor.y
                centerTextPaint.color = Color.WHITE
                centerTextPaint.textSize = 14f * density
                fillPaint.color = 0xDD15803D.toInt()
                val tag = "Đổi chỗ"
                val half = centerTextPaint.measureText(tag) * 0.5f + 12f * density
                canvas.drawRoundRect(
                    ax - half,
                    ay - 14f * density,
                    ax + half,
                    ay + 14f * density,
                    8f * density,
                    8f * density,
                    fillPaint,
                )
                canvas.drawText(tag, ax, ay + 5f * density, centerTextPaint)
            }
        }
    }

    private fun hitQuadAngle(px: Float, py: Float): CameraViewAngle? =
        hitTestQuadRegion(px - quadOriginX, py - quadOriginY, quadWidth, quadHeight)

    private fun hitCenterCar(px: Float, py: Float): Boolean =
        quadLayout?.centerCar?.containsPoint(px - quadOriginX, py - quadOriginY) == true

    private fun effectiveCalibrationAngle(): CameraViewAngle =
        selectedTile ?: if (activeAngle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else activeAngle

    private fun drawCalibrationRail(canvas: Canvas, pad: Float, y: Float, w: Float, h: Float) {
        railRect.set(0f, y, w, y + h)
        fillPaint.color = 0xF50A1222.toInt()
        canvas.drawRect(railRect, fillPaint)
        strokePaint.color = 0x6694A3B8
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawLine(0f, y, w, y, strokePaint)

        val target = effectiveCalibrationAngle()
        val slot = cameraMap.slot(target)
        val btnH = (h - 14f * density).coerceAtLeast(48f * density)
        val btnTop = y + (h - btnH) * 0.5f
        val btnBot = btnTop + btnH
        val gap = 8f * density

        val baseWidths = floatArrayOf(114f, 114f, 118f, 104f, 94f, 88f)
        val totalBasePx = (baseWidths.sum() + gap / density * 5f) * density
        val maxButtonsPx = (w - pad * 2f - 220f * density).coerceAtLeast(360f * density)
        val widthScale = minOf(1f, maxButtonsPx / totalBasePx)

        val wRotCcw = baseWidths[0] * density * widthScale
        val wRotCw = baseWidths[1] * density * widthScale
        val wFlipX = baseWidths[2] * density * widthScale
        val wFlipY = baseWidths[3] * density * widthScale
        val wReset = baseWidths[4] * density * widthScale
        val wDone = baseWidths[5] * density * widthScale

        var right = w - pad
        doneRect.set(right - wDone, btnTop, right, btnBot)
        right = doneRect.left - gap
        resetRect.set(right - wReset, btnTop, right, btnBot)
        right = resetRect.left - gap
        flipYRect.set(right - wFlipY, btnTop, right, btnBot)
        right = flipYRect.left - gap
        flipXRect.set(right - wFlipX, btnTop, right, btnBot)
        right = flipXRect.left - gap
        rotCwRect.set(right - wRotCw, btnTop, right, btnBot)
        right = rotCwRect.left - gap
        rotCcwRect.set(right - wRotCcw, btnTop, right, btnBot)

        drawRailButton(canvas, rotCcwRect, "Xoay -90°", panelArgb, 0x99CBD5E1.toInt())
        drawRailButton(canvas, rotCwRect, "Xoay +90°", panelArgb, 0x99CBD5E1.toInt())
        drawRailButton(
            canvas,
            flipXRect,
            "Lật ngang",
            if (slot.flipX) accentArgb else panelArgb,
            if (slot.flipX) Color.WHITE else 0x99CBD5E1.toInt(),
        )
        drawRailButton(
            canvas,
            flipYRect,
            "Lật dọc",
            if (slot.flipY) accentArgb else panelArgb,
            if (slot.flipY) Color.WHITE else 0x99CBD5E1.toInt(),
        )
        drawRailButton(canvas, resetRect, "Đặt lại", panelArgb, 0x99CBD5E1.toInt())
        drawRailButton(canvas, doneRect, "Xong", accentArgb, Color.WHITE)

        val angleIdx = tabAngles.indexOf(target).coerceIn(0, 3)
        val labelMaxW = (rotCcwRect.left - pad - 12f * density).coerceAtLeast(80f * density)
        val summary = buildString {
            append("${railAngleLabels[angleIdx]} · Cam ${slot.quadrant} · ${slot.rotationDeg}°")
            if (slot.flipX) append(" · Lật ngang")
            if (slot.flipY) append(" · Lật dọc")
        }
        val subHint = when {
            editingRear -> {
                val trim = rearDraft ?: rearPending ?: rearTrim
                String.format(Locale.US, "X %+.0f%% · Y %+.0f%% · %+.1f°", trim.panX * 100, trim.panY * 100, trim.rollDeg)
            }
            activeAngle == CameraViewAngle.ALL_4 && values.isNotEmpty() -> values
            else -> "Xoay 90° hoặc lật gương áp dụng đồng bộ mọi màn hình"
        }
        textPaint.color = inkArgb
        textPaint.textSize = 15f * density
        canvas.drawText(fitText(summary, labelMaxW, textPaint), pad, y + h * 0.42f + 2f * density, textPaint)
        textPaint.color = inkDimArgb
        textPaint.textSize = 12f * density
        canvas.drawText(fitText(subHint, labelMaxW, textPaint), pad, y + h * 0.78f + 2f * density, textPaint)
    }

    private fun fitText(text: String, maxWidth: Float, paint: Paint): String {
        val count = paint.breakText(text, true, maxWidth, null)
        return if (count >= text.length) text else text.substring(0, (count - 1).coerceAtLeast(0)) + "…"
    }

    private fun drawRailButton(canvas: Canvas, rect: RectF, label: String, fillColor: Int, borderColor: Int) {
        fillPaint.color = fillColor
        canvas.drawRoundRect(rect, 12f * density, 12f * density, fillPaint)
        strokePaint.color = borderColor
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawRoundRect(rect, 12f * density, 12f * density, strokePaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 14f * density
        canvas.drawText(label, rect.centerX(), rect.centerY() + 5f * density, centerTextPaint)
    }

    private fun currentWarp(angle: CameraViewAngle) = pending[angle] ?: calibrations[angle] ?: QuadTileCalibration.IDENTITY

    private fun refreshValues() {
        val angle = selectedTile ?: return
        val v = draft ?: currentWarp(angle)
        values = String.format(Locale.US, "%.2f× · %.1f° · X %+.1f%% · Y %+.1f%%", v.scale, v.rotDeg, v.dx * 100f, v.dy * 100f)
    }

    private fun clearGesture() {
        gesture?.recycle()
        gesture = null
        draft = null
        rearDraft = null
        swapTarget = null
    }

    private fun rememberPointers(event: MotionEvent) {
        gesture?.recycle()
        gesture = MotionEvent.obtainNoHistory(event)
    }

    private fun moveTile(event: MotionEvent) {
        val prev = gesture ?: return
        val angle = selectedTile ?: return
        val old = draft ?: return
        val bounds = quadLayout?.region(angle)?.bounds ?: return
        // Do not jump if a finger was added or removed; rebase to the new pointer pair.
        if (event.pointerCount == prev.pointerCount && bounds.width > 0f && bounds.height > 0f) {
            val dx = event.x - prev.x
            val dy = event.y - prev.y
            if (event.pointerCount == 1) {
                draft = old.adjust(dx / bounds.width, dy / bounds.height, 1f, 0f)
            } else {
                val ax = prev.getX(1) - prev.x
                val ay = prev.getY(1) - prev.y
                val bx = event.getX(1) - event.x
                val by = event.getY(1) - event.y
                val span = hypot(ax, ay)
                val zoom = if (span > 1f) hypot(bx, by) / span else 1f
                val deg = Math.toDegrees(atan2(ax * by - ay * bx, ax * bx + ay * by).toDouble()).toFloat()
                draft = old.adjust(
                    (dx + event.getX(1) - prev.getX(1)) * 0.5f / bounds.width,
                    (dy + event.getY(1) - prev.getY(1)) * 0.5f / bounds.height, zoom, deg,
                )
            }
            refreshValues()
            invalidate()
        }
        rememberPointers(event)
    }

    private fun commitWarp(angle: CameraViewAngle, warp: QuadTileCalibration) {
        if (!editsAllowed) return
        if (warp == currentWarp(angle)) return
        pending[angle] = warp
        onCalibrateTile(angle, warp)
        refreshValues()
        invalidate()
    }

    private fun moveRear(event: MotionEvent) {
        val prev = gesture
        val fit = rearFit
        val trim = rearDraft ?: return
        if (prev != null && fit != null && event.pointerCount == prev.pointerCount) {
            var dx = event.x - prev.x
            var dy = event.y - prev.y
            var roll = 0f
            if (event.pointerCount > 1) {
                val ax = prev.getX(1) - prev.x
                val ay = prev.getY(1) - prev.y
                val bx = event.getX(1) - event.x
                val by = event.getY(1) - event.y
                dx += (bx - ax) / 2f
                dy += (by - ay) / 2f
                roll = Math.toDegrees(atan2(ax * by - ay * bx, ax * bx + ay * by).toDouble()).toFloat()
            }
            rearDraft = RearCameraTrim.of(trim.panX + dx / tmpRect.width(), trim.panY + dy / tmpRect.height(), trim.rollDeg + roll)
            invalidate()
        }
        rememberPointers(event)
    }

    private fun commitRearTrim(trim: RearCameraTrim) {
        if (!editsAllowed) return
        if (trim != (rearPending ?: rearTrim)) {
            rearPending = trim
            onRearTrim(trim)
        }
        invalidate()
    }

    private fun drawReverseHud(canvas: Canvas, tile: RegionRect, fit: RearFit?, enabled: Boolean) {
        if (fit != null && enabled) canvas.withSave {
            clipRect(tile.left, tile.top, tile.right, tile.bottom)
            drawRearParkingGuides(canvas, fit)
        }
        if (gearSource.reversing) {
            cameraPreviewBridge.reverseDraw = "target=FULL360 rearFit=${fit != null} guides=${fit != null && enabled} freshness=$cameraFreshness"
        }
    }

    private fun drawRearParkingGuides(canvas: Canvas, fit: RearFit) {
        val image = fit.imageRect
        val rawAngle = cameraPreviewBridge.verifiedReverseSteering.sample.value?.packet?.rawAngle
            ?.takeIf { gearSource.reversing }
        val paths = ReverseGuidelineMath.guides(image, rawAngle)
        val guideDensity = density
        canvas.withSave {
            rotate(fit.rollDeg, image.centerX, image.centerY)
            clipRect(image.left, image.top, image.right, image.bottom)
            strokePaint.strokeCap = Paint.Cap.ROUND
            for ((points, guideColor) in paths) {
                guidePath.reset()
                guidePath.moveTo(points.first().x, points.first().y)
                for (i in 1 until points.size) guidePath.lineTo(points[i].x, points[i].y)
                strokePaint.strokeWidth = 7f * guideDensity
                strokePaint.color = 0xFF09101E.toInt()
                drawPath(guidePath, strokePaint)
                strokePaint.strokeWidth = 4f * guideDensity
                strokePaint.color = guideColor
                drawPath(guidePath, strokePaint)
            }
        }

        centerTextPaint.textSize = 13f * density
        centerTextPaint.color = Color.WHITE
        fillPaint.color = 0xFF09101E.toInt()
        val label = fitText(
            if (rawAngle == null) "Vạch cố định" else "Góc lái OEM",
            (image.width * 0.8f - 16f * density).coerceAtLeast(1f),
            centerTextPaint,
        )
        val half = (centerTextPaint.measureText(label) + 16f * density) / 2f
        val x = image.centerX
        val y = image.top + image.height * 0.85f
        canvas.drawRoundRect(x - half, y - 13f * density, x + half, y + 9f * density, 6f * density, 6f * density, fillPaint)
        canvas.drawText(label, x, y + 2f * density, centerTextPaint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (calibrating && !railRect.contains(x, y)) {
                    val fit = rearFit
                    if (editingRear && fit != null && fit.renderedRearRect.containsPoint(x, y)) {
                        rearDraft = rearPending ?: rearTrim
                        rememberPointers(event)
                    }
                    val angle = if (editingRear) null else hitQuadAngle(x, y)
                    if (angle != null) {
                        selectedTile = angle
                        swapTarget = null
                        draft = currentWarp(angle)
                        rememberPointers(event)
                        refreshValues()
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // Multi-touch means calibration (pinch/rotate), not drag-to-swap.
                swapTarget = null
                if (rearDraft != null) {
                    // Ignore the frame with a departing pointer and rebase on the next move.
                    if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                        gesture?.recycle()
                        gesture = null
                    } else rememberPointers(event)
                } else if (draft != null) rememberPointers(event)
            }
            MotionEvent.ACTION_MOVE -> if (rearDraft != null) {
                moveRear(event)
            } else if (draft != null) {
                val src = selectedTile
                // Single-finger drag crossing into another 2-piece region triggers swap preview.
                if (src != null && event.pointerCount == 1) {
                    val overAngle = hitQuadAngle(x, y)
                    val newSwapTarget = if (overAngle != null && overAngle != src) overAngle else null
                    if (newSwapTarget != swapTarget) {
                        swapTarget = newSwapTarget
                        invalidate()
                    }
                }
                if (swapTarget == null) moveTile(event)
            }
            MotionEvent.ACTION_CANCEL -> {
                swapTarget = null
                clearGesture()
                refreshValues()
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val angle = selectedTile
                val warp = draft
                val trim = rearDraft
                val swap = swapTarget
                swapTarget = null
                clearGesture()
                if (trim != null) {
                    commitRearTrim(trim)
                    return true
                }
                if (angle != null && swap != null) {
                    // Cross-tile drag: swap cameras, discard the in-progress warp.
                    onSwapTiles(angle, swap)
                    return true
                }
                if (angle != null && warp != null) {
                    commitWarp(angle, warp)
                    return true
                }
                performClick()
                val target = effectiveCalibrationAngle()
                when {
                    closeRect.contains(x, y) -> onClose()
                    stock360Rect.contains(x, y) -> onOpenStock360()
                    calibrating && doneRect.contains(x, y) -> {
                        calibrating = false
                        selectedTile = null
                        invalidate()
                    }
                    calibrating && rotCcwRect.contains(x, y) -> onRotateCamera(target, -90)
                    calibrating && rotCwRect.contains(x, y) -> onRotateCamera(target, +90)
                    calibrating && flipXRect.contains(x, y) -> onToggleFlipX(target)
                    calibrating && flipYRect.contains(x, y) -> onToggleFlipY(target)
                    editingRear && resetRect.contains(x, y) -> commitRearTrim(RearCameraTrim.ZERO)
                    calibrating && resetRect.contains(x, y) -> commitWarp(target, QuadTileCalibration.IDENTITY)
                    editsAllowed && calibrateRect.contains(x, y) -> {
                        calibrating = !calibrating
                        selectedTile = if (calibrating) {
                            if (activeAngle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else activeAngle
                        } else null
                        if (calibrating) refreshValues()
                        invalidate()
                    }
                    else -> {
                        val tab = tabRects.indexOfFirst { it.contains(x, y) }
                        when {
                            tab >= 0 -> onSelectAngle(tabAngles[tab])
                            !calibrating && hitCenterCar(x, y) -> onSelectAngle(CameraViewAngle.ALL_4)
                            !calibrating -> hitQuadAngle(x, y)?.let(onSelectAngle)
                        }
                    }
                }
            }
        }
        return true
    }
}

/** Populates [out] with the closed polygon [points] translated by `(originX, originY)`. */
private fun setPolygonPath(
    out: Path,
    originX: Float,
    originY: Float,
    points: List<Point2F>,
) {
    out.reset()
    if (points.isEmpty()) return
    out.moveTo(originX + points[0].x, originY + points[0].y)
    for (i in 1 until points.size) {
        out.lineTo(originX + points[i].x, originY + points[i].y)
    }
    out.close()
}
