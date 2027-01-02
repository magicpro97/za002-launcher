package com.magicpro97.za002launcher.camera

import android.os.Handler
import android.os.SystemClock
import android.content.Intent
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.signals.TurnSignals
import com.magicpro97.za002launcher.detect.AdasSource
import com.magicpro97.za002launcher.detect.CameraDemand
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.ScreenCaptureService
import com.magicpro97.za002launcher.domain.camera.CameraScreen
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.detect.TurnCameraTrial
import com.magicpro97.za002launcher.detect.TurnSignalCameraController
import com.magicpro97.za002launcher.detect.cameraDemand
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.detect.isParkedForTurnCamera
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.ui.HomeViewModel
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.magicpro97.za002launcher.detect.AdasAlertHost
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.detect.AlertInputs
import android.Manifest
import android.content.ComponentName
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** Decides which camera surface is up: reverse and hazard 360, side views, the driver's own choice and the stock app. */
internal class CameraCoordinator(
    private val activity: MainActivity,
    private val viewModel: HomeViewModel,
    private val appLog: AppLog,
    private val gearSource: GearSource,
    private val drivingLock: DrivingLock,
    private val turnSignals: TurnSignals,
    private val stock360: Stock360Handover,
    private val launcherWindow: LauncherWindow,
    private val detectGate: DetectGate,
    private val cameraPreviewBridge: CameraPreviewBridge,
    private val mainHandler: Handler,
) {

    val turnSignalController = TurnSignalCameraController()
    val startupAroundCarCheck = StartupAroundCarCheck()
    var lastTelemetryTurnLeft = false
    var lastTelemetryTurnRight = false
    var lastTelemetryHazard = false

    private var screen = CameraScreen()
    val currentSideOverlay: SideCamOverlay get() = screen.side
    val fullScreen360Open: Boolean get() = screen.full360
    val fullScreen360Angle: CameraViewAngle get() = screen.angle
    // Last main-owned camera priority evaluation; unknown until the first evaluation.
    var ownBarsPriorityBlocked = true
        private set

    val turnSignalExpiryRunnable = Runnable {
        evaluateTurnSignalOverlay(
            leftSignal = lastTelemetryTurnLeft,
            rightSignal = lastTelemetryTurnRight,
            hazard = lastTelemetryHazard,
        )
    }

    private val screenExpiryRunnable = Runnable {
        val next = screen.expired(SystemClock.elapsedRealtime()) ?: return@Runnable
        appLog.writeProbe("cam 360 close idle angle=${screen.angle} auto=${screen.auto}")
        close(next)
    }

    /** The one timer behind [CameraScreen.closesAtMs]. */
    private fun scheduleScreenExpiry() {
        mainHandler.removeCallbacks(screenExpiryRunnable)
        screen.closesAtMs?.let {
            mainHandler.postDelayed(screenExpiryRunnable, (it - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        }
    }

    private var settling = false
    private var settledDemand: (() -> Unit)? = null

    /**
     * Going from one camera screen to the next hides the first before it shows the second. The camera only hears
     * what is wanted at the end: hearing "nothing" in between closed it, and it took a second to open again.
     */
    private fun settle(change: () -> Unit) {
        if (settling) return change()
        settling = true
        try {
            change()
        } finally {
            settling = false
            settledDemand.also { settledDemand = null }?.invoke()
        }
    }

    fun evaluateTurnSignalOverlay(leftSignal: Boolean, rightSignal: Boolean, hazard: Boolean) =
        settle { followSignals(leftSignal, rightSignal, hazard) }

    private fun followSignals(
        leftSignal: Boolean,
        rightSignal: Boolean,
        hazard: Boolean,
    ) {
        if (stock360.blocked()) return
        val now = SystemClock.elapsedRealtime()
        // Telemetry follows gearSource a moment later; its old R must not hold the rear view after R has ended.
        val gear = if (gearSource.reversing) "R" else viewModel.telemetry.value.gear.takeIf { it != "R" }
        val uiState = viewModel.uiState.value
        val next = turnSignalController.update(
            leftSignal = leftSignal,
            rightSignal = rightSignal,
            hazard = hazard,
            turnSignalCamEnabled = uiState.turnSignalCamEnabled,
            fullScreen360Open = fullScreen360Open && !screen.afterReverse,
            nowMs = now,
            gear = gear,
            autoOpen360OnHazard = uiState.autoOpen360OnHazard,
            autoOpen360OnReverse = uiState.autoOpen360OnReverse,
        )
        mainHandler.removeCallbacks(turnSignalExpiryRunnable)
        turnSignalController.nextExpiryDelayMs(now)?.let { delayMs ->
            mainHandler.postDelayed(turnSignalExpiryRunnable, delayMs)
        }
        if (next != currentSideOverlay) {
            appLog.writeProbe(
                "cam turn left=$leftSignal right=$rightSignal hazard=$hazard gear=$gear side=$next",
            )
            screen = screen.showingSide(next)
            applyCameraOverlayVisibility()
        }

        // Handle full-screen 360 auto-open / auto-close driven by vehicle signals.
        val before = screen
        val asked = before.follow(turnSignalController.requestedFull360, now) ?: return
        screen = asked
        if (asked.full360 == before.full360 && asked.angle == before.angle && asked.auto == before.auto) {
            applyCameraOverlayVisibility() // A closed signal view is over: nothing to show, but R stops being watched.
            return
        }
        if (asked.afterReverse) {
            // A turn signal that is already on goes first; the front camera is then never drawn.
            evaluateTurnSignalOverlay(leftSignal, rightSignal, hazard)
            if (screen != asked) return
        }
        if (asked.full360) {
            appLog.writeProbe("cam auto-360 angle=${asked.angle} gear=$gear hazard=$hazard")
            cameraPreviewBridge.setTurnCameraTrial(null)
            mainHandler.removeCallbacks(turnSignalExpiryRunnable)
            applyCameraOverlayVisibility()
        } else {
            // The signal is over: close the auto-opened 360 and resume ADAS.
            appLog.writeProbe("cam auto-360 close gear=$gear")
            applyCameraOverlayVisibility()
            evaluateTurnSignalOverlay(leftSignal, rightSignal, hazard) // re-arm side overlay
        }
    }

    /** Tells the capture service what the visible surfaces need, starting it when nobody is listening yet. */
    fun reconcileCameraDemand(overlayUp: Boolean, overlayRequested: Boolean) {
        val rearWatch = cameraPreviewBridge.rearWatch
        val internalReverse = gearSource.reversing && viewModel.uiState.value.autoOpen360OnReverse
        val trial = cameraPreviewBridge.turnCameraTrial.value != null
        val demand = cameraDemand(
            homeVisible = launcherWindow.visible,
            adasEnabled = detectGate.enabled,
            cameraPermission = activity.hasCameraPermission(),
            overlayVisible = overlayUp || rearWatch || (launcherWindow.visible && (overlayRequested || trial || activity.bodyPreview)),
            stock = stock360.blocked(),
            oemReverse = gearSource.reversing && !internalReverse,
            internalReverse = internalReverse,
            driving = gearSource.gear == "D" || gearSource.gear == "N",
        )
        cameraPreviewBridge.cameraDemand = demand
        if (stock360.blocked()) return
        val reconcile = cameraPreviewBridge.reconcileCamera
        if (reconcile != null) {
            reconcile(demand)
        } else if (demand != CameraDemand.Idle) {
            runCatching {
                ContextCompat.startForegroundService(
                    activity,
                    Intent(activity, ScreenCaptureService::class.java)
                        .setAction(ScreenCaptureService.ACTION_RECONCILE_CAMERA),
                )
            }.onFailure {
                detectGate.reportCameraError("foreground-start")
                appLog.writeProbe("cam demand start failed: ${it.javaClass.simpleName}")
            }
        }
    }

    fun dismissTurnSignalOverlay() {
        val now = SystemClock.elapsedRealtime()
        turnSignalController.dismissCurrentTurn(now)
        screen = screen.copy(side = SideCamOverlay.NONE)
        mainHandler.removeCallbacks(turnSignalExpiryRunnable)
        turnSignalController.nextExpiryDelayMs(now)?.let { delayMs ->
            mainHandler.postDelayed(turnSignalExpiryRunnable, delayMs)
        }
        applyCameraOverlayVisibility()
    }

    internal fun applyCameraOverlayVisibility() {
        scheduleScreenExpiry()
        val cameraPriority = gearSource.reversing || fullScreen360Open || stock360.blocked()
        val barPriority = cameraPriority || currentSideOverlay != SideCamOverlay.NONE
        if (ownBarsPriorityBlocked != barPriority) {
            ownBarsPriorityBlocked = barPriority
            activity.ownBarsPriorityChanged(barPriority)
        }
        if (cameraPriority) activity.fullscreenHome.dismiss("camera-priority")
        cameraPreviewBridge.requestedSideOverlay = if (fullScreen360Open) SideCamOverlay.NONE else currentSideOverlay
        cameraPreviewBridge.fullScreen360Open = fullScreen360Open
        cameraPreviewBridge.rearWatch = gearSource.reversing && screen.rearWatch
        cameraPreviewBridge.fullScreen360Angle = fullScreen360Angle

        val host = activity.cameraOverlayHost
        val hasOverlayPerm = host?.canDrawOverlays() == true
        viewModel.onOverlayPermissionChanged(hasOverlayPerm)

        host?.requestTarget(when {
            !hasOverlayPerm -> null
            fullScreen360Open -> GlTargetId.FULL360
            currentSideOverlay != SideCamOverlay.NONE -> GlTargetId.SIDE_CAM
            else -> null
        })
        val overlayShown = if (host == null || !hasOverlayPerm) {
            false
        } else if (fullScreen360Open) {
            host.hideSideOverlay()
            host.showOrUpdateFull360(true, fullScreen360Angle, openedByCar = screen.auto || gearSource.reversing)
        } else {
            host.hideFull360()
            host.showOrUpdateSideOverlay(currentSideOverlay)
        }
        val offerReopen = cameraPreviewBridge.rearWatch
        host?.showReopenReverse(offerReopen) { reopenReverse("button") }
        if (offerReopen && !reopenOffered) logCover()
        reopenOffered = offerReopen
        host?.watchRear((overlayShown && fullScreen360Open) || cameraPreviewBridge.rearWatch)
        val overlayRequested = fullScreen360Open || currentSideOverlay != SideCamOverlay.NONE
        appLog.writeProbe(
            "cam overlay apply perm=$hasOverlayPerm hwUnavailable=${host?.overlayHardwareUnavailable} " +
                "overlayShown=${overlayShown && overlayRequested} full360=${fullScreen360Open} side=${currentSideOverlay}",
        )
        if (overlayShown) {
            viewModel.setFallbackOverlayState(SideCamOverlay.NONE, false, fullScreen360Angle)
        } else {
            host?.hideSideOverlay()
            host?.hideFull360()
            viewModel.setFallbackOverlayState(
                sideOverlay = if (fullScreen360Open) SideCamOverlay.NONE else currentSideOverlay,
                full360Open = fullScreen360Open,
                full360Angle = fullScreen360Angle,
            )
        }
        val demand = { reconcileCameraDemand(overlayShown && overlayRequested, overlayRequested) }
        if (settling) settledDemand = demand else demand()
    }

    /** Every way into the 360 ends here in R: only the rear view may open, and only after the driver closed it. */
    private fun reopenReverse(from: String) {
        val reopened = screen.reopenedInReverse()
        if (reopened == null) {
            appLog.writeProbe("cam reverse reopen ignored from=$from why=${if (screen.full360) "already-open" else "not-closed-by-driver"} " +
                "angle=${screen.angle} auto=${screen.auto} dismissed=${screen.dismissed}")
            return
        }
        screen = reopened
        appLog.writeProbe("cam reverse reopened by driver from=$from")
        applyCameraOverlayVisibility()
    }

    private var reopenOffered = false

    /** Which app stands in front when the rear view is closed: with it over Home, only the floating button is left. */
    private fun logCover() {
        val homeShown = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        activity.lifecycleScope.launch {
            val app = withContext(Dispatchers.IO) { activity.fullscreenHome.lastResumedPackage() }
            appLog.writeProbe("cam reverse closed homeShown=$homeShown front=$app")
        }
    }

    fun open360Entry() {
        if (gearSource.reversing) return reopenReverse("360")
        mainHandler.removeCallbacks(activity.panes.restorePaneRunnable)
        if (viewModel.uiState.value.replaceStock360Enabled) {
            openFullScreen360(CameraViewAngle.FRONT)
        } else {
            launchStock360AppFullScreen(overrideComponent = null)
        }
    }

    fun openFullScreen360(angle: CameraViewAngle) {
        if (gearSource.reversing) return reopenReverse("camera-$angle")
        if (stock360.blocked()) return
        cameraPreviewBridge.setTurnCameraTrial(null)
        screen = screen.openedByDriver(angle, SystemClock.elapsedRealtime())
        turnSignalController.reset()
        mainHandler.removeCallbacks(turnSignalExpiryRunnable)
        applyCameraOverlayVisibility()
    }

    fun selectFullScreen360Angle(angle: CameraViewAngle) {
        if (gearSource.reversing) return // Nothing takes the rear camera away in R.
        screen = screen.copy(angle = angle)
        applyCameraOverlayVisibility()
    }

    /** The driver touched the full screen: the time until it closes starts again. */
    fun touchFullScreen360() {
        screen = screen.touched(SystemClock.elapsedRealtime())
        scheduleScreenExpiry()
    }

    fun closeFullScreen360() {
        startupAroundCarCheck.onUserDismiss()
        if (fullScreen360Open) close(screen.closedByDriver())
    }

    private fun close(closed: CameraScreen) = settle {
        screen = closed
        applyCameraOverlayVisibility()
        evaluateTurnSignalOverlay(
            leftSignal = lastTelemetryTurnLeft,
            rightSignal = lastTelemetryTurnRight,
            hazard = lastTelemetryHazard,
        )
    }

    fun setTurnCameraTrial(trial: TurnCameraTrial?) {
        if (trial == null && cameraPreviewBridge.turnCameraTrial.value == null) return
        if (trial != null) {
            val t = viewModel.telemetry.value
            if (viewModel.drivingStateNow() != DrivingState.PARKED || gearSource.reversing ||
                activity.pausedByExternalApp || !isParkedForTurnCamera(gearSource, drivingLock) || t.gear != "P" ||
                t.turnLeft || t.turnRight || t.hazard || fullScreen360Open ||
                currentSideOverlay != SideCamOverlay.NONE || cameraPreviewBridge.quadConfig.feedMode != CameraFeedMode.QUAD_2X2
            ) return
            if (!activity.hasCameraPermission()) {
                // Do not use the ADAS permission callback: it would enable detection.
                activity.turnCameraPermissionRequest.launch(Manifest.permission.CAMERA)
                return
            }
        }
        cameraPreviewBridge.setTurnCameraTrial(trial)
        applyCameraOverlayVisibility()
    }

    fun confirmTurnCameraLayout(dvr: Boolean) {
        val trial = cameraPreviewBridge.turnCameraTrial.value ?: return
        if (gearSource.reversing || trial.dvrLayout != dvr || fullScreen360Open || activity.pausedByExternalApp ||
            !isParkedForTurnCamera(gearSource, drivingLock) || detectGate.source != AdasSource.CAMERA
        ) return
        viewModel.confirmTurnCameraLayout(trial)
    }

    var stockToken: Long? = null
    var stockLaunched = false
    fun launchStock360FromOverlay() = launchStock360AppFullScreen(null)

    fun clearStockHandover() {
        stockToken?.let { stock360.cancel(it) }
        stockToken = null
        stockLaunched = false
    }

    internal fun launchStock360AppFullScreen(overrideComponent: ComponentName?) {
        if (gearSource.reversing) return reopenReverse("stock-360")
        if (stock360.blocked()) return
        val component = overrideComponent ?: activity.appGrid.find360Component()
        if (component == null) {
            activity.toast("Chưa cài camera 360 gốc")
            return
        }
        val token = stock360.begin() ?: return
        stockToken = token
        appLog.writeProbe("cam stock pending token=$token atNs=${SystemClock.elapsedRealtimeNanos()}")
        val expires = SystemClock.elapsedRealtime() + 1_000L
        val before = screen
        screen = screen.closed().copy(side = SideCamOverlay.NONE)
        cameraPreviewBridge.setTurnCameraTrial(null)
        mainHandler.removeCallbacks(activity.panes.restorePaneRunnable)
        applyCameraOverlayVisibility()

        val restore = {
            clearStockHandover()
            screen = before.copy(side = screen.side).touched(SystemClock.elapsedRealtime())
            applyCameraOverlayVisibility()
            activity.toast("Camera đang nhả, vui lòng thử lại")
        }
        val timeout = Runnable {
            if (stockToken == token && !stockLaunched) restore()
        }
        mainHandler.postDelayed(timeout, (expires - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        val ack: () -> Unit = {
            activity.window.decorView.postOnAnimation {
                if (stockToken != token || gearSource.reversing || !launcherWindow.visible) return@postOnAnimation
                if (activity.getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return@postOnAnimation
                if (SystemClock.elapsedRealtime() >= expires) {
                    timeout.run()
                    return@postOnAnimation
                }
                if (!stock360.activate(token)) return@postOnAnimation
                appLog.writeProbe("cam stock active token=$token atNs=${SystemClock.elapsedRealtimeNanos()}")
                mainHandler.removeCallbacks(timeout)
                stockLaunched = true
                if (activity.panes.openFullScreen(component, "360", "stock-360-fullscreen", stockCommit = true) != "ok") {
                    restore()
                }
            }
        }
        if (cameraPreviewBridge.reconcileCamera != null) {
            runCatching {
                activity.startService(
                    Intent(activity, ScreenCaptureService::class.java)
                        .setAction(ScreenCaptureService.ACTION_YIELD_FOR_STOCK_360)
                        .putExtra(ScreenCaptureService.EXTRA_STOCK_TOKEN, token),
                )
            }.onSuccess { stock360.awaitIdle(token, ack) }
        } else {
            stock360.awaitIdle(token, ack)
        }
    }

    private var reverseProbe: Runnable? = null
    private var alerts: AdasAlertHost? = null

    /** Follows reverse, the turn signals and the owner's setting for as long as the Activity lives. */
    fun observe(scope: CoroutineScope) {
        alerts = AdasAlertHost(
            activity, scope, homeShown = { activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
            inputs = combine(viewModel.telemetry, viewModel.uiState) { t, state ->
                AlertInputs(t.displaySpeed, state.speedLimit, state.adasAudioAlert)
            }.distinctUntilChanged(),
        )
        // Reverse gear: open our fullscreen 360 (REAR) and keep our camera pipeline alive.
        scope.launch {
            var wasReversing = false
            gearSource.reverseChanges.collect { reversing ->
                if (reversing) {
                    startupAroundCarCheck.onReverseOrHandover()
                    cameraPreviewBridge.reverseDraw = null
                }
                if (reversing && !stockLaunched) clearStockHandover()
                // Trigger the unified priority evaluation (handles full360 open/close via hold).
                evaluateTurnSignalOverlay(lastTelemetryTurnLeft, lastTelemetryTurnRight, lastTelemetryHazard)
                if (!reversing && wasReversing && launcherWindow.visible) {
                    // Reverse ended: restore pane that was hidden while fullscreen 360 was up.
                    activity.panes.restoreActivePane = true
                    activity.panes.schedulePaneRestore()
                }
                applyCameraOverlayVisibility()
                if (reversing) {
                    val internal = viewModel.uiState.value.autoOpen360OnReverse && !stock360.blocked()
                    val route = if (internal) "internal" else "oem"
                    val probe = Runnable {
                        reverseProbe = null
                        val draw = cameraPreviewBridge.reverseDraw ?: "target=none rearFit=false guides=false"
                        val angle = cameraPreviewBridge.verifiedReverseSteering.sample.value != null
                        appLog.writeProbe("cam reverse route=$route $draw rawAngle=$angle demand=${cameraPreviewBridge.cameraDemand}")
                    }
                    mainHandler.postDelayed(probe, 750L)
                    reverseProbe = probe
                } else {
                    reverseProbe?.let { mainHandler.removeCallbacks(it); it.run() }
                    reverseProbe = null
                }
                wasReversing = reversing
            }
        }
        // Startup Around-Car Check: auto-open 360 surround view on cold boot when in P or <= 10 km/h.
        scope.launch {
            val initialTelemetry = viewModel.telemetry.value
            val initialGear = if (gearSource.reversing) "R" else (initialTelemetry.gear ?: "P")
            val initialSpeed = (initialTelemetry.displaySpeed ?: 0).toFloat()
            val startState = startupAroundCarCheck.onLauncherStartOrScreenOn(
                gear = initialGear,
                speedKmh = initialSpeed,
                nowMs = SystemClock.elapsedRealtime(),
                handoverBlocked = stock360.blocked(),
            )
            if (startState.active && !fullScreen360Open &&
                cameraPreviewBridge.quadConfig.feedMode == CameraFeedMode.QUAD_2X2
            ) {
                appLog.writeProbe("cam startup-around-car-check opened gear=$initialGear speed=$initialSpeed")
                openFullScreen360(CameraViewAngle.ALL_4)
            }
            val bus = activity.appEntryPoints().detectionBus()
            while (startupAroundCarCheck.state.active) {
                kotlinx.coroutines.delay(500L)
                if (!startupAroundCarCheck.state.active) break
                val t = viewModel.telemetry.value
                val gear = if (gearSource.reversing) "R" else (t.gear ?: "P")
                val speed = (t.displaySpeed ?: 0).toFloat()
                val ultraClose = bus.frames.value?.surround?.let { s ->
                    com.magicpro97.za002launcher.domain.adas.isUltraClose(s.front.closestDistanceM) ||
                        com.magicpro97.za002launcher.domain.adas.isUltraClose(s.rear.closestDistanceM) ||
                        com.magicpro97.za002launcher.domain.adas.isUltraClose(s.left.closestDistanceM) ||
                        com.magicpro97.za002launcher.domain.adas.isUltraClose(s.right.closestDistanceM)
                } == true
                val next = startupAroundCarCheck.onTick(
                    gear = gear,
                    speedKmh = speed,
                    nowMs = SystemClock.elapsedRealtime(),
                    handoverBlocked = stock360.blocked(),
                    ultraCloseAlertActive = ultraClose,
                )
                if (!next.active && next.lastDismissReason != StartupCheckDismissReason.REVERSE_OR_OEM_HANDOVER) {
                    appLog.writeProbe("cam startup-around-car-check dismissed reason=${next.lastDismissReason}")
                    closeFullScreen360()
                }
            }
        }
        // Keep observing turn signals even when a floating app has focus.
        scope.launch {
            turnSignals.changes.collect { signal ->
                lastTelemetryTurnLeft = signal.left
                lastTelemetryTurnRight = signal.right
                lastTelemetryHazard = signal.hazard
                evaluateTurnSignalOverlay(signal.left, signal.right, signal.hazard)
            }
        }
        // Behind another app nothing else tells the camera that a drive began or ended.
        scope.launch {
            gearSource.gearChanges.collect {
                if (!launcherWindow.visible) applyCameraOverlayVisibility()
            }
        }
        // Telemetry is conflated, so it only brings the gear and ends the trial; the signals come from above.
        scope.launch {
            viewModel.telemetry.collect { t ->
                if (cameraPreviewBridge.turnCameraTrial.value != null &&
                    (!isParkedForTurnCamera(gearSource, drivingLock) || t.gear != "P" || t.turnLeft || t.turnRight || t.hazard)
                ) {
                    setTurnCameraTrial(null)
                }

                evaluateTurnSignalOverlay(lastTelemetryTurnLeft, lastTelemetryTurnRight, lastTelemetryHazard)
            }
        }
        scope.launch {
            viewModel.uiState.collect { st ->
                if (!st.turnSignalCamEnabled && currentSideOverlay != SideCamOverlay.NONE) {
                    evaluateTurnSignalOverlay(
                        leftSignal = lastTelemetryTurnLeft,
                        rightSignal = lastTelemetryTurnRight,
                        hazard = lastTelemetryHazard,
                    )
                }
            }
        }
    }

    /** The Activity is going away: whatever is up no longer closes by itself. */
    fun forgetAutomatic() {
        screen = screen.copy(auto = false, closesAtMs = null)
        cameraPreviewBridge.rearWatch = false
        alerts?.destroy()
        alerts = null
    }
}
