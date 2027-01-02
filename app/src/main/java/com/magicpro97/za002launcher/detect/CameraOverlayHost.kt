package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.di.applicationLog
import com.magicpro97.za002launcher.domain.adas.metresText
import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.SoundOutcome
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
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
import com.magicpro97.za002launcher.ui.SPEED_CHIP_W_DP
import com.magicpro97.za002launcher.ui.SpeedGearChip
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import android.os.SystemClock
import com.magicpro97.za002launcher.domain.Home
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.ui.launcherChromePalette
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
 * 1. Turn-signal Side Camera Overlay (`SideCamOverlay.LEFT` / `SideCamOverlay.RIGHT`) over
 *    everything but the right column, without pausing or closing the apps below it.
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
    private val launcherNight: StateFlow<Boolean>,
    private val onCalibrateTile: (CameraViewAngle, QuadTileCalibration) -> Unit,
    private val onSwapTiles: (CameraViewAngle, CameraViewAngle) -> Unit = { _, _ -> },
    private val onRotateCamera: (CameraViewAngle, Int) -> Unit = { _, _ -> },
    private val onToggleFlipX: (CameraViewAngle) -> Unit = {},
    private val onToggleFlipY: (CameraViewAngle) -> Unit = {},
    private val onDismissFull360: () -> Unit,
    private val onTouchFull360: () -> Unit,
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
    private var sideCollectorJob: Job? = null

    private var full360View: FullScreen360OverlayView? = null
    private var full360CollectorJob: Job? = null
    private val openedByCar = MutableStateFlow(false)
    private var busyNote: View? = null
    private var rearBeepJob: Job? = null
    private var rearBeepAtMs = 0L
    private var reopenButton: View? = null
    private val sounds by lazy { context.appEntryPoints().alertSounds() }

    fun clearDetachedWindows(): Boolean {
        val side = sideView?.parent == null && sideView != null
        val full = full360View?.parent == null && full360View != null
        if (side) hideSideOverlay()
        if (full) hideFull360()
        return side || full
    }

    private fun updateHomeCovered() {
        cameraPreviewBridge.setHomeCovered(sideView != null || full360View?.visibility == View.VISIBLE)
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
        sideView?.let {
            it.setSide(side)
            return true
        }
        // Both sides use the same window, so left to right is only another picture.
        val column = context.paneSlotBounds(PaneSlot.RIGHT)
        val params = WindowManager.LayoutParams(
            column.left,
            column.bottom,
            overlayWindowType(),
            TURN_CAM_OVERLAY_WINDOW_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }

        val view = SideCamOverlayView(
            context = context,
            initialSide = side,
            isNight = isNight,
            onDismiss = onDismissTurnSignal,
            onExpand360 = { angle -> onExpandSideToFull360(angle) },
            onSoftwareRendering = { onSoftwareOverlay(GlTargetId.SIDE_CAM) },
            telemetry = telemetry,
        )
        view.updateState(uiState.value)
        view.setHomeNight(launcherNight.value)
        if (!addWindow(manager, view, params, GlTargetId.SIDE_CAM)) return false

        sideView = view
        updateHomeCovered()
        sideCollectorJob?.cancel()
        sideCollectorJob = scope.launch {
            launch {
                cameraPreviewBridge.quadConfigFlow.collect { sideView?.invalidate() }
            }
            launch {
                uiState.collect { sideView?.updateState(it) }
            }
            launch {
                launcherNight.collect { sideView?.setHomeNight(it) }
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
        val view = sideView ?: return
        sideView = null
        updateHomeCovered()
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
            manualPreview = if (openedByCar) null else PreviewInputs(context.appEntryPoints(), this.openedByCar),
            resizePreview = { overlay, narrow ->
                val desired = if (narrow) TURN_SCREEN_W.toInt() else WindowManager.LayoutParams.MATCH_PARENT
                if (params.width == desired) true else runCatching {
                    val updated = WindowManager.LayoutParams().apply { copyFrom(params) }
                    updated.width = desired
                    manager.updateViewLayout(overlay, updated)
                    params.width = desired
                }.onFailure {
                    if (!narrow) overlay.post {
                        if (full360View === overlay) {
                            hideFull360()
                            onHardwareFallback()
                        }
                    }
                }.isSuccess
            },
            isNight = isNight,
            onSelectAngle = onSelectFull360Angle,
            onClose = onDismissFull360,
            onTouched = onTouchFull360,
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
        updateHomeCovered()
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
        updateHomeCovered()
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

    /** Beeps while the full screen is up, and in R also after the driver closed it. */
    fun watchRear(on: Boolean) {
        if (on == (rearBeepJob != null)) return
        rearBeepJob?.cancel()
        rearBeepJob = if (on) scope.launch { detectionBus.frames.collect(::beepRear) } else null
    }

    /** The home screen's beeper needs live ADAS, which is off while reversing, so R beeps from here. */
    private fun beepRear(frame: Frame?) {
        val rear = frame?.surround?.rear ?: return
        if (!context.appEntryPoints().gearSource().reversing || !rear.isRearDanger()) return
        val now = android.os.SystemClock.elapsedRealtime()
        val raw = "raw=${rear.topTracks.minOfOrNull { it.warning.rawDistanceM }?.let { "%.1f".format(it) }}"
        when {
            !uiState.value.adasAudioAlert -> sounds.silent("REAR", SoundOutcome.OFF, raw)
            !rear.rearBeep() -> sounds.silent("REAR", SoundOutcome.FAR, raw)
            now - rearBeepAtMs < rear.rearBeepGapMs() -> sounds.silent("REAR", SoundOutcome.RATE, raw)
            else -> {
                rearBeepAtMs = now
                sounds.alert(AdasAlertKind.REAR_WARNING)
            }
        }
    }

    /**
     * In R with the rear view closed there is always this way back to it: another app may cover all of Home, and
     * then no button of the launcher is in reach (car, 2026-12-27 01:24:32).
     */
    fun showReopenReverse(on: Boolean, onReopen: () -> Unit) {
        val manager = wm ?: return
        if (!on || !canDrawOverlays()) {
            reopenButton?.let { runCatching { manager.removeViewImmediate(it) } }
            reopenButton = null
            return
        }
        if (reopenButton != null) return
        val density = context.resources.displayMetrics.density
        val button = android.widget.TextView(context).apply {
            setText(com.magicpro97.za002launcher.R.string.reopen_reverse_camera)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            minHeight = (64 * density).roundToInt()
            setPadding((28 * density).roundToInt(), 0, (28 * density).roundToInt(), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF2B3261E.toInt())
                cornerRadius = 32 * density
            }
            setOnClickListener { onReopen() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (24 * density).roundToInt()
            title = "ZA002 reopen reverse"
        }
        runCatching { manager.addView(button, params) }
            .onSuccess {
                reopenButton = button
                appLog.writeProbe("cam reverse reopen button shown")
            }
            .onFailure { appLog.writeProbe("cam reverse reopen button failed: $it") }
    }

    fun hideFull360() {
        full360CollectorJob?.cancel()
        full360CollectorJob = null
        removeBusyNote()
        val view = full360View ?: return
        full360View = null
        updateHomeCovered()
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
        watchRear(false)
        showReopenReverse(false) {}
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

    /** Top left corner (px) of the speed and gear chip; null hides it. */
    protected var speedChipAt by mutableStateOf<IntOffset?>(null)

    protected var prepareReverseChip by mutableStateOf(false)

    protected var menuOpen by mutableStateOf(false)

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
                val at = speedChipAt
                if (at != null || prepareReverseChip) {
                    // Pay first composition during the parked trial. An unplaced
                    // child is neither drawn nor exposed as an active control.
                    Layout(content = { SpeedGearChip(telemetry, limitKmh) }) { children, constraints ->
                        val chip = children.single().measure(constraints)
                        layout(chip.width, chip.height) {
                            if (at != null) chip.placeRelative(at.x, at.y)
                        }
                    }
                }
                if (drivingLocked && menuOpen) {
                    androidx.compose.material3.Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 212.dp, bottom = (DOCK_H_DP + 12f).dp),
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
 * Turn signal screen, option A of the approved drawing: the four-camera picture, then the camera of that side
 * in the rotation the owner fixed, then a strip in the colour of Home for the two buttons. The right column of
 * Home stays free. The blind-spot warning flashes around the camera of its side.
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
    private var homeArgb = Color.BLACK
    private var buttonArgb = Color.DKGRAY
    private var orangeArgb = 0xFFFF9800.toInt()
    private var dangerArgb = 0xFFE53935.toInt()
    private var calibrations = QuadTileCalibration.defaults
    private var insets = emptyMap<CameraQuadrant, QuadTileInset>()
    private var carColor = CarColor.YELLOW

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
    private val vf3Paints = Vf3CarPaintSet()
    private val badgeRect = RectF()
    private val boxRect = RectF()

    init {
        applyTheme(isNight)
    }

    fun applyTheme(night: Boolean) {
        val p = launcherPalette(night)
        bgArgb = if (night) 0xFF0A1120.toInt() else 0xFF10192A.toInt()
        orangeArgb = p.amber.toArgb()
        dangerArgb = p.danger.toArgb()
        invalidate()
    }

    /** The strip next to the right column follows the theme of Home, not the system's. */
    fun setHomeNight(night: Boolean) {
        val home = launcherChromePalette(night)
        homeArgb = home.background.toArgb()
        buttonArgb = home.actionFill.toArgb()
        invalidate()
    }

    fun updateState(state: HomeUiState) {
        setSpeedLimit(state.speedLimit)
        calibrations = state.quadTileCalibrations
        insets = state.quadTileInsets
        carColor = state.carColor
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val camera = turnPanes(MeasureSpec.getSize(widthMeasureSpec).toFloat(), 0f).camera
        speedChipAt = IntOffset(
            (camera.centerX - SPEED_CHIP_W_DP * density / 2f).roundToInt(),
            (MeasureSpec.getSize(heightMeasureSpec) - 68f * density).roundToInt(),
        )
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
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

        val panes = turnPanes(w, h)
        val camera = panes.camera
        val sideAngle = side.toCameraViewAngleOrNull() ?: CameraViewAngle.LEFT
        val config = cameraPreviewBridge.quadConfig
        renderSpec(GlRenderSpec(
            GlLayoutMode.FULL360_SPLIT, config.feedMode, config.cameraMap, sideAngle,
            insets = insets, calibrations = calibrations,
            primaryRectPx = camera, secondaryRectPx = panes.surround, bgArgb = homeArgb, placeholderArgb = bgArgb,
        ))
        // Lost signal outranks any ADAS warning and never shows old tracks.
        val risk = if (signalMaskActive()) null else activeRiskSummary()
        val level = risk?.level ?: WarnLevel.NONE
        if (!signalMaskActive()) {
            val car = computeCenterCarRect(panes.surround.width, h)
            drawTopDownVf3Car(
                canvas, car, carColor.swatch.toArgb(),
                leftSignal = side == SideCamOverlay.LEFT, rightSignal = side == SideCamOverlay.RIGHT,
                blinkAlpha = 1f, density = density, paints = vf3Paints,
            )
            if (risk != null) canvas.withClip(camera.left, camera.top, camera.right, camera.bottom) {
                drawTracks(this, risk, sideAngle, camera)
            }
            drawCameraLabel(canvas, CAMERA_NAMES.getValue(sideAngle), camera.centerX, 28f * density, density, centerTextPaint)
        }
        fillPaint.color = bgArgb
        canvas.drawRect(panes.surround.right, 0f, camera.left, h, fillPaint)
        fillPaint.color = DOCK_ON_ARGB
        canvas.drawRect(camera.right, 0f, camera.right + 4f * w / TURN_SCREEN_W, h, fillPaint)
        if (level >= WarnLevel.ORANGE) drawBlindSpot(canvas, checkNotNull(risk), camera)

        drawCloseButton(canvas, w, density, fillPaint, strokePaint, buttonArgb)
        val expand = expandRect(w, density)
        fillPaint.color = buttonArgb
        canvas.drawRoundRect(expand.left, expand.top, expand.right, expand.bottom, 16f * density, 16f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 16f * density
        canvas.drawText("360", expand.centerX, expand.centerY + 6f * density, centerTextPaint)
    }

    private fun drawTracks(canvas: Canvas, risk: SideRiskSummary, angle: CameraViewAngle, tile: RegionRect) {
        val det = latestDetect ?: return
        if (det.frameWidth <= 0 || det.frameHeight <= 0) return
        val source = CameraHudSource(cameraPreviewBridge, angle, tile.width, tile.height)
        val tx = source.crop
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
                tile.left + tx.offsetX + tr.left * scaleX,
                tx.offsetY + tr.top * scaleY,
                tile.left + tx.offsetX + tr.right * scaleX,
                tx.offsetY + tr.bottom * scaleY,
            )
            strokePaint.color = col
            canvas.drawRoundRect(boxRect, 6f * density, 6f * density, strokePaint)
            val distLabel = metresText(tr.distanceM)
            val tw = textPaint.measureText(distLabel) + 12f * density
            val bottom = boxRect.top.coerceAtLeast(4f + 22f * density)
            badgeRect.set(boxRect.left, bottom - 22f * density, boxRect.left + tw, bottom)
            fillPaint.color = col
            canvas.drawRoundRect(badgeRect, 5f * density, 5f * density, fillPaint)
            textPaint.color = Color.WHITE
            canvas.drawText(distLabel, badgeRect.left + 6f * density, badgeRect.bottom - 5f * density, textPaint)
        }
    }

    /** Name and distance above the speed, and a frame around the camera that flashes when red. */
    private fun drawBlindSpot(canvas: Canvas, risk: SideRiskSummary, tile: RegionRect) {
        val red = risk.level == WarnLevel.RED
        val text = buildString {
            append(if (side == SideCamOverlay.LEFT) "ĐIỂM MÙ TRÁI" else "ĐIỂM MÙ PHẢI")
            risk.closestRoundedM?.let { append(" · ${metresText(it)}") }
        }
        centerTextPaint.textSize = 18f * density
        val half = (centerTextPaint.measureText(text) / 2f + 16f * density).coerceAtMost(tile.width / 2f)
        val bottom = tile.bottom - 80f * density
        badgeRect.set(tile.centerX - half, bottom - 40f * density, tile.centerX + half, bottom)
        fillPaint.color = if (red) dangerArgb else orangeArgb
        canvas.drawRoundRect(badgeRect, 20f * density, 20f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        canvas.drawText(text, badgeRect.centerX(), badgeRect.centerY() + 6f * density, centerTextPaint)

        strokePaint.color = if (red && !blinkOn) 0x44E53935 else fillPaint.color
        strokePaint.strokeWidth = 6f * density
        val inset = strokePaint.strokeWidth / 2f
        canvas.drawRect(tile.left + inset, inset, tile.right - inset, tile.bottom - inset, strokePaint)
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
            if (closeTouchRect(width.toFloat(), density).containsPoint(x, y)) {
                onDismiss()
                return true
            }
            if (expandRect(width.toFloat(), density).containsPoint(x, y)) {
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
    private val onTouched: () -> Unit = {},
    private val onOpenStock360: () -> Unit,
    private val onRearTrim: (RearCameraTrim) -> Unit = {},
    onSoftwareRendering: (() -> Unit)? = null,
    telemetry: StateFlow<TelemetryState>,
    private val onHome: () -> Unit = {},
    private val manualPreview: PreviewInputs? = null,
    private val resizePreview: (View, Boolean) -> Boolean = { _, _ -> false },
) : CameraHudLayout(context, GlTargetId.FULL360, telemetry, onSoftwareRendering) {

    private val density = context.resources.displayMetrics.density
    private val gearSource = context.appEntryPoints().gearSource()
    private var ui = Full360Ui(initialAngle).let { if (gearSource.reversing) it.reversing() else it }
        set(value) {
            if (field == value) return
            if (field.angle != value.angle) loggedReverseZoom = null
            field = value
            syncControls()
            invalidate()
        }
    private val activeAngle get() = ui.angle
    private val hideDock = Runnable { ui = ui.idle() }
    private var rearTrim = RearCameraTrim.ZERO
    private var rearDraft: RearCameraTrim? = null
    private var rearPending: RearCameraTrim? = null
    private var loggedReverseZoom: Boolean? = null
    private var loggedDanger: WarnLevel? = null
    private var rearHudJob: Job? = null
    private var rearFit: RearFit? = null
    private var rearPane = RegionRect(0f, 0f, 1f, 1f)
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
            manualPreview?.let { inputs ->
                launch {
                    inputs.driving.collect {
                        if (trial != null || ui.menu) refreshTrial()
                    }
                }
                launch { inputs.automatic.collect { refreshTrial() } }
                launch { inputs.stock.changes.collect { refreshTrial() } }
                launch { inputs.pressure.collect { refreshTrial() } }
                launch { inputs.gate.thermalTier.collect { refreshTrial() } }
                launch { inputs.gate.engineInterruption.collect { refreshTrial() } }
                launch { inputs.gear.reverseEpochChanges.collect { refreshTrial() } }
            }
            launch { cameraTexture.engine.fullSourceSize.collect { invalidate() } }
            launch { cameraPreviewBridge.verifiedReverseSteering.sample.collect { if (gearSource.reversing) invalidate() } }
            launch {
                gearSource.reverseChanges.collect { reversing ->
                    if (reversing) enterReverse(internalRear = false)
                    syncControls()
                    invalidate()
                }
            }
        }
        restartDockTimer()
    }

    private fun restartDockTimer() {
        removeCallbacks(hideDock)
        postDelayed(hideDock, DOCK_IDLE_MS)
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
    private val guidePath = Path()
    private val regionPath = Path()
    private val vf3Paints = Vf3CarPaintSet()
    private var carColor: CarColor = CarColor.YELLOW
    private var quadOriginX = 0f
    private var quadOriginY = 0f
    private var quadWidth = 0f
    private var quadHeight = 0f
    private var quadLayout: QuadTwoPieceLayout? = null

    private val homeLabel = MoreItem.HOME.label

    private var orbit3dMode = false
    private var orbitLastX = 0f
    private var orbitLastY = 0f
    private var orbitDragging = false

    fun setOrbit3dMode(enabled: Boolean) {
        if (orbit3dMode == enabled) return
        orbit3dMode = enabled
        if (enabled) {
            cameraTexture.engine.orbitController.snapTo3dIso()
        } else {
            cameraTexture.engine.orbitController.snapToTopDown()
        }
        orbit3dButton.text = if (orbit3dMode) "2D" else "3D"
        orbit3dButton.contentDescription = if (orbit3dMode) "Switch to 2D" else "Switch to 3D"
        syncControls()
        cameraTexture.engine.requestOrbitRedraw()
        invalidate()
    }

    private val orbit3dButton = Button(context).apply {
        text = "3D"
        contentDescription = "Switch to 3D"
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
        background = GradientDrawable().apply {
            setColor(0xCC1E293B.toInt())
            cornerRadius = 10f * density
            setStroke((1.5f * density).roundToInt(), 0xFF38BDF8.toInt())
        }
        setOnClickListener {
            if (!gearSource.reversing && !calibrating) {
                setOrbit3dMode(!orbit3dMode)
            }
        }
    }

    /**
     * Real [Button] instead of a Canvas-drawn hit rect so TalkBack/UIAutomator see it (role,
     * contentDescription from `fullscreen_home_button`, pressed state list) and it is hidden +
     * untouchable unless the "Thêm" list is open. It is one row of that list.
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
        setColor(color)
    }

    private fun homeButtonBackground(): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), homeButtonDrawable(accentArgb))
        addState(intArrayOf(), homeButtonDrawable(DOCK_ARGB))
    }

    /** Puts the Home button in its row of the "Thêm" list and the speed chip on the reverse picture. */
    private fun syncControls(w: Int = width, h: Int = height) {
        if (w <= 1 || h <= 1) return
        val reversing = gearSource.reversing
        menuOpen = ui.menu
        speedChipAt = IntOffset(((w * (SURROUND_W + 1f) / 1600f) + 23f * density).roundToInt(), (16f * density).roundToInt())
            .takeIf { reversing }
        homeButton.visibility = if (ui.menu && !reversing) View.VISIBLE else View.GONE
        orbit3dButton.visibility = if (!reversing && !calibrating) View.VISIBLE else View.GONE
        val orbLp = orbit3dButton.layoutParams as? FrameLayout.LayoutParams
        if (orbLp != null) {
            val ow = (64f * density).roundToInt()
            val oh = (44f * density).roundToInt()
            val ol = (w - 148f * density).roundToInt().coerceAtLeast(0)
            val ot = (14f * density).roundToInt()
            if (orbLp.width != ow || orbLp.height != oh || orbLp.leftMargin != ol || orbLp.topMargin != ot) {
                orbLp.width = ow
                orbLp.height = oh
                orbLp.leftMargin = ol
                orbLp.topMargin = ot
                orbit3dButton.layoutParams = orbLp
            }
        }
        val row = moreRect(MoreItem.HOME, w.toFloat(), h.toFloat(), density)
        val lp = homeButton.layoutParams as FrameLayout.LayoutParams
        val l = row.left.toInt()
        val t = row.top.toInt()
        val bw = row.width.toInt()
        val bh = row.height.toInt()
        if (lp.width == bw && lp.height == bh && lp.leftMargin == l && lp.topMargin == t) return
        lp.width = bw
        lp.height = bh
        lp.leftMargin = l
        lp.topMargin = t
        homeButton.layoutParams = lp
    }

    private val railRect = RectF()
    private val rotCcwRect = RectF()
    private val rotCwRect = RectF()
    private val flipXRect = RectF()
    private val flipYRect = RectF()
    private val resetRect = RectF()
    private val doneRect = RectF()
    private var cameraMap: CameraMap = cameraPreviewBridge.quadConfig.cameraMap
    private var calibrations = QuadTileCalibration.defaults
    private var insets = emptyMap<CameraQuadrant, QuadTileInset>()
    private val pending = mutableMapOf<CameraViewAngle, QuadTileCalibration>()
    private var calibrating = false
    private var editsAllowed = false
    private var trial: ParkTrial? = null
    private var trialImage: TrialImage? = null
    private var trialJob: Job? = null
    private var trialAngle = CameraViewAngle.FRONT
    private var trialAccent = 0xFFFFDA7D.toInt()
    private var trialRowVisible = false
    private var trialTouch = false
    private val trialNames = arrayOf("360 trước", "Sau", "Trái", "Phải")
    private val trialExpiry = Runnable { refreshTrial() }

    private fun trialSide() = trialAngle == CameraViewAngle.LEFT || trialAngle == CameraViewAngle.RIGHT

    private fun trialEligible(): Boolean =
        manualPreview != null && isAttachedToWindow && isShown && density == 1f && height == 720 &&
            (width == 1600 || (trial != null && width == 1040)) && !calibrating && editsAllowed &&
            ui.view == Full360View.SPLIT && activeAngle == CameraViewAngle.FRONT &&
            cameraFreshness == CameraFreshness.LIVE && cameraMap == previewMap &&
            manualPreview.eligible(SystemClock.elapsedRealtime()) && trial?.current() != false

    private fun refreshTrial() {
        removeCallbacks(trialExpiry)
        if (trial == null && !ui.menu) return
        if (!trialEligible()) {
            endTrial()
            if (trialRowVisible) invalidate()
            return
        }
        if (trial == null && !trialRowVisible) invalidate()
        val inputs = manualPreview ?: return
        val can = inputs.driving.value?.atMs ?: return endTrial()
        val expiry = minOf(can, inputs.gl.trialFrameMs) + 500L
        postDelayed(trialExpiry, (expiry - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
    }

    private fun endTrial(restore: Boolean = true) {
        val old = trial ?: return
        trial = null
        prepareReverseChip = false
        old.stop()
        trialImage = null
        trialJob?.cancel()
        trialJob = null
        removeCallbacks(trialExpiry)
        // On resize failure the host recreates the current target, never dismiss R.
        if (restore && trialSide() && isAttachedToWindow) checkRestoreWidth()
        trialAngle = CameraViewAngle.FRONT
        invalidate()
    }

    private fun checkRestoreWidth() {
        if (!resizePreview(this, false)) android.util.Log.w("CameraOverlay", "Restoring full camera surface")
    }

    private fun beginTrial() {
        val inputs = manualPreview ?: return
        val parent = rearHudJob ?: return
        val start = inputs.driving.value ?: return
        if (trial != null || !trialEligible() || !ui.menu || !trialRowVisible) return
        val token = ParkTrial(inputs, start)
        if (!token.current()) return
        trial = token
        prepareReverseChip = true
        onTouched()
        trialRowVisible = false
        firstTap = null
        ui = ui.copy(menu = false, dock = false)
        refreshTrial()
        if (trial !== token) return
        trialJob = CoroutineScope(parent + Dispatchers.Main.immediate).launch {
            try {
                val pixels = withContext(Dispatchers.Default) {
                    previewLookup(previewMap) { isActive && token.current() }
                } ?: return@launch
                if (!trialEligible() || trial !== token) return@launch
                trialImage = TrialImage(token, pixels)
                invalidate()
                token.stopped.first { it }
            } finally {
                if (trial === token) endTrial()
            }
        }
    }

    private fun trialLabel(c: Canvas, x: Float, y: Float, w: Float, h: Float, label: String,
                           size: Float, ink: Int, bg: Int) {
        fillPaint.color = bg
        c.drawRect(x,y,x+w,y+h,fillPaint)
        centerTextPaint.color = ink
        centerTextPaint.textSize = size
        c.drawText(label,x+w/2,y+(h-centerTextPaint.ascent()-centerTextPaint.descent())/2,centerTextPaint)
    }

    private fun drawTrial(c: Canvas) {
        val dark = 0xFF101923.toInt()
        val title = when (trialAngle) {
            CameraViewAngle.LEFT -> "Xi nhan trái"
            CameraViewAngle.RIGHT -> "Xi nhan phải"
            CameraViewAngle.REAR -> "Sau"
            else -> "360 trước"
        }
        trialLabel(c,0f,0f,532f,38f,"THỬ NGHIỆM  •  $title",22f,trialAccent,dark)
        trialLabel(c,0f,38f,532f,38f,"Chưa xác minh • Không dùng đo khoảng cách",21f,Color.WHITE,dark)
        trialLabel(c,158f,560f,216f,64f,"Thoát xem thử",22f,dark,trialAccent)
        for ((i, angle) in CameraMap.angles.withIndex()) {
            val selected = angle == trialAngle
            val name = trialNames[i]
            trialLabel(c,i*133f,640f,133f,80f,name,21f,if (selected) dark else Color.WHITE,
                if (selected) trialAccent else dark)
        }
    }

    fun updateDrivingState(state: com.magicpro97.za002launcher.domain.DrivingState) {
        val allowed = state == com.magicpro97.za002launcher.domain.DrivingState.PARKED
        if (!allowed) endTrial()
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
    init {
        isFocusable = true
        isFocusableInTouchMode = true
        cameraTexture.engine.attachOrbitContext(context)
        addView(homeButton, LayoutParams(0, 0, Gravity.TOP or Gravity.START))
        addView(orbit3dButton, LayoutParams(0, 0, Gravity.TOP or Gravity.START))
        applyTheme(isNight)
    }

    fun applyTheme(night: Boolean) {
        val p = launcherPalette(night)
        trialAccent = if (night) 0xFFEABD6E.toInt() else 0xFFFFDA7D.toInt()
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
        syncControls(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    // The gear collector and coordinator may arrive in either order. Revoke first,
    // then update the existing texture before waiting for Compose/HUD traversal.
    // Window ownership, OEM yield and camera demand remain with the coordinator.
    private fun enterReverse(internalRear: Boolean) {
        val next = ui.reversing(internalRear)
        val publish = trial != null || calibrating || ui != next
        endTrial()
        calibrating = false
        selectedTile = null
        clearGesture()
        ui = next
        if (internalRear && publish && isAttachedToWindow) renderFull360(null)
    }

    fun setActiveAngle(angle: CameraViewAngle) {
        if (gearSource.reversing && angle == CameraViewAngle.REAR) {
            enterReverse(internalRear = true)
            return
        }
        if (activeAngle == angle) {
            if (trial != null) refreshTrial()
            return
        }
        endTrial()
        calibrating = false
        selectedTile = null
        clearGesture()
        ui = ui.show(angle)
    }

    fun updateCameraMap(map: CameraMap) {
        if (cameraMap == map) return
        endTrial()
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
        endTrial(restore = false)
        removeCallbacks(hideDock)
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

    override fun drawHud(canvas: Canvas) = renderFull360(canvas)

    // A null canvas publishes the same layout early, without drawing a second HUD.
    private fun renderFull360(canvas: Canvas?) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        if (trial != null && !trialEligible()) endTrial()
        val preview = trialImage
        val previewSide = preview != null && trialSide()
        val railH = if (calibrating) 64f * density else 0f
        val panes = if (previewSide) {
            val turn = turnPanes(TURN_SCREEN_W, h)
            Full360Panes(turn.surround, listOf(CameraPane(trialAngle, turn.camera)))
        } else full360Panes(ui.view, if (preview != null) trialAngle else activeAngle, w, (h - railH).coerceAtLeast(1f))
        val all = activeAngle == CameraViewAngle.ALL_4
        val main = panes.cameras.firstOrNull()
        val reversing = gearSource.reversing && activeAngle == CameraViewAngle.REAR
        val edited = calibrations + pending
        val use3d = orbit3dMode && !calibrating && !reversing
        val ultraClose = latestDetect?.surround?.let { s ->
            com.magicpro97.za002launcher.domain.adas.isUltraClose(s.front.closestDistanceM) ||
                com.magicpro97.za002launcher.domain.adas.isUltraClose(s.rear.closestDistanceM) ||
                com.magicpro97.za002launcher.domain.adas.isUltraClose(s.left.closestDistanceM) ||
                com.magicpro97.za002launcher.domain.adas.isUltraClose(s.right.closestDistanceM)
        } == true
        val spec = GlRenderSpec(
            when {
                use3d -> GlLayoutMode.ORBIT_3D
                !all -> GlLayoutMode.FULL360_SPLIT
                calibrating -> GlLayoutMode.QUAD_TWO_PIECE_CALIB
                else -> GlLayoutMode.QUAD_TWO_PIECE_VIEW
            },
            cameraPreviewBridge.quadConfig.feedMode, cameraMap, main?.angle ?: activeAngle,
            insets = insets,
            calibrations = draft?.let { warp -> selectedTile?.let { edited + (it to warp) } } ?: edited,
            calibrateMiniQuad = calibrating && !editingRear, selectedCalibAngle = effectiveCalibrationAngle(),
            swapSrcAngle = selectedTile?.takeIf { swapTarget != null },
            swapDstAngle = swapTarget, placeholderArgb = panelArgb, bgArgb = bgArgb,
            primaryRectPx = main?.rect ?: panes.surround, secondaryRectPx = panes.surround.takeIf { main != null },
            rearTrim = rearDraft ?: rearPending ?: rearTrim,
            reverseZoom = reversing && !editingRear,
            rearFill = !editingRear,
            extraPanes = panes.cameras.drop(1), trial = preview,
            ultraCloseAlert = ultraClose,
        )
        renderSpec(spec)
        if (canvas == null) return
        val (sourceW, sourceH) = cameraTexture.engine.fullSourceSize.value
        rearFit = spec.rearFit(sourceW, sourceH)

        if (use3d) {
            drawLabel(canvas, "3D Surround", w / 2f)
            drawCloseButton(canvas, w, density, fillPaint, strokePaint)
            return
        }

        // Without a picture keep the signal-loss message, but never paint old tracks.
        if (!signalMaskActive()) {
            panes.surround?.let { drawQuad(canvas, it.left, it.top, it.width, it.height) }
            if (preview == null) for (pane in panes.cameras) drawCamera(canvas, pane, spec, reversing)
            if (all) drawLabel(canvas, "4 camera", w / 2f)
        } else if (reversing && main != null) {
            drawReverseHud(canvas, main.rect, rearFit, !editingRear)
        }

        if (calibrating) drawCalibrationRail(canvas, 12f * density, h - railH, w, railH)
        if (preview != null) drawTrial(canvas)
        else if (ui.dock && !calibrating) drawDock(canvas, w, h)
        drawCloseButton(canvas, w, density, fillPaint, strokePaint)
    }

    /** One camera with its boxes, name and, for the rear, the guide lines and the warning. */
    private fun drawCamera(canvas: Canvas, pane: CameraPane, spec: GlRenderSpec, reversing: Boolean) {
        val tile = pane.rect
        val fit = rearFit.takeIf { pane.angle == CameraViewAngle.REAR }
        val rearRisk = if (reversing) latestDetect?.surround?.rear?.takeIf {
            android.os.SystemClock.elapsedRealtime() - it.updatedAtMs in 0L..REVERSE_FRESH_MS
        } else null
        if (fit != null) rearPane = tile
        if (fit != null && loggedReverseZoom != spec.reverseZoom) {
            loggedReverseZoom = spec.reverseZoom
            context.applicationLog().writeProbe("cam rear-fit reverse=${spec.reverseZoom} feed=${spec.feedMode} roll=${fit.rollDeg} " +
                "view=${width}x${height} density=$density slot=${cameraMap.slot(CameraViewAngle.REAR)} " +
                "src=${fit.sourceWidth.toInt()}x${fit.sourceHeight.toInt()} renderedRect=${fit.renderedRearRect} scale=${fit.scale}")
        }
        canvas.withClip(tile.left, tile.top, tile.right, tile.bottom) {
            if (cameraSource == AdasSource.CAMERA || cameraTexture.isAvailable && latestDetect != null) {
                drawTracks(this, pane, fit, spec, rearRisk)
            } else {
                drawWaiting(this, tile)
            }
        }
        if (fit != null && (reversing || cameraSource == AdasSource.CAMERA)) {
            drawReverseHud(canvas, tile, fit, !editingRear)
        }
        if (!reversing) {
            drawLabel(canvas, CAMERA_NAMES.getValue(pane.angle), tile.centerX)
            return
        }
        val danger = rearRisk?.takeIf { it.isRearDanger() }?.topTracks?.firstOrNull()?.warning
        if (danger?.level != loggedDanger) {
            loggedDanger = danger?.level
            context.applicationLog().writeProbe("cam rear-warn shown=${danger?.level ?: "none"} " +
                "ageMs=${latestDetect?.surround?.rear?.updatedAtMs?.let { android.os.SystemClock.elapsedRealtime() - it }}")
        }
        if (danger == null) return
        val text = "CẢNH BÁO SAU · " +
            if (danger.unmeasuredOn(SurroundSide.REAR)) "${danger.objectClass.displayName} ?" else danger.label
        textPaint.textSize = 18f * density
        val right = closeRect(width.toFloat(), density).left - 16f * density
        val left = right - textPaint.measureText(text) - 28f * density
        fillPaint.color = if (danger.level == WarnLevel.RED) dangerArgb else amberArgb
        canvas.drawRoundRect(left, 20f * density, right, 56f * density, 10f * density, 10f * density, fillPaint)
        textPaint.color = Color.WHITE
        canvas.drawText(text, left + 14f * density, 44f * density, textPaint)
    }

    private fun drawTracks(canvas: Canvas, pane: CameraPane, fit: RearFit?, spec: GlRenderSpec, rearRisk: SideRiskSummary?) {
        val tile = pane.rect
        val source = CameraHudSource(cameraPreviewBridge, pane.angle, tile.width, tile.height)
        val tx = source.crop
        val image = fit?.imageRect
        val det = latestDetect ?: return
        val side = when (pane.angle) {
            CameraViewAngle.REAR -> SurroundSide.REAR
            CameraViewAngle.LEFT -> SurroundSide.LEFT
            CameraViewAngle.RIGHT -> SurroundSide.RIGHT
            else -> SurroundSide.FRONT
        }
        val tracks = if (spec.reverseZoom) rearRisk?.topTracks.orEmpty() else det.surround.summaryFor(side).topTracks
        if (tracks.isEmpty() || det.frameWidth <= 0 || det.frameHeight <= 0) return
        if (image != null) {
            canvas.rotate(fit.rollDeg, image.left + image.width / 2f, image.top + image.height / 2f)
            canvas.clipRect(image.left, image.top, image.right, image.bottom)
        }
        val sx = (image?.width ?: (source.widthPx * tx.scale)) / det.frameWidth.toFloat()
        val sy = (image?.height ?: (source.heightPx * tx.scale)) / det.frameHeight.toFloat()
        val imageTop = image?.top ?: (tile.top + tx.offsetY)
        strokePaint.strokeWidth = 3f * density
        textPaint.textSize = 14f * density
        for (track in tracks) {
            val tr = track.warning
            val col = when (tr.level) {
                WarnLevel.RED -> dangerArgb
                WarnLevel.ORANGE -> amberArgb
                else -> greenArgb
            }
            val (bl, br) = tr.screenSpan(
                image?.left ?: (tile.left + tx.offsetX), det.frameWidth * sx,
                det.frameWidth.toFloat(), mirrored = spec.reverseZoom,
            )
            val bt = imageTop + tr.top * sy
            val bb = imageTop + tr.bottom * sy
            strokePaint.color = col
            canvas.drawRoundRect(bl, bt, br, bb, 8f * density, 8f * density, strokePaint)
            val metres = if (tr.unmeasuredOn(side)) "?" else metresText(tr.distanceM)
            val tag = "${tr.objectClass.displayName} $metres"
            val tw = textPaint.measureText(tag) + 14f * density
            val th = 24f * density
            // The name stays readable when the box starts above or left of the tile.
            val tagLeft = bl.coerceAtLeast(tile.left + 4f)
            val tagBottom = bt.coerceAtLeast(tile.top + 8f + th)
            fillPaint.color = col
            canvas.drawRoundRect(tagLeft, tagBottom - th, tagLeft + tw, tagBottom, 6f * density, 6f * density, fillPaint)
            textPaint.color = Color.WHITE
            canvas.drawText(tag, tagLeft + 7f * density, tagBottom - 6f * density, textPaint)
        }
    }

    private fun drawWaiting(canvas: Canvas, tile: RegionRect) {
        centerTextPaint.textSize = 18f * density
        if (cameraSource == AdasSource.CAMERA_YIELDED) {
            centerTextPaint.color = amberArgb
            canvas.drawText("Camera đang được ứng dụng khác sử dụng", tile.centerX, tile.centerY - 12f * density, centerTextPaint)
            centerTextPaint.textSize = 14f * density
            centerTextPaint.color = inkDimArgb
            canvas.drawText("Đang chờ camera được giải phóng…", tile.centerX, tile.centerY + 12f * density, centerTextPaint)
        } else {
            centerTextPaint.color = inkDimArgb
            canvas.drawText("Đang kết nối luồng Camera 360…", tile.centerX, tile.centerY, centerTextPaint)
        }
    }

    private fun drawLabel(canvas: Canvas, text: String, centerX: Float) =
        drawCameraLabel(canvas, text, centerX, 30f * density, density, centerTextPaint)

    private fun drawDock(canvas: Canvas, w: Float, h: Float) {
        fillPaint.color = DOCK_ARGB
        canvas.drawRect(0f, h - DOCK_H_DP * density, w, h, fillPaint)
        for (item in DockItem.entries) {
            val cell = dockRect(item, w, h, density)
            if (item.ordinal > 0) {
                strokePaint.color = 0x1CFFFFFF
                strokePaint.strokeWidth = density
                canvas.drawLine(cell.left, cell.top + 10f * density, cell.left, cell.bottom - 10f * density, strokePaint)
            }
            val color = if (ui.isOn(item)) DOCK_ON_ARGB else DOCK_INK_ARGB
            drawDockIcon(canvas, item, cell.centerX, cell.top + 16f * density, density, color, fillPaint, strokePaint)
            centerTextPaint.color = color
            centerTextPaint.textSize = 14f * density
            canvas.drawText(item.label, cell.centerX, cell.bottom - 11f * density, centerTextPaint)
        }
        trialRowVisible = ui.menu && trial == null && trialEligible()
        if (trialRowVisible && !handler.hasCallbacks(trialExpiry)) refreshTrial()
        if (!ui.menu) return
        if (trialRowVisible) trialLabel(canvas, 1400f, 320f, 200f, 64f, "Thử căn 360", 22f, trialAccent, DOCK_ARGB)
        for (item in MoreItem.entries) {
            if (item == MoreItem.HOME) continue // The real button.
            val row = moreRect(item, w, h, density)
            fillPaint.color = DOCK_ARGB
            canvas.drawRect(row.left, row.top, row.right, row.bottom, fillPaint)
            centerTextPaint.color = if (item == MoreItem.CALIBRATE && !editsAllowed) 0xFF787E8A.toInt() else DOCK_INK_ARGB
            centerTextPaint.textSize = 16f * density
            canvas.drawText(item.label, row.centerX, row.centerY + 6f * density, centerTextPaint)
        }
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

        val name = CAMERA_NAMES.getValue(target)
        val labelMaxW = (rotCcwRect.left - pad - 12f * density).coerceAtLeast(80f * density)
        val summary = buildString {
            append("$name · Cam ${slot.quadrant} · ${slot.rotationDeg}°")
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
            rearDraft = RearCameraTrim.of(trim.panX + dx / rearPane.width, trim.panY + dy / rearPane.height, trim.rollDeg + roll)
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

        // Lines that follow the wheel speak for themselves; say so only when they do not.
        if (rawAngle != null) return
        centerTextPaint.textSize = 13f * density
        centerTextPaint.color = Color.WHITE
        fillPaint.color = 0xFF09101E.toInt()
        val label = fitText(
            "Vạch cố định",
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
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            trialTouch = trial != null || (ui.menu && trialRowVisible && x >= 1400f && y in 320f..<384f)
        }
        if (trialTouch || trial != null) {
            if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) trialTouch = false
            if (event.actionMasked == MotionEvent.ACTION_UP && trialTouch) {
                if (trial == null) {
                    if (ui.menu && x >= 1400f && y in 320f..<384f) beginTrial()
                } else if (!trialEligible()) endTrial()
                else if (closeTouchRect(width.toFloat(), density).containsPoint(x,y)) {
                    endTrial()
                    onClose()
                } else if (x in 158f..<374f && y in 560f..<624f) endTrial()
                else if (trialImage != null && x in 0f..<532f && y in 640f..<720f) {
                    val side = trialSide()
                    trialAngle = CameraMap.angles[(x / 133f).toInt()]
                    if (side != trialSide() && !resizePreview(this, trialSide())) endTrial()
                    onTouched()
                    invalidate()
                }
            }
            return true
        }
        if (orbit3dMode && !calibrating && !gearSource.reversing) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    onTouched()
                    orbitLastX = x
                    orbitLastY = y
                    orbitDragging = !closeTouchRect(width.toFloat(), density).containsPoint(x, y)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (orbitDragging) {
                        val dx = x - orbitLastX
                        val dy = y - orbitLastY
                        orbitLastX = x
                        orbitLastY = y
                        cameraTexture.engine.orbitController.onDrag(dx, dy)
                        cameraTexture.engine.requestOrbitRedraw()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!orbitDragging && closeTouchRect(width.toFloat(), density).containsPoint(x, y)) {
                        onClose()
                    }
                    orbitDragging = false
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    orbitDragging = false
                    return true
                }
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onTouched()
                if (ui.dock) restartDockTimer()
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
                    closeTouchRect(width.toFloat(), density).containsPoint(x, y) -> onClose()
                    gearSource.reversing -> Unit // Nothing on the picture may take the rear camera away.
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
                    !calibrating -> onTap(x, y, event.eventTime)
                }
            }
        }
        return true
    }

    private fun onTap(x: Float, y: Float, atMs: Long) {
        val w = width.toFloat()
        val h = height.toFloat()
        val more = MoreItem.entries.firstOrNull { ui.menu && moreRect(it, w, h, density).containsPoint(x, y) }
        val dock = DockItem.entries.firstOrNull { ui.dock && dockRect(it, w, h, density).containsPoint(x, y) }
        if (more != null || dock != null) firstTap = null
        when {
            more != null -> choose(more)
            dock == DockItem.MORE -> ui = ui.copy(menu = !ui.menu)
            dock?.angle != null -> select(ui.show(dock.angle))
            dock?.view != null -> select(ui.toggle(dock.view))
            else -> onTapPicture(x, y, atMs)
        }
    }

    /** [atMs] is when the finger left the screen, so a busy main thread cannot break a double tap. */
    private fun onTapPicture(x: Float, y: Float, atMs: Long) {
        val panes = full360Panes(ui.view, activeAngle, width.toFloat(), height.toFloat())
        val surround = panes.surround?.takeIf { it.containsPoint(x, y) }
        val angle = surround?.let { surroundAngleAt(x - it.left, y - it.top, it.width, it.height) }
        val first = firstTap
        if (first != null && atMs - first.atMs <= DOUBLE_TAP_MS && hypot(x - first.x, y - first.y) <= 48f * density) {
            firstTap = null
            select(first.before.zoom(first.angle))
        } else {
            val camera = angle ?: panes.cameras.firstOrNull { it.rect.containsPoint(x, y) }?.angle ?: activeAngle
            firstTap = FirstTap(x, y, atMs, camera, ui)
            if (angle != null) select(ui.show(angle)) else ui = ui.tapPicture()
        }
        if (ui.dock) restartDockTimer()
    }

    /** What the screen was before a tap that may turn out to be the first of two. */
    private class FirstTap(val x: Float, val y: Float, val atMs: Long, val angle: CameraViewAngle, val before: Full360Ui)

    private var firstTap: FirstTap? = null

    private fun choose(item: MoreItem) {
        when (item) {
            MoreItem.ALL_4 -> select(ui.show(CameraViewAngle.ALL_4))
            MoreItem.STOCK -> onOpenStock360()
            MoreItem.HOME -> Unit // The real button.
            MoreItem.CALIBRATE -> if (editsAllowed) {
                ui = ui.copy(view = Full360View.SPLIT, menu = false)
                calibrating = true
                selectedTile = if (activeAngle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else activeAngle
                refreshValues()
            }
        }
    }

    private fun select(next: Full360Ui) {
        val before = activeAngle
        ui = next
        if (next.angle != before) onSelectAngle(next.angle)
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
