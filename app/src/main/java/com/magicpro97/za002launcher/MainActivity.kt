package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.camera.CameraCoordinator
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.hasCoarseLocation
import com.magicpro97.za002launcher.data.hasFineLocation
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.BugSnapshot
import com.magicpro97.za002launcher.data.logPipCapability
import com.magicpro97.za002launcher.domain.CAR_SETTINGS_PACKAGE
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.ui.Za002Theme
import com.magicpro97.za002launcher.detect.gl.CameraGlEngine
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.app.role.RoleManager
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.activity.addCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.magicpro97.za002launcher.activitycenter.ActivityNotification
import com.magicpro97.za002launcher.activitycenter.SCREENSHOT_MODAL_DISMISS_DELAY_MS
import com.magicpro97.za002launcher.activitycenter.ScreenToolsService
import com.magicpro97.za002launcher.activitycenter.requiredTpmsPermissions
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.detect.AdasSource
import com.magicpro97.za002launcher.detect.CameraOverlayHost
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.DrivingBubbleHost
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.ScreenCaptureService
import com.magicpro97.za002launcher.detect.SideCamOverlay
import com.magicpro97.za002launcher.detect.TurnCameraTrial
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.detect.isParkedForTurnCamera
import com.magicpro97.za002launcher.detect.launcherWindowLine
import com.magicpro97.za002launcher.detect.CameraDemand
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.detect.cameraDemand
import com.magicpro97.za002launcher.ui.ActivityCenterActions
import com.magicpro97.za002launcher.ui.HomeActions
import com.magicpro97.za002launcher.ui.HomeEvent
import com.magicpro97.za002launcher.ui.HomeScreen
import com.magicpro97.za002launcher.ui.HomeViewModel
import com.magicpro97.za002launcher.ui.Rail
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import javax.inject.Inject

/**
 * Thin Android Activity host for the TMAS ZA002 launcher (1600x720, Android 10+).
 *
 * Follows Android's Guide to App Architecture with compile-time Hilt DI: all state, vehicle
 * signals, weather polling, and DataStore preferences live in [HomeViewModel] and injected
 * repositories. This Activity owns only window chrome, pane Intent launches, and lifecycle hooks.
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject lateinit var appLog: AppLog
    @Inject internal lateinit var bootHomeGuard: BootHomeGuard
    @Inject internal lateinit var resourceManager: ResourceManager
    @Inject internal lateinit var diagnosticSsh: DiagnosticSsh
    @Inject lateinit var appGrid: AppGridRepository
    @Inject internal lateinit var glEngine: dagger.Lazy<CameraGlEngine> // first use starts the GL thread, as the old `by lazy` did
    @Inject internal lateinit var stock360: Stock360Handover
    @Inject lateinit var launcherWindow: LauncherWindow
    @Inject lateinit var detectionBus: DetectionBus
    @Inject internal lateinit var cameraPreviewBridge: CameraPreviewBridge
    @Inject internal lateinit var detectGate: DetectGate
    @Inject internal lateinit var gearSource: GearSource
    @Inject internal lateinit var drivingLock: DrivingLock
    @Inject internal lateinit var bugSnapshot: BugSnapshot

    private val viewModel: HomeViewModel by viewModels()

    /** Reactive day/night state updated in [onConfigurationChanged] without recreating the Activity. */
    private var isNight by mutableStateOf(false)

    /** True while an app was launched into a PiP pane (PiP keeps launcher window focus active). */
    private var pipActive = false

    /** Prevents spamming `cap idle` on every resume before MediaProjection consent is granted. */

    private val isLive get() = live.get() === this

    private var policyJob: Job? = null
    /** Remember once if non-system install is denied writing global policy_control. */
    private var policyControlDenied = false

    /**
     * Set in [onPause] (e.g. when turn-signal Camera 360 pops full-screen over Home).
     * ZA002's `services.jar` puts floating freeform tasks to sleep whenever a full-screen activity
     * opens, so on the next [onResume] we re-show the active floating pane after 400 ms (matching
     * vendor TMAS `RendererActivity.java:1265`) and resume Camera2 ADAS after 600 ms.
     */
    private var pausedByExternalApp = false
    private var packageReceiverRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val overlayReturn = OverlayReturnMarker()
    private val fullscreenHome: FullscreenHomeOverlay by lazy {
        FullscreenHomeOverlay(this, lifecycleScope, ::hasWindowFocus, onHome = {
            returnFromExpandedApp().also { started ->
                overlayReturn.record(started, SystemClock.elapsedRealtime())
            }
        }) {
            appLog.writeProbe("pane fullscreen-home $it")
        }
    }
    internal val cameras by lazy {
        CameraCoordinator(
            this, viewModel, appLog, gearSource, drivingLock, stock360, launcherWindow, detectGate, cameraPreviewBridge, mainHandler,
        )
    }
    private var cameraOverlayHost: CameraOverlayHost? = null
    private var drivingBubbleHost: DrivingBubbleHost? = null

    private var stockToken: Long? = null
    private var stockLaunched = false
    private val turnSignalExpiryRunnable = Runnable {
        evaluateTurnSignalOverlay(
            leftSignal = cameras.lastTelemetryTurnLeft,
            rightSignal = cameras.lastTelemetryTurnRight,
            hazard = cameras.lastTelemetryHazard,
        )
    }
    private var restoreActivePane = false

    private fun logRestoreDecision(pkg: String?, source: String, action: String, age: Long? = null) {
        appLog.writeProbe(
            "pane auto-restore decision pkg=$pkg armed=${age != null} " +
                "expired=${age != null && age >= LAUNCH_GRACE_MS} paneUp=${viewModel.paneUp} action=$action src=$source",
        )
    }

    private fun schedulePaneRestore() {
        mainHandler.removeCallbacks(restorePaneRunnable)
        if (launcherWindow.visible && hasWindowFocus() && !bootHomeGuard.observing.value) {
            mainHandler.postDelayed(restorePaneRunnable, 400L)
        }
    }

    private val restorePaneRunnable = Runnable {
        if (gearSource.reversing || !hasWindowFocus() || !launcherWindow.visible ||
            bootHomeGuard.observing.value
        ) return@Runnable
        val restoreActive = restoreActivePane
        restoreActivePane = false
        if (restorePendingPane() || !restoreActive) return@Runnable
        val comp = viewModel.activePaneComponent
        val slot = viewModel.activePaneSlot
        if (!shouldRestoreFloatingPane(
                launcherVisible = launcherWindow.visible,
                paneUp = viewModel.paneUp,
                hasActiveTarget = comp != null && slot != null,
                isDefaultHome = isDefaultHome(this),
                imeVisible = isImeVisible(),
            )
        ) {
            return@Runnable
        }
        val activeComp = comp ?: return@Runnable
        val activeSlot = slot ?: return@Runnable
        if (isAutoRestoreBlockedPackage(
                activeComp.packageName,
                viewModel.uiState.value.quickApps.extraFullscreenPackages(),
            )
        ) {
            appLog.writeProbe("pane auto-restore blocked pkg=${activeComp.packageName}")
            viewModel.onActivePaneChanged(null, null, persist = true)
            return@Runnable
        }
        appLog.writeProbe("pane auto-restore ${activeComp.packageName} slot=$activeSlot")
        launchPane(
            activeComp,
            if (activeSlot == PaneSlot.RIGHT) "widget" else "rail",
            activeSlot,
            userInitiated = false,
            source = "active",
        )
    }
    private val rehideSystemBarsRunnable = Runnable {
        val imeVisible = isImeVisible()
        if (shouldRehideSystemBars(
                launcherVisible = launcherWindow.visible,
                hasWindowFocus = hasWindowFocus(),
                imeVisible = imeVisible,
                paneActive = viewModel.paneUp,
            )
        ) {
            applyStatusBar(statusBarOnly = false)
        } else if (shouldHideStatusBarOnly(
                launcherVisible = launcherWindow.visible,
                hasWindowFocus = hasWindowFocus(),
                imeVisible = imeVisible,
            )
        ) {
            applyStatusBar(statusBarOnly = true)
        }
    }

    private val homeRoleRequest = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        syncHomeRole()
    }

    private val cameraPermissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            appLog.writeProbe("cam permission granted trigger=home")
            viewModel.setAdasEnabled(true)
            startCameraAdas("home")
        } else {
            appLog.writeProbe("cam permission denied trigger=home fallback=projection")
            requestMediaProjectionConsent()
        }
    }

    private var bodyPreview = false
    private val turnCameraPermissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && bodyPreview) applyCameraOverlayVisibility()
        else if (granted) toast(getString(R.string.turn_cam_permission_ready))
    }

    /** Pending ScreenTools MediaProjection action awaiting Android user consent. */
    private var pendingScreenToolAction: String? = null

    private val screenToolsProjectionConsent = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val action = pendingScreenToolAction
        pendingScreenToolAction = null
        val data = result.data
        if (action == null) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            appLog.writeProbe("tools consent granted action=$action")
            // Wait ~250 ms after consent/modal dismissal so the dialog is completely gone from compositor.
            mainHandler.postDelayed(
                { dispatchScreenToolsService(action, result.resultCode, data) },
                SCREENSHOT_MODAL_DISMISS_DELAY_MS,
            )
        } else {
            appLog.writeProbe("tools consent denied action=$action code=${result.resultCode}")
            toast("Đã huỷ quyền chụp/quay màn hình")
        }
    }

    private var tpmsPermissionAsked = false

    private val tpmsPermissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        syncLocationPermissions()
        val perms = requiredTpmsPermissions()
        val allGranted = perms.all { perm ->
            results[perm] == true ||
                ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (!allGranted) {
            val permanentlyDenied = perms.any { perm ->
                ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(this, perm)
            }
            if (permanentlyDenied) {
                openAppDetailsSettingsForTpms()
            }
        }
        viewModel.onTpmsPermissionResult()
    }

    private val bluetoothEnableRequest = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.onBluetoothEnableResult(result.resultCode == Activity.RESULT_OK)
    }

    private val projectionConsent = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            detectGate.consent = data
            viewModel.setAdasEnabled(true)
            appLog.writeProbe("cap consent granted trigger=home")
            startCapture("home")
        } else {
            appLog.writeProbe("cap consent denied trigger=home code=${result.resultCode}")
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            viewModel.refreshTiles()
        }
    }

    private lateinit var oemSteeringReceiver: OemSteeringReceiver

    private fun logHomeLifecycle(event: String) {
        appLog.writeProbe(
            "pane lifecycle $event versionCode=${BuildConfig.VERSION_CODE} elapsed=${SystemClock.elapsedRealtime()} " +
                "taskId=$taskId homeId=${System.identityHashCode(this)}",
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (redirectToHomeStack(intent)) {
            finishAndRemoveTask()
            return
        }
        live.get()?.retire()
        live = WeakReference(this)
        onBackPressedDispatcher.addCallback(this) {
            // The 360 window is non-focusable. Handle Back if it reaches HOME, otherwise stay here.
            if (cameras.fullScreen360Open) closeFullScreen360()
        }
        logHomeLifecycle("onCreate")
        oemSteeringReceiver = OemSteeringReceiver(this, appLog, cameraPreviewBridge.verifiedReverseSteering, gearSource).also { it.start() }
        isNight = isNightConfig(resources.configuration)
        enableEdgeToEdge()
        applyStatusBar(statusBarOnly = false)
        // Auto-rehide status bar cleanly without ever interfering with IME insets on ZA002 Android 10.
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            val statusVisible = insets.isVisible(WindowInsetsCompat.Type.statusBars())
            val navVisible = insets.isVisible(WindowInsetsCompat.Type.navigationBars())
            if (imeVisible) {
                mainHandler.removeCallbacks(rehideSystemBarsRunnable)
            } else if (
                shouldScheduleStatusBarRehide(
                    launcherVisible = launcherWindow.visible,
                    hasWindowFocus = hasWindowFocus(),
                    imeVisible = false,
                    statusBarVisible = statusVisible,
                ) || (
                    navVisible && shouldRehideSystemBars(
                        launcherVisible = launcherWindow.visible,
                        hasWindowFocus = hasWindowFocus(),
                        imeVisible = false,
                        paneActive = viewModel.paneUp,
                    )
                    )
            ) {
                mainHandler.removeCallbacks(rehideSystemBarsRunnable)
                mainHandler.postDelayed(rehideSystemBarsRunnable, 1_200L)
            }
            ViewCompat.onApplyWindowInsets(view, insets)
        }
        // Android 10 (API 29) DisplayPolicy clears SYSTEM_UI_FLAG_FULLSCREEN on transient swipes or
        // floating-pane transitions without always re-firing WindowInsets; listen directly too.
        @Suppress("DEPRECATION")
        window.decorView.setOnSystemUiVisibilityChangeListener { visibility ->
            val statusVisible = (visibility and View.SYSTEM_UI_FLAG_FULLSCREEN) == 0
            if (shouldScheduleStatusBarRehide(
                    launcherVisible = launcherWindow.visible,
                    hasWindowFocus = hasWindowFocus(),
                    imeVisible = isImeVisible(),
                    statusBarVisible = statusVisible,
                )
            ) {
                mainHandler.removeCallbacks(rehideSystemBarsRunnable)
                mainHandler.postDelayed(rehideSystemBarsRunnable, 1_200L)
            }
        }

        cameraOverlayHost = CameraOverlayHost(
            appLog = appLog,
            detectionBus = detectionBus,
            cameraPreviewBridge = cameraPreviewBridge,
            detectGate = detectGate,
            context = this,
            scope = lifecycleScope,
            onDismissTurnSignal = ::dismissTurnSignalOverlay,
            onExpandSideToFull360 = ::openFullScreen360,
            onSelectFull360Angle = ::selectFullScreen360Angle,
            uiState = viewModel.uiState,
            telemetry = viewModel.telemetry,
            onCalibrateTile = { angle, warp -> viewModel.updateQuadTileCalibration(angle) { warp } },
            onSwapTiles = viewModel::swapCameraSlots,
            onRotateCamera = viewModel::rotateCamera,
            onToggleFlipX = viewModel::toggleCameraFlipX,
            onToggleFlipY = viewModel::toggleCameraFlipY,
            onDismissFull360 = ::closeFullScreen360,
            onRearTrim = viewModel::setRearCameraTrim,
            onOpenStock360 = ::launchStock360FromOverlay,
            onHomeFromFull360 = {
                closeFullScreen360()
                overlayReturn.clear()
                requestHome("360", packageName)
            },
            onHardwareFallback = ::applyCameraOverlayVisibility,
        ).also { host ->
            host.setNightMode(isNight)
            viewModel.onOverlayPermissionChanged(host.canDrawOverlays())
        }

        drivingBubbleHost = DrivingBubbleHost(
            context = this,
            launcherWindow = launcherWindow,
            gearSource = gearSource,
            scope = lifecycleScope,
            sample = viewModel.drivingSample,
        )

        ContextCompat.registerReceiver(
            this, packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        packageReceiverRegistered = true

        syncLocationPermissions()
        syncHomeRole()
        viewModel.onStartupNavigatorChanged(readStartupNavigatorEnabled(this))
        appLog.writeProbe(
            paneFeatureLine(
                packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT),
                packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS),
            ),
        )
        lifecycleScope.launch(Dispatchers.IO) { logPipCapability(applicationContext) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is HomeEvent.Toast -> toast(event.message)
                        HomeEvent.Open360FullScreen -> open360Entry()
                        HomeEvent.RequestTpmsPermission -> requestTpmsPermissions()
                        HomeEvent.OpenLocationSettings -> openLocationSettings()
                        HomeEvent.RequestEnableBluetooth -> requestEnableBluetooth()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch { viewModel.pendingPaneRestore.collect { schedulePaneRestore() } }
                bootHomeGuard.observing.collect { observing ->
                    val target = viewModel.pendingPaneRestore.value?.first ?: viewModel.activePaneComponent
                    if (target != null && (restoreActivePane || !viewModel.paneUp)) {
                        logRestoreDecision(target.packageName, "bootGuard", if (observing) "skip:bootGuard" else "restore")
                    }
                    schedulePaneRestore()
                }
            }
        }
        // Cold-start / post-reboot ADAS auto-resume once DataStore emits persisted `adasEnabled=true`.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.adasEnabled.collect { applyCameraOverlayVisibility() }
            }
        }
        // Reverse gear: open our fullscreen 360 (REAR) and keep our camera pipeline alive.
        lifecycleScope.launch {
            var wasReversing = false
            gearSource.reverseChanges.collect { reversing ->
                if (reversing) cameraPreviewBridge.reverseDraw = null
                oemSteeringReceiver.updateReverse(reversing)
                cameraPreviewBridge.verifiedReverseSteering.updateReverse(reversing, android.os.SystemClock.elapsedRealtime())
                if (reversing && !stockLaunched) clearStockHandover()
                // Trigger the unified priority evaluation (handles full360 open/close via hold).
                evaluateTurnSignalOverlay(cameras.lastTelemetryTurnLeft, cameras.lastTelemetryTurnRight, cameras.lastTelemetryHazard)
                if (!reversing && wasReversing && launcherWindow.visible) {
                    // Reverse ended: restore pane that was hidden while fullscreen 360 was up.
                    restoreActivePane = true
                    schedulePaneRestore()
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
        // Keep observing turn signals even when a floating app has focus.
        lifecycleScope.launch {
            viewModel.telemetry.collect { t ->
                cameras.lastTelemetryTurnLeft = t.turnLeft
                cameras.lastTelemetryTurnRight = t.turnRight
                cameras.lastTelemetryHazard = t.hazard
                if (cameraPreviewBridge.turnCameraTrial.value != null &&
                    (!isParkedForTurnCamera(gearSource, drivingLock) || t.gear != "P" || t.turnLeft || t.turnRight || t.hazard)
                ) {
                    setTurnCameraTrial(null)
                }

                evaluateTurnSignalOverlay(
                    leftSignal = t.turnLeft,
                    rightSignal = t.turnRight,
                    hazard = t.hazard,
                )
            }
        }
        lifecycleScope.launch {
            viewModel.uiState.collect { st ->
                if (!st.turnSignalCamEnabled && cameras.currentSideOverlay != SideCamOverlay.NONE) {
                    evaluateTurnSignalOverlay(
                        leftSignal = cameras.lastTelemetryTurnLeft,
                        rightSignal = cameras.lastTelemetryTurnRight,
                        hazard = cameras.lastTelemetryHazard,
                    )
                }
            }
        }

        setContent {
            val askLocation = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { syncLocationPermissions() }

            LaunchedEffect(Unit) {
                if (!hasFineLocation()) askLocation.launch(LOCATION_PERMISSIONS)
            }

            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val launcherNight by viewModel.launcherNight.collectAsStateWithLifecycle()
            val actions = remember(viewModel) {
                HomeActions(
                    onSetNightMode = viewModel::setNightMode,
                    onRail = ::rail,
                    onTile = ::openTile,
                    onSelectPane = viewModel::selectTargetPane,
                    onRequestDefaultHome = ::requestDefaultHome,
                    onOpenSystemSettings = ::openSystemSettings,
                    onSwapPane = ::swapPane,
                    onExpandPane = ::expandActivePane,
                    onClosePane = ::closeActivePane,
                    onMedia = ::mediaKey,
                    onVolume = ::volume,
                    onGrantMedia = ::openNotificationSettings,
                    onOpenTimeSettings = ::openTimeSettings,
                    onOpenCalendar = ::openCalendar,
                    onRefreshAir = { appLog.writeProbe("air refresh ${openVendorCanScreen(this)}") },
                    onRequestLocation = { askLocation.launch(LOCATION_PERMISSIONS) },
                    onToggleMedia = viewModel::toggleMedia,
                    onToggleCalendar = viewModel::toggleCalendar,
                    onModel = viewModel::selectModel,
                    onColor = viewModel::selectColor,
                    onPlate = viewModel::savePlate,
                    onToggleBubble = viewModel::toggleBubble,
                    onToggleAdas = ::toggleAdas,
                    onSetAdasViewMode = viewModel::setAdasViewMode,
                    onToggleAdasAudio = viewModel::toggleAdasAudio,
                    onSetAdasCameraFeedMode = viewModel::setAdasCameraFeedMode,
                    onSetQuadAngleQuadrant = viewModel::setQuadAngleQuadrant,
                    onCycleQuadAngleRotation = viewModel::cycleQuadAngleRotation,
                    onCycleQuadAngleRotationCCW = viewModel::cycleQuadAngleRotationCCW,
                    onToggleCameraFlipX = viewModel::toggleCameraFlipX,
                    onToggleCameraFlipY = viewModel::toggleCameraFlipY,
                    onResetQuadCameraOrder = viewModel::resetQuadCameraOrder,
                    onSetAdasCameraAngle = viewModel::setAdasCameraAngle,
                    onToggleAdasSurround = viewModel::toggleAdasSurround,
                    onToggleTurnSignalCam = viewModel::toggleTurnSignalCam,
                    onTurnCameraTrial = ::setTurnCameraTrial,
                    onConfirmTurnCameraLayout = ::confirmTurnCameraLayout,
                    onSetBodyLine = viewModel::setBodyLine,
                    onBodyPreview = { open ->
                        bodyPreview = open
                        if (open && !hasCameraPermission()) turnCameraPermissionRequest.launch(Manifest.permission.CAMERA)
                        else applyCameraOverlayVisibility()
                    },
                    onSetQuadTileInset = viewModel::setQuadTileInset,
                    onUpdateQuadTileCalibration = viewModel::updateQuadTileCalibration,
                    onResetQuadTileCalibrations = viewModel::resetQuadTileCalibrations,
                    onSetCameraSlot = viewModel::setCameraSlot,
                    onSwapCameraSlots = viewModel::swapCameraSlots,
                    onResetTurnCameraSlots = viewModel::resetTurnCameraSlots,
                    onToggleReplaceStock360 = viewModel::toggleReplaceStock360,
                    onToggleAutoOpen360OnHazard = viewModel::toggleAutoOpen360OnHazard,
                    onToggleAutoOpen360OnReverse = viewModel::toggleAutoOpen360OnReverse,
                    onToggleReturnHomeAfterBoot = viewModel::toggleReturnHomeAfterBoot,
                    onOpenCarSettings = ::openCarSettings,
                    onRequestOverlayPermission = ::requestOverlayPermission,
                    onSetQuickSlotPackage = viewModel::setQuickSlotPackage,
                    onToggleQuickSlotFullscreen = viewModel::toggleQuickSlotFullscreen,
                    onResetQuickApps = viewModel::resetQuickApps,
                    onDismissFallbackSideCam = ::dismissTurnSignalOverlay,
                    onSelectFull360Angle = ::selectFullScreen360Angle,
                    onCloseFull360 = ::closeFullScreen360,
                    onRearTrim = viewModel::setRearCameraTrim,
                    onOpenStock360 = ::launchStock360FromOverlay,
                    onReconnectUsbCan = { viewModel.reconnectUsbCan(forcePermissionPrompt = true) },
                    onRetryCamera = ::retryCameraAdas,
                    onBubbleMove = viewModel::moveBubble,
                    onOpen360 = ::open360Entry,
                    onOpenCamera360 = ::openFullScreen360,
                    onImportModel = viewModel::importModel,
                    onDeleteModel = viewModel::deleteImportedModel,
                    decodeModelFile = viewModel::decodeModelBitmap,
                )
            }

            val activityActions = remember(viewModel) {
                ActivityCenterActions(
                    onOpen = viewModel::openActivityCenter,
                    onDismiss = viewModel::dismissActivityCenter,
                    onQuickScreenshot = ::triggerQuickScreenshot,
                    onBugSnapshot = ::recordBug,
                    onToggleScreenRecord = ::toggleQuickScreenRecord,
                    onStopScreenRecord = ::stopQuickScreenRecord,
                    onToggleAutoClear = viewModel::toggleNotificationAutoClear,
                    onClearAllNotifications = viewModel::clearAllNotifications,
                    onDismissNotification = viewModel::dismissNotification,
                    onClickNotification = ::openNotification,
                    onGrantNotificationAccess = ::openNotificationSettings,
                    onToggleTpmsScan = viewModel::toggleTpmsScan,
                    onToggleTpmsDiagnostics = viewModel::toggleTpmsDiagnostics,
                    onTpmsPhase = viewModel::markTpmsPhase,
                    onEnrollBthomeTire = viewModel::enrollBthomeTire,
                    onEnrollPassiveTire = viewModel::enrollPassiveTire,
                    onToggleTpmsMonitoring = viewModel::toggleTpmsMonitoring,
                    onRequestTpmsPermission = ::requestTpmsPermissions,
                    onSelectTpmsUnit = viewModel::selectTpmsUnit,
                    onBindTpmsSensor = viewModel::bindTpmsSensor,
                    onUnbindTpmsWheel = viewModel::unbindTpmsWheel,
                    onSwapTpmsWheels = viewModel::swapTpmsWheels,
                    loadAppIcon = viewModel::loadNotificationIcon,
                )
            }

            Za002Theme(darkTheme = launcherNight) {
                HomeScreen(
                    state = uiState,
                    telemetryFlow = viewModel.telemetry,
                    clockFlow = viewModel.clock,
                    activityCenterFlow = viewModel.activityCenter,
                    actions = actions,
                    activityActions = activityActions,
                )
            }
        }

        viewModel.restorePaneApp(isDefaultHome(this))
    }

    override fun onStart() {
        super.onStart()
        viewModel.onForegroundStart()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        logHomeLifecycle("onNewIntent")
        if (intent.hasCategory(Intent.CATEGORY_HOME)) fullscreenHome.dismiss("home-intent")
        setIntent(intent)
        syncHomeRole()
    }

    override fun onResume() {
        super.onResume()
        logHomeLifecycle("onResume")
        if (diagnosticSsh.consume(this, intent)) {
            appLog.writeProbe("ssh triggerQuickScreenshot")
            triggerQuickScreenshot()
        }
        resourceManager.resumed = WeakReference(this)
        fullscreenHome.dismiss("home-resume")
        if (!isImeVisible()) {
            applyStatusBar(statusBarOnly = viewModel.paneUp)
        }
        cameraOverlayHost?.let { viewModel.onOverlayPermissionChanged(it.canDrawOverlays()) }
        viewModel.onStartupNavigatorChanged(readStartupNavigatorEnabled(this))
        syncLocationPermissions()
        val defaultHome = syncHomeRole()
        bootHomeGuard.onLauncherResumed()
        viewModel.reconnectUsbCan(forcePermissionPrompt = false)
        val returningFromExternal = pausedByExternalApp
        pausedByExternalApp = false
        if (!viewModel.paneUp) {
            launcherWindow.appPane = null
            appLog.writeProbe(launcherWindowLine("resume-home", null))
        }
        launcherWindow.setForeground(true)
        glEngine.get().setLauncherVisible(true)
        appLog.writeProbe(launcherWindowLine("foreground", launcherWindow.appPane))
        val age = overlayReturn.consumeAge(SystemClock.elapsedRealtime())
        val paneUp = viewModel.paneUp
        restoreActivePane = restoreActivePaneOnResume(
            returningFromExternal, paneUp, age,
            cameraPriority = age != null && (gearSource.reversing || cameras.fullScreen360Open || stock360.blocked()),
        )
        if (returningFromExternal && paneUp) {
            val action = if (restoreActivePane) "restore" else "skip:overlay"
            logRestoreDecision(viewModel.activePaneComponent?.packageName, "onResume", action, age)
        }
        schedulePaneRestore()

        applyCameraOverlayVisibility()

        if (detectGate.enabled && !hasCameraPermission() && detectGate.consent != null && !detectGate.live) {
            startCapture("resume")
        }
        try {
            syncLauncherRecents(defaultHome)
        } catch (error: RuntimeException) {
            appLog.writeProbe("recents unavailable: $error")
        }
    }

    private var nextRepair = 0L

    internal fun checkHomeHealth(stalled: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (isFinishing || isDestroyed || !launcherWindow.visible || gearSource.reversing ||
            stock360.blocked() || now < nextRepair) return
        val missing = cameraPreviewBridge.cameraDemand != CameraDemand.Idle &&
            cameraPreviewBridge.reconcileCamera == null
        val detached = cameraOverlayHost?.clearDetachedWindows() == true
        if (!missing && !stalled && !detached) return
        nextRepair = now + 30_000
        appLog.writeProbe("resource home repair stalled=$stalled missingService=$missing detached=$detached")
        if (stalled) window.decorView.requestLayout()
        applyCameraOverlayVisibility()
    }

    override fun onPause() {
        logHomeLifecycle("onPause")
        if (!isLive) return super.onPause()
        if (resourceManager.resumed.get() === this) resourceManager.resumed.clear()
        pausedByExternalApp = true
        mainHandler.removeCallbacks(restorePaneRunnable)
        mainHandler.removeCallbacks(rehideSystemBarsRunnable)
        launcherWindow.setForeground(false)
        glEngine.get().setLauncherVisible(false)
        if (!stockLaunched) clearStockHandover()
        appLog.writeProbe(launcherWindowLine("hidden", launcherWindow.appPane))
        if (cameraPreviewBridge.turnCameraTrial.value != null) setTurnCameraTrial(null)
        applyCameraOverlayVisibility()
        super.onPause()
    }

    override fun onStop() {
        logHomeLifecycle("onStop")
        if (!isLive) return super.onStop()
        viewModel.onForegroundStop()
        super.onStop()
        val pkg = viewModel.activePaneComponent?.packageName ?: return
        val offerHome = shouldOfferFullscreenHome(
            paneUp = viewModel.paneUp,
            panePackage = pkg,
            homePackage = packageName,
            reversing = gearSource.reversing,
            fullScreen360Open = cameras.fullScreen360Open,
            handover = stock360.blocked(),
        )
        if (!offerHome) return
        val missingPermission = fullscreenHome.unavailableMessage()
        if (missingPermission != null) {
            appLog.writeProbe("pane home-button unavailable ${resources.getResourceEntryName(missingPermission)}")
            return
        }
        fullscreenHome.show(pkg, System.currentTimeMillis() - LAUNCH_GRACE_MS, assumeForeground = true)
        appLog.writeProbe("pane home-button stopped-over-pane $pkg")
    }

    override fun onDestroy() {
        logHomeLifecycle("onDestroy")
        // Android can destroy a finished activity ten seconds late. By then the shared camera state
        // belongs to its replacement, which already released this one in [retire].
        if (isLive) {
            release()
            live.clear()
        }
        super.onDestroy()
    }

    /**
     * HOME intents never reuse a task started from the icon, even with singleInstance, so a second
     * activity can still appear (e.g. this app becomes the default home while open). The new one
     * calls this before it creates anything, so the two never own the car signals together.
     */
    private fun retire() {
        appLog.writeProbe("home retire taskId=$taskId homeId=${System.identityHashCode(this)}")
        release()
        // Leave the composition now: its disposers also reset shared camera state.
        findViewById<ViewGroup>(android.R.id.content).removeAllViews()
        lifecycleScope.cancel()
        viewModelStore.clear()
        finishAndRemoveTask()
    }

    private fun release() {
        fullscreenHome.dismiss("destroy")
        oemSteeringReceiver.close()
        cameraPreviewBridge.verifiedReverseSteering.updateReverse(false, android.os.SystemClock.elapsedRealtime())
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView, null)
        @Suppress("DEPRECATION")
        window.decorView.setOnSystemUiVisibilityChangeListener(null)
        mainHandler.removeCallbacksAndMessages(null)
        cameraPreviewBridge.requestedSideOverlay = SideCamOverlay.NONE
        cameraPreviewBridge.setTurnCameraTrial(null)
        cameraPreviewBridge.fullScreen360Open = false
        cameras.fullScreen360AutoOpened = false
        if (!stockLaunched) clearStockHandover()
        cameraPreviewBridge.cameraDemand = CameraDemand.Idle
        cameraPreviewBridge.reconcileCamera?.invoke(CameraDemand.Idle)
        cameraOverlayHost?.destroy()
        cameraOverlayHost = null
        drivingBubbleHost?.destroy()
        drivingBubbleHost = null
        if (packageReceiverRegistered) {
            try { unregisterReceiver(packageReceiver) } catch (_: Throwable) {}
            packageReceiverRegistered = false
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isNight = isNightConfig(newConfig)
        cameraOverlayHost?.setNightMode(isNight)
        if (!isImeVisible()) {
            applyStatusBar(statusBarOnly = viewModel.paneUp)
        }
    }

    private fun isNightConfig(config: Configuration): Boolean =
        (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun isImeVisible(): Boolean =
        ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        logHomeLifecycle("focus ${if (hasFocus) "gained" else "lost"}")
        if (!isLive) return
        bootHomeGuard.onFocusChanged(hasFocus)
        schedulePaneRestore()
        viewModel.onColumnTakenChanged(viewModel.paneUp && viewModel.activePaneSlot == PaneSlot.RIGHT)
        if (hasFocus) {
            if (launcherWindow.visible && stock360.returnToHome()) {
                clearStockHandover()
                applyCameraOverlayVisibility()
            }
            // On ZA002 (`ro.auto.homefreeform=true`), tapping the launcher (e.g. ADAS toggle,
            // volume, or dismissing the MediaProjection consent dialog) brings focus back to
            // MainActivity while the floating pane window stays visible on top of Home.
            // Keep `paneUp` and `launcherWindow.appPane` intact until the user explicitly closes
            // the pane (Rail.GRID) or switches away full-screen.
            val active = if (viewModel.paneUp) viewModel.paneRect else null
            launcherWindow.appPane = active?.let { Rect(it) }
            appLog.writeProbe(
                launcherWindowLine(if (active != null) "focus-home-with-pane" else "focus-home", launcherWindow.appPane),
            )
            val imeVisible = isImeVisible()
            if (shouldRehideSystemBars(
                    launcherVisible = launcherWindow.visible,
                    hasWindowFocus = true,
                    imeVisible = imeVisible,
                    paneActive = viewModel.paneUp,
                )
            ) {
                applyStatusBar(statusBarOnly = false)
            } else if (shouldHideStatusBarOnly(
                    launcherVisible = launcherWindow.visible,
                    hasWindowFocus = true,
                    imeVisible = imeVisible,
                )
            ) {
                applyStatusBar(statusBarOnly = true)
            }
        } else {
            // Immediately cancel any pending system-bar rehide so a focused floating pane app or
            // IME session is never disturbed by a delayed WindowManager relayout from Home.
            mainHandler.removeCallbacks(rehideSystemBarsRunnable)
            if (viewModel.paneUp) {
                viewModel.paneRect?.let {
                    launcherWindow.appPane = Rect(it)
                    appLog.writeProbe(launcherWindowLine("pane", launcherWindow.appPane))
                }
            }
        }
    }

    private fun syncHomeRole(): Boolean {
        val defaultHome = isDefaultHome(this)
        viewModel.onDefaultHomeChanged(defaultHome)
        val cats = intent?.categories?.joinToString(",") ?: "none"
        appLog.writeProbe("home default=$defaultHome cats=$cats")
        return defaultHome
    }

    /**
     * If this app is already the default Home launcher but was launched via `CATEGORY_LAUNCHER`
     * (e.g. tapping "Mở" from the APK installer or app drawer), re-launch via `CATEGORY_HOME`
     * so Android moves [MainActivity] into `homeStack` (`ACTIVITY_TYPE_HOME`). ZA002's
     * `ActivityStarter` requires `getHomeStack().shouldBeVisible(null) == true` for bounded
     * floating pane apps.
     *
     * Returns true when HOME was started: it is a separate activity, so the caller must finish
     * without creating a view model, or both would run.
     */
    private fun redirectToHomeStack(launchIntent: Intent?): Boolean {
        if (!isDefaultHome(this)) return false
        if (launchIntent?.hasCategory(Intent.CATEGORY_HOME) == true) return false
        appLog.writeProbe("home redirect to CATEGORY_HOME")
        return try {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .apply { launchIntent?.getStringExtra("sshScreenshot")?.let { putExtra("sshScreenshot", it) } },
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun requestDefaultHome() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                val ok = runCatching {
                    homeRoleRequest.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    true
                }.getOrDefault(false)
                if (ok) return
            }
        }
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                toast("Không mở được cài đặt màn hình chính")
            }
        }
    }

    private fun syncLocationPermissions() {
        viewModel.onLocationPermissionsChanged(
            coarse = hasCoarseLocation(),
            fine = hasFineLocation(),
        )
    }

    private fun applyStatusBar(statusBarOnly: Boolean = false) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = !isNight
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (statusBarOnly) {
                hide(WindowInsetsCompat.Type.statusBars())
            } else {
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (statusBarOnly) {
                LEGACY_STATUS_ONLY_IMMERSIVE_FLAGS
            } else {
                LEGACY_FULL_IMMERSIVE_FLAGS
            }
        }
        if (!policyControlDenied && policyJob?.isActive != true) {
            policyJob = lifecycleScope.launch {
                val policy = resolveStatusBarPolicyControl(packageName)
                policyControlDenied = withContext(Dispatchers.IO) {
                    try {
                        if (Settings.Global.getString(contentResolver, POLICY_CONTROL) != policy) {
                            Settings.Global.putString(contentResolver, POLICY_CONTROL, policy)
                        }
                        false
                    } catch (_: RuntimeException) {
                        // Non-system installs may lack permission. Avoid retrying on every focus.
                        true
                    }
                }
            }
        }
        @Suppress("DEPRECATION")
        window.isStatusBarContrastEnforced = false
    }

    private fun rail(item: Rail) {
        when (item) {
            Rail.LAUNCHER_SETTINGS -> Unit // handled in HomeScreen to open LauncherSettingsDialog
            Rail.VOICE -> launchQuickSlot(QuickLaunchSlot.VOICE, fallbackSlot = PaneSlot.LEFT)
            Rail.SOUND -> launchQuickSlot(QuickLaunchSlot.AUDIO, fallbackSlot = PaneSlot.LEFT)
            Rail.GRID -> {
                closeActivePane()
                viewModel.refreshTiles()
            }
            Rail.SWAP_PANE -> swapPane()
            Rail.EXPAND_PANE -> expandActivePane()
            Rail.CLOSE_PANE -> closeActivePane()
            Rail.MAP -> launchQuickSlot(QuickLaunchSlot.NAV, fallbackSlot = PaneSlot.LEFT)
            Rail.YOUTUBE -> launchQuickSlot(QuickLaunchSlot.MEDIA1, fallbackSlot = PaneSlot.LEFT)
            Rail.CHROME -> launchQuickSlot(QuickLaunchSlot.BROWSER, fallbackSlot = PaneSlot.LEFT)
            Rail.RADIO -> launchQuickSlot(QuickLaunchSlot.RADIO, fallbackSlot = PaneSlot.RIGHT)
            Rail.VOLUME_UP, Rail.VOLUME_DOWN -> Unit
        }
    }

    private fun launchQuickSlot(slot: QuickLaunchSlot, fallbackSlot: PaneSlot) {
        val config = viewModel.uiState.value.quickApps
        val resolved = resolveQuickSlotTarget(
            slot = slot,
            config = config,
            isInstalled = { pkg -> appGrid.mainActivity(pkg) != null || packageManager.getLaunchIntentForPackage(pkg) != null },
        )
        val pkg = resolved.packageName
        if (pkg == null) {
            if (slot == QuickLaunchSlot.VOICE) {
                launchVoiceAssistantFallbackIntents()
            } else {
                toast("Chưa cài ${slot.label}")
            }
            return
        }
        // Camera 360 packages ALWAYS open full-screen after releasing Camera2 cleanly.
        val cam360Comp = appGrid.find360Component()
        if (pkg in ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES || pkg == cam360Comp?.packageName) {
            open360Entry()
            return
        }
        val info = appGrid.mainActivity(pkg)
        val component = info?.let { ComponentName(it.packageName, it.name) }
            ?: packageManager.getLaunchIntentForPackage(pkg)?.component
        if (component == null) {
            toast("Chưa cài ${slot.label}")
            return
        }
        if (resolved.launchFullscreen) {
            openFullScreen(component, "quick-${slot.name.lowercase()}", "always-fullscreen", clearPersistedPane = true)
            return
        }
        if (viewModel.paneUp && viewModel.activePaneComponent?.packageName == pkg) {
            closeActivePane()
            return
        }
        val targetSlot = viewModel.resolveFloatingSlot(fallbackSlot)
        val from = if (targetSlot == PaneSlot.RIGHT) "widget" else "rail"
        launchPane(component, from, targetSlot)
    }

    private fun launchVoiceAssistantFallbackIntents() {
        val fallbackIntents = listOf(
            Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        for (intent in fallbackIntents) {
            val ok = try {
                startActivity(intent)
                true
            } catch (_: Throwable) {
                false
            }
            if (ok) {
                appLog.writeProbe("voice open action=${intent.action}")
                return
            }
        }
        appLog.writeProbe("voice open failed=no-assistant")
        toast("Chưa cài trợ lý giọng nói (Kiki / Google)")
    }

    private var reverseProbe: Runnable? = null

    private fun evaluateTurnSignalOverlay(
        leftSignal: Boolean,
        rightSignal: Boolean,
        hazard: Boolean,
    ) {
        if (stock360.blocked()) return
        val now = SystemClock.elapsedRealtime()
        val gear = if (gearSource.reversing) "R" else viewModel.telemetry.value.gear
        val uiState = viewModel.uiState.value
        val next = cameras.turnSignalController.update(
            leftSignal = leftSignal,
            rightSignal = rightSignal,
            hazard = hazard,
            turnSignalCamEnabled = uiState.turnSignalCamEnabled,
            fullScreen360Open = cameras.fullScreen360Open,
            nowMs = now,
            gear = gear,
            autoOpen360OnHazard = uiState.autoOpen360OnHazard,
            autoOpen360OnReverse = uiState.autoOpen360OnReverse,
        )
        mainHandler.removeCallbacks(turnSignalExpiryRunnable)
        cameras.turnSignalController.nextExpiryDelayMs(now)?.let { delayMs ->
            mainHandler.postDelayed(turnSignalExpiryRunnable, delayMs)
        }
        if (next != cameras.currentSideOverlay) {
            appLog.writeProbe(
                "cam turn left=$leftSignal right=$rightSignal hazard=$hazard gear=$gear side=$next",
            )
            cameras.currentSideOverlay = next
            applyCameraOverlayVisibility()
        }

        // Handle full-screen 360 auto-open / auto-close driven by vehicle signals.
        val requested360 = cameras.turnSignalController.requestedFull360
        if (requested360 != null &&
            (!cameras.fullScreen360Open || !cameras.fullScreen360AutoOpened || cameras.fullScreen360Angle != requested360)
        ) {
            appLog.writeProbe("cam auto-360 angle=$requested360 gear=$gear hazard=$hazard")
            cameras.fullScreen360AutoOpened = true
            cameras.fullScreen360Open = true
            cameras.fullScreen360Angle = requested360
            cameras.currentSideOverlay = SideCamOverlay.NONE
            cameraPreviewBridge.setTurnCameraTrial(null)
            mainHandler.removeCallbacks(turnSignalExpiryRunnable)
            applyCameraOverlayVisibility()
        } else if (requested360 == null && cameras.fullScreen360AutoOpened && cameras.fullScreen360Open) {
            // Hold window expired — close the auto-opened 360 and resume ADAS.
            appLog.writeProbe("cam auto-360 close gear=$gear")
            cameras.fullScreen360AutoOpened = false
            cameras.fullScreen360Open = false
            applyCameraOverlayVisibility()
            evaluateTurnSignalOverlay(leftSignal, rightSignal, hazard) // re-arm side overlay
        }
    }

    private fun dismissTurnSignalOverlay() {
        val now = SystemClock.elapsedRealtime()
        cameras.turnSignalController.dismissCurrentTurn(now)
        cameras.currentSideOverlay = SideCamOverlay.NONE
        mainHandler.removeCallbacks(turnSignalExpiryRunnable)
        cameras.turnSignalController.nextExpiryDelayMs(now)?.let { delayMs ->
            mainHandler.postDelayed(turnSignalExpiryRunnable, delayMs)
        }
        applyCameraOverlayVisibility()
    }

    private fun open360Entry() {
        if (gearSource.reversing) return
        mainHandler.removeCallbacks(restorePaneRunnable)
        if (viewModel.uiState.value.replaceStock360Enabled) {
            openFullScreen360(CameraViewAngle.ALL_4)
        } else {
            launchStock360AppFullScreen(overrideComponent = null)
        }
    }

    private fun openFullScreen360(angle: CameraViewAngle) {
        if (gearSource.reversing || stock360.blocked()) return
        cameraPreviewBridge.setTurnCameraTrial(null)
        cameras.fullScreen360Open = true
        cameras.fullScreen360Angle = angle
        cameras.fullScreen360AutoOpened = false  // manual open — vendor suppression doesn't apply

        // Hide any active turn-signal side overlay while Full-Screen 360 is up.
        cameras.currentSideOverlay = SideCamOverlay.NONE
        cameras.turnSignalController.reset()
        mainHandler.removeCallbacks(turnSignalExpiryRunnable)
        applyCameraOverlayVisibility()
    }

    private fun selectFullScreen360Angle(angle: CameraViewAngle) {
        cameras.fullScreen360Angle = angle
        cameraPreviewBridge.fullScreen360Angle = angle
        applyCameraOverlayVisibility()
    }

    private fun closeFullScreen360() {
        if (!cameras.fullScreen360Open) return
        cameras.fullScreen360Open = false
        cameras.fullScreen360AutoOpened = false
        applyCameraOverlayVisibility()
        evaluateTurnSignalOverlay(
            leftSignal = cameras.lastTelemetryTurnLeft,
            rightSignal = cameras.lastTelemetryTurnRight,
            hazard = cameras.lastTelemetryHazard,
        )
    }

    private fun launchStock360FromOverlay() = launchStock360AppFullScreen(null)

    private fun clearStockHandover() {
        stockToken?.let { stock360.cancel(it) }
        stockToken = null
        stockLaunched = false
    }

    private fun launchStock360AppFullScreen(overrideComponent: ComponentName?) {
        if (gearSource.reversing || stock360.blocked()) return
        val component = overrideComponent ?: appGrid.find360Component()
        if (component == null) {
            toast("Chưa cài camera 360 gốc")
            return
        }
        val token = stock360.begin() ?: return
        stockToken = token
        appLog.writeProbe("cam stock pending token=$token atNs=${SystemClock.elapsedRealtimeNanos()}")
        val expires = SystemClock.elapsedRealtime() + 1_000L
        val reopen = cameras.fullScreen360Open
        val wasAutomatic = cameras.fullScreen360AutoOpened
        cameras.fullScreen360Open = false
        cameras.fullScreen360AutoOpened = false
        cameras.currentSideOverlay = SideCamOverlay.NONE
        cameraPreviewBridge.setTurnCameraTrial(null)
        mainHandler.removeCallbacks(restorePaneRunnable)
        applyCameraOverlayVisibility()

        val restore = {
            clearStockHandover()
            cameras.fullScreen360Open = reopen
            cameras.fullScreen360AutoOpened = wasAutomatic
            applyCameraOverlayVisibility()
            toast("Camera đang nhả, vui lòng thử lại")
        }
        val timeout = Runnable {
            if (stockToken == token && !stockLaunched) restore()
        }
        mainHandler.postDelayed(timeout, (expires - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        val ack: () -> Unit = {
            window.decorView.postOnAnimation {
                if (stockToken != token || gearSource.reversing || !launcherWindow.visible) return@postOnAnimation
                if (getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return@postOnAnimation
                if (SystemClock.elapsedRealtime() >= expires) {
                    timeout.run()
                    return@postOnAnimation
                }
                if (!stock360.activate(token)) return@postOnAnimation
                appLog.writeProbe("cam stock active token=$token atNs=${SystemClock.elapsedRealtimeNanos()}")
                mainHandler.removeCallbacks(timeout)
                stockLaunched = true
                if (openFullScreen(component, "360", "stock-360-fullscreen", stockCommit = true) != "ok") {
                    restore()
                }
            }
        }
        if (cameraPreviewBridge.reconcileCamera != null) {
            runCatching {
                startService(
                    Intent(this, ScreenCaptureService::class.java)
                        .setAction(ScreenCaptureService.ACTION_YIELD_FOR_STOCK_360)
                        .putExtra(ScreenCaptureService.EXTRA_STOCK_TOKEN, token),
                )
            }.onSuccess { stock360.awaitIdle(token, ack) }
        } else {
            stock360.awaitIdle(token, ack)
        }
    }

    private fun setTurnCameraTrial(trial: TurnCameraTrial?) {
        if (trial == null && cameraPreviewBridge.turnCameraTrial.value == null) return
        if (trial != null) {
            val t = viewModel.telemetry.value
            if (viewModel.drivingStateNow() != DrivingState.PARKED || gearSource.reversing ||
                pausedByExternalApp || !isParkedForTurnCamera(gearSource, drivingLock) || t.gear != "P" ||
                t.turnLeft || t.turnRight || t.hazard || cameras.fullScreen360Open ||
                cameras.currentSideOverlay != SideCamOverlay.NONE || cameraPreviewBridge.quadConfig.feedMode != CameraFeedMode.QUAD_2X2
            ) return
            if (!hasCameraPermission()) {
                // Do not use the ADAS permission callback: it would enable detection.
                turnCameraPermissionRequest.launch(Manifest.permission.CAMERA)
                return
            }
        }
        cameraPreviewBridge.setTurnCameraTrial(trial)
        applyCameraOverlayVisibility()
    }

    private fun confirmTurnCameraLayout(dvr: Boolean) {
        val trial = cameraPreviewBridge.turnCameraTrial.value ?: return
        if (gearSource.reversing || trial.dvrLayout != dvr || cameras.fullScreen360Open || pausedByExternalApp ||
            !isParkedForTurnCamera(gearSource, drivingLock) || detectGate.source != AdasSource.CAMERA
        ) return
        viewModel.confirmTurnCameraLayout(trial)
    }

    private fun applyCameraOverlayVisibility() {
        if (gearSource.reversing || cameras.fullScreen360Open || stock360.blocked()) {
            fullscreenHome.dismiss("camera-priority")
        }
        cameraPreviewBridge.requestedSideOverlay = if (cameras.fullScreen360Open) SideCamOverlay.NONE else cameras.currentSideOverlay
        cameraPreviewBridge.fullScreen360Open = cameras.fullScreen360Open
        cameraPreviewBridge.fullScreen360Angle = cameras.fullScreen360Angle

        val host = cameraOverlayHost
        val hasOverlayPerm = host?.canDrawOverlays() == true
        viewModel.onOverlayPermissionChanged(hasOverlayPerm)

        host?.requestTarget(when {
            !hasOverlayPerm -> null
            cameras.fullScreen360Open -> GlTargetId.FULL360
            cameras.currentSideOverlay != SideCamOverlay.NONE -> GlTargetId.SIDE_CAM
            else -> null
        })
        val overlayShown = if (host == null || !hasOverlayPerm) {
            false
        } else if (cameras.fullScreen360Open) {
            host.hideSideOverlay()
            host.showOrUpdateFull360(true, cameras.fullScreen360Angle)
        } else {
            host.hideFull360()
            host.showOrUpdateSideOverlay(cameras.currentSideOverlay)
        }
        val overlayRequested = cameras.fullScreen360Open || cameras.currentSideOverlay != SideCamOverlay.NONE
        appLog.writeProbe(
            "cam overlay apply perm=$hasOverlayPerm hwUnavailable=${host?.overlayHardwareUnavailable} " +
                "overlayShown=${overlayShown && overlayRequested} full360=${cameras.fullScreen360Open} side=${cameras.currentSideOverlay}",
        )
        if (overlayShown) {
            viewModel.setFallbackOverlayState(SideCamOverlay.NONE, false, cameras.fullScreen360Angle)
        } else {
            host?.hideSideOverlay()
            host?.hideFull360()
            viewModel.setFallbackOverlayState(
                sideOverlay = if (cameras.fullScreen360Open) SideCamOverlay.NONE else cameras.currentSideOverlay,
                full360Open = cameras.fullScreen360Open,
                full360Angle = cameras.fullScreen360Angle,
            )
        }

        val internalReverse = gearSource.reversing && viewModel.uiState.value.autoOpen360OnReverse
        val trial = cameraPreviewBridge.turnCameraTrial.value != null
        val demand = cameraDemand(
            homeVisible = launcherWindow.visible,
            adasEnabled = detectGate.enabled,
            cameraPermission = hasCameraPermission(),
            overlayVisible = (overlayShown && overlayRequested) || (launcherWindow.visible && (overlayRequested || trial || bodyPreview)),
            stock = stock360.blocked(),
            oemReverse = gearSource.reversing && !internalReverse,
            internalReverse = internalReverse,
        )
        cameraPreviewBridge.cameraDemand = demand
        if (stock360.blocked()) return
        val reconcile = cameraPreviewBridge.reconcileCamera
        if (reconcile != null) {
            reconcile(demand)
        } else if (demand != CameraDemand.Idle) {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, ScreenCaptureService::class.java)
                        .setAction(ScreenCaptureService.ACTION_RECONCILE_CAMERA),
                )
            }.onFailure {
                detectGate.reportCameraError("foreground-start")
                appLog.writeProbe("cam demand start failed: ${it.javaClass.simpleName}")
            }
        }
    }

    private fun requestOverlayPermission() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    "package:$packageName".toUri(),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            openSystemSettings()
        }
    }

    private fun openSystemSettings() {
        bootHomeGuard.onUserOpenedApp()
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            toast("Không mở được cài đặt hệ thống")
        }
    }

    /** Opens vendor head-unit Car Settings (`com.hcn.autosetting`) strictly in Full-Screen mode. */
    private fun openCarSettings() {
        bootHomeGuard.onUserOpenedApp()
        val info = appGrid.mainActivity(CAR_SETTINGS_PACKAGE)
        val component = info?.let { ComponentName(it.packageName, it.name) }
            ?: packageManager.getLaunchIntentForPackage(CAR_SETTINGS_PACKAGE)?.component
        if (component != null) {
            openFullScreen(component, "settings", "car-settings-fullscreen", clearPersistedPane = true)
            return
        }
        val fallbackIntent = packageManager.getLaunchIntentForPackage(CAR_SETTINGS_PACKAGE)
        if (fallbackIntent != null) {
            mainHandler.removeCallbacks(restorePaneRunnable)
            fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(fallbackIntent)
                return
            } catch (_: Throwable) {
            }
        }
        openSystemSettings()
    }

    private fun closeActivePane() {
        mainHandler.removeCallbacks(restorePaneRunnable)
        val wasPaneUp = viewModel.paneUp
        pipActive = false
        viewModel.paneRect = null
        launcherWindow.appPane = null
        viewModel.onColumnTakenChanged(false)
        viewModel.onActivePaneChanged(null, null, persist = true)
        if (wasPaneUp && isDefaultHome(this)) {
            try {
                moveTaskToBack(false)
            } catch (_: Throwable) {
            }
        }
    }

    private fun swapPane() {
        val currentSlot = viewModel.activePaneSlot
        val currentComp = viewModel.activePaneComponent
        if (viewModel.paneUp && currentSlot != null && currentComp != null) {
            val opposite = currentSlot.opposite()
            launchPane(currentComp, if (opposite == PaneSlot.RIGHT) "widget" else "rail", opposite)
            return
        }
        // No active pane yet: switch target slot (and re-open its remembered app if one exists).
        val nextSlot = if (viewModel.uiState.value.targetPane == PaneLaunchMode.LEFT) PaneSlot.RIGHT else PaneSlot.LEFT
        viewModel.selectTargetPane(nextSlot.toLaunchMode())
        val remembered = if (nextSlot == PaneSlot.LEFT) viewModel.leftPaneComponent else viewModel.rightPaneComponent
        if (remembered != null) {
            launchPane(remembered, if (nextSlot == PaneSlot.RIGHT) "widget" else "rail", nextSlot)
        }
    }

    /**
     * 1-tap expand: relaunches the active floating-pane app in clean full-screen mode (no bounds,
     * `FLAG_ACTIVITY_NEW_TASK` only) and clears active floating-pane state so IME / full keyboard
     * works comfortably and the floating pane will not re-cover it on return.
     */
    private fun expandActivePane() {
        val active = viewModel.activePaneComponent ?: return
        if (!viewModel.paneUp || gearSource.reversing || cameras.fullScreen360Open || stock360.blocked()) return
        val missingPermission = fullscreenHome.unavailableMessage()
        missingPermission?.let { toast(getString(it)) }
        val launchTimeMs = System.currentTimeMillis()
        appLog.writeProbe("pane expand-fullscreen ${active.packageName}")
        when (openFullScreen(active, "rail", "expand-fullscreen", clearPersistedPane = true)) {
            "ok" -> if (missingPermission == null) fullscreenHome.show(active.packageName, launchTimeMs)
            "reverse", "handover" -> Unit
            else -> toast(getString(R.string.fullscreen_expand_failed))
        }
    }

    internal fun returnFromExpandedApp(): Boolean =
        requestHome("overlay", fullscreenHome.targetPackage ?: "unknown")

    private fun requestHome(source: String, target: String): Boolean {
        val details = "src=$source target=$target"
        val guard = when {
            gearSource.reversing -> "reversing"
            cameras.fullScreen360Open -> "fullScreen360Open"
            stock360.blocked() -> "stock360.blocked"
            else -> null
        }
        if (guard != null) {
            appLog.writeProbe("pane fullscreen-home return $details result=blocked:$guard")
            return false
        }
        return try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            appLog.writeProbe("pane fullscreen-home return requested $details result=ok")
            true
        } catch (e: RuntimeException) {
            appLog.writeProbe("pane fullscreen-home return failed ${e.javaClass.simpleName} $details result=failed:${e.javaClass.simpleName}")
            toast(getString(R.string.fullscreen_home_failed))
            false
        }
    }

    private fun volume(direction: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun mediaKey(code: Int) {
        if (viewModel.controlMedia(code)) return
        val am = getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            toast("Không mở được cài đặt quyền đọc thông báo")
        }
    }

    private fun requestTpmsPermissions() {
        val perms = requiredTpmsPermissions()
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            viewModel.onTpmsPermissionResult()
            return
        }
        val permanentlyDenied = tpmsPermissionAsked &&
            missing.none { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
        if (permanentlyDenied) {
            openAppDetailsSettingsForTpms()
            return
        }
        tpmsPermissionAsked = true
        tpmsPermissionRequest.launch(perms)
    }

    private fun openAppDetailsSettingsForTpms() {
        bootHomeGuard.onUserOpenedApp()
        toast(getString(R.string.ac_tpms_perm_settings_toast))
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:$packageName".toUri(),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            openSystemSettings()
        }
    }

    private fun openLocationSettings() {
        bootHomeGuard.onUserOpenedApp()
        try {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openSystemSettings()
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestEnableBluetooth() {
        bootHomeGuard.onUserOpenedApp()
        val launched = runCatching {
            bluetoothEnableRequest.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            true
        }.getOrElse { false }
        if (!launched) {
            try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (_: Throwable) {
                openSystemSettings()
            }
        }
    }

    private fun openNotification(item: ActivityNotification) {
        viewModel.dismissActivityCenter()
        val launchMode = resolveNotificationLaunchMode(
            packageName = item.packageName,
            activeSlot = if (viewModel.paneUp) viewModel.activePaneSlot else null,
            targetMode = viewModel.uiState.value.targetPane,
            extraFullscreenPackages = viewModel.uiState.value.quickApps.extraFullscreenPackages(),
        )
        val slot = launchMode.toPaneSlotOrNull()
        val pi = viewModel.notificationPendingIntent(item.key)
        if (pi != null) {
            val boundsOptions = if (slot != null && isDefaultHome(this)) {
                paneLaunchOptions(this, paneSlotBounds(slot))
            } else {
                null
            }
            val sent = try {
                if (boundsOptions != null) {
                    pi.send(this, 0, null, null, null, null, boundsOptions)
                } else {
                    pi.send()
                }
                true
            } catch (_: PendingIntent.CanceledException) {
                false
            } catch (_: Throwable) {
                try {
                    pi.send()
                    true
                } catch (_: Throwable) {
                    false
                }
            }
            if (sent) return
        }
        val info = appGrid.mainActivity(item.packageName)
        if (info != null) {
            val component = ComponentName(info.packageName, info.name)
            if (slot == null) {
                openFullScreen(component, "notif", "mode-fullscreen", clearPersistedPane = true)
            } else {
                launchPane(component, "notif", slot)
            }
            return
        }
        val launch = packageManager.getLaunchIntentForPackage(item.packageName)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { startActivity(launch) } catch (_: Throwable) {}
        } else {
            toast("Không mở được ${item.appName}")
        }
    }

    private fun recordBug() {
        val ctx = applicationContext
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    bugSnapshot.write(ctx, diagnosticSsh.state(), "activity_center").absolutePath
                }.getOrDefault(ctx.getString(R.string.ac_bug_failed))
            }
            Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun triggerQuickScreenshot() {
        viewModel.dismissActivityCenter()
        requestScreenToolsProjection(ScreenToolsService.ACTION_SCREENSHOT)
    }

    private fun toggleQuickScreenRecord() {
        if (viewModel.activityCenter.value.screenTools.isRecording) {
            stopQuickScreenRecord()
            return
        }
        viewModel.dismissActivityCenter()
        requestScreenToolsProjection(ScreenToolsService.ACTION_START_RECORD)
    }

    private fun stopQuickScreenRecord() {
        try {
            startService(
                Intent(this, ScreenToolsService::class.java)
                    .setAction(ScreenToolsService.ACTION_STOP_RECORD),
            )
        } catch (_: Throwable) {
        }
    }

    private fun requestScreenToolsProjection(action: String) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val capture = manager?.createScreenCaptureIntent()
        if (capture == null) {
            toast("Thiết bị không hỗ trợ chụp/quay màn hình")
            return
        }
        pendingScreenToolAction = action
        screenToolsProjectionConsent.launch(capture)
    }

    private fun dispatchScreenToolsService(action: String, resultCode: Int, data: Intent) {
        val ok = runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, ScreenToolsService::class.java)
                    .setAction(action)
                    .putExtra(ScreenToolsService.EXTRA_RESULT_CODE, resultCode)
                    .putExtra(ScreenToolsService.EXTRA_RESULT_DATA, data),
            )
            true
        }.getOrElse { err ->
            appLog.writeProbe("tools start fail action=$action ${err.javaClass.simpleName}: ${err.message}")
            false
        }
        if (ok) {
            mainHandler.postDelayed(rehideSystemBarsRunnable, 300L)
        } else {
            toast("Không khởi chạy được dịch vụ chụp/quay màn hình")
        }
    }

    private fun openTimeSettings() {
        bootHomeGuard.onUserOpenedApp()
        try {
            startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            toast("Không mở được cài đặt ngày giờ")
        }
    }

    private fun openCalendar() {
        val component = appGrid.findCalendarComponent()
        if (component == null) {
            openTimeSettings()
        } else {
            val slot = viewModel.resolveFloatingSlot(PaneSlot.RIGHT)
            val from = if (slot == PaneSlot.RIGHT) "widget" else "rail"
            launchPane(component, from, slot)
        }
    }

    private fun openTile(entry: AppEntry, mode: PaneLaunchMode) {
        val component = entry.component
        if (component == null) {
            toast("Chưa cài ${entry.label}")
            return
        }
        // Camera 360 packages ALWAYS open Full-Screen (and release Camera2 cleanly first if opening stock 360).
        val cam360Pkg = appGrid.find360Component()?.packageName
        if (entry.packageName in ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES || entry.packageName == cam360Pkg) {
            launchStock360AppFullScreen(overrideComponent = component)
            return
        }
        val extraFull = viewModel.uiState.value.quickApps.extraFullscreenPackages()
        val effectiveMode = if (isAlwaysFullscreenPackage(entry.packageName, extraFull)) {
            PaneLaunchMode.FULLSCREEN
        } else {
            mode
        }
        val slot = effectiveMode.toPaneSlotOrNull()
        if (slot == null) {
            openFullScreen(component, "list", "mode-fullscreen", clearPersistedPane = true)
        } else {
            val from = if (slot == PaneSlot.RIGHT) "widget" else "list"
            launchPane(component, from, slot)
        }
    }

    /**
     * Launches [component] into [slot] (column 1 = [PaneSlot.LEFT], column 3 = [PaneSlot.RIGHT])
     * using the exact bounded-window mechanism verified from ZA002's `/system/framework/services.jar`
     * (`ActivityStarter.startActivityUnchecked`), `HLauncher` (`Workspace.startFreeformActivity`),
     * and `TMAS_T500_VF3_ODO_v1_5.apk` (`RendererActivity.showPipViewDriverMode`):
     * bare component `Intent` + `0x10001000` + `ActivityOptions.makeCustomAnimation(0, 0).setLaunchBounds(bounds)`.
     *
     * CRITICAL ZA002 WM RULE: `services.jar` checks `getHomeStack().shouldBeVisible(null)` before
     * starting any bounded freeform activity and silently returns `START_SUCCESS` (no window!) when
     * `homeStack` is hidden behind a non-default launcher. Therefore, when this app is NOT yet set as
     * the default Home launcher, fall back cleanly to full-screen launch so apps always open.
     */
    private fun launchPane(
        component: ComponentName,
        from: String,
        slot: PaneSlot = if (from == "widget") PaneSlot.RIGHT else PaneSlot.LEFT,
        userInitiated: Boolean = true,
        source: String = if (userInitiated) "manual" else "pending",
    ) {
        if (gearSource.reversing) return
        appLog.writeProbe("pane launch src=$source pkg=${component.packageName}")
        if (userInitiated) {
            bootHomeGuard.onUserOpenedApp()
        }
        val extraFull = viewModel.uiState.value.quickApps.extraFullscreenPackages()
        if (isAlwaysFullscreenPackage(component.packageName, extraFull)) {
            openFullScreen(component, from, "always-fullscreen", clearPersistedPane = true)
            return
        }
        mainHandler.removeCallbacks(restorePaneRunnable)
        mainHandler.removeCallbacks(rehideSystemBarsRunnable)
        appLog.writeProbe(paneTapLine(component.packageName, component.className, from))
        val defaultHome = isDefaultHome(this)
        viewModel.onDefaultHomeChanged(defaultHome)
        if (!defaultHome) {
            openFullScreen(component, from, "not-default-home", clearPersistedPane = false)
            return
        }
        val bounds = paneSlotBounds(slot)
        val options = paneLaunchOptions(this, bounds)
        val route = if (slot == PaneSlot.RIGHT) "bounds-right" else "bounds-left"
        appLog.writeProbe(paneModeLine(route, if (options != null) "ok" else "no-options", bounds.left, bounds.top, bounds.right, bounds.bottom))

        val outcome = startOpen(component, from, options, pane = true)
        if (outcome != "ok") {
            openFullScreen(component, from, "bounds start failed: $outcome", clearPersistedPane = false)
            return
        }
        pipActive = false
        viewModel.paneRect = Rect(bounds)
        launcherWindow.appPane = Rect(bounds)
        viewModel.onActivePaneChanged(slot, component, persist = true)
        appLog.writeProbe(launcherWindowLine(route, launcherWindow.appPane))
    }

    private fun openFullScreen(
        component: ComponentName,
        from: String,
        why: String,
        clearPersistedPane: Boolean = true,
        stockCommit: Boolean = false,
    ): String {
        if (gearSource.reversing) return "reverse"
        if (!stockCommit && component.packageName == DefaultAppGridRepository.CAM360_PACKAGE) {
            launchStock360AppFullScreen(component)
            return "handover"
        }
        bootHomeGuard.onUserOpenedApp()
        mainHandler.removeCallbacks(restorePaneRunnable)
        mainHandler.removeCallbacks(rehideSystemBarsRunnable)
        appLog.writeProbe(paneFallbackLine("$from $why"))
        val outcome = startOpen(component, from, options = null, pane = false, stockCommit = stockCommit)
        // A failed fullscreen start must not discard a usable floating pane.
        if (outcome != "ok") return outcome
        pipActive = false
        viewModel.paneRect = null
        launcherWindow.appPane = null
        viewModel.onColumnTakenChanged(false)
        viewModel.onActivePaneChanged(null, null, persist = clearPersistedPane)
        return outcome
    }

    private fun startOpen(component: ComponentName, from: String, options: Bundle?, pane: Boolean, stockCommit: Boolean = false): String {
        fullscreenHome.dismiss("another-launch")
        if (!stockCommit && component.packageName == DefaultAppGridRepository.CAM360_PACKAGE) {
            launchStock360AppFullScreen(component)
            return "handover"
        }
        val intent = if (pane) {
            paneLaunchIntent(component)
        } else {
            fullScreenLaunchIntent(component)
        }
        val outcome = try {
            startActivity(intent, options)
            "ok"
        } catch (e: Throwable) {
            "${e.javaClass.name}: ${e.message}"
        }
        val vendor = VENDOR_APP_PREFIXES.any { component.packageName.startsWith(it) }
        lifecycleScope.launch(Dispatchers.IO) {
            appLog.writeProbe(
                openLine(
                    component.packageName, component.className, from, outcome,
                    resolve = runCatching {
                        packageManager.resolveActivity(launcherIntent(component), 0)?.activityInfo?.name
                    }.getOrNull() ?: "none",
                    exported = if (vendor) {
                        runCatching { packageManager.getActivityInfo(component, 0).exported }.getOrNull()
                    } else null,
                ),
            )
        }
        return outcome
    }

    private fun launcherIntent(component: ComponentName) =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)

    private fun toggleAdas() {
        if (detectGate.enabled) {
            viewModel.setAdasEnabled(false)
            applyCameraOverlayVisibility()
            if (hasCameraPermission()) {
                toast("Đã tắt nhận diện ADAS")
                return
            }
            startService(
                Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_STOP)
                    .putExtra(ScreenCaptureService.EXTRA_WHY, "owner")
                    .putExtra(ScreenCaptureService.EXTRA_TRIGGER, "home"),
            )
            toast("Đã tắt nhận diện ADAS")
            return
        }
        // Prefer direct Camera2 front-road capture so ADAS draws directly on the launcher UI
        // without opening Camera 360 or requesting a MediaProjection dialog.
        if (hasCameraPermission()) {
            viewModel.setAdasEnabled(true)
            startCameraAdas("home")
            return
        }
        cameraPermissionRequest.launch(Manifest.permission.CAMERA)
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun retryCameraAdas() {
        if (!hasCameraPermission()) {
            cameraPermissionRequest.launch(Manifest.permission.CAMERA)
            return
        }
        viewModel.setAdasEnabled(true)
        applyCameraOverlayVisibility()
        val started = runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_RETRY_CAMERA)
                    .putExtra(ScreenCaptureService.EXTRA_TRIGGER, "manual-retry"),
            )
            true
        }.getOrElse {
            appLog.writeProbe("cam retry fail ${it.javaClass.name}: ${it.message}")
            false
        }
        if (started) {
            appLog.writeProbe("cam retry request trigger=manual-retry")
        }
    }

    private fun startCameraAdas(trigger: String) {
        if (gearSource.reversing) return
        applyCameraOverlayVisibility()
        appLog.writeProbe("cam demand trigger=$trigger")
        mainHandler.postDelayed(rehideSystemBarsRunnable, 300L)
    }

    private fun requestMediaProjectionConsent() {
        if (detectGate.consent != null) {
            viewModel.setAdasEnabled(true)
            startCapture("home")
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        val capture = manager?.createScreenCaptureIntent()
        if (capture == null) {
            appLog.writeProbe("cap no MediaProjectionManager trigger=home")
            toast("Thiết bị không hỗ trợ ghi hình màn hình")
            return
        }
        projectionConsent.launch(capture)
    }

    private fun startCapture(trigger: String) {
        if (gearSource.reversing) return
        val data = detectGate.consent ?: return
        val started = runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_START)
                    .putExtra(ScreenCaptureService.EXTRA_RESULT, data)
                    .putExtra(ScreenCaptureService.EXTRA_CODE, Activity.RESULT_OK)
                    .putExtra(ScreenCaptureService.EXTRA_TRIGGER, trigger),
            )
            true
        }.getOrElse {
            appLog.writeProbe("cap start fail trigger=$trigger ${it.javaClass.name}: ${it.message}")
            false
        }
        if (started) {
            appLog.writeProbe("cap start request trigger=$trigger")
            mainHandler.postDelayed(rehideSystemBarsRunnable, 300L)
        }
    }

    private fun restorePendingPane(): Boolean {
        val (component, slot) = viewModel.takePendingPaneRestore() ?: return false
        if (!viewModel.paneUp) {
            logRestoreDecision(component.packageName, "pending", "restore")
            launchPane(component, if (slot == PaneSlot.RIGHT) "widget" else "rail", slot, userInitiated = false)
            return true
        }
        return false
    }

    private companion object {
        /** The one activity that owns the view model, the overlays and the shared camera state. */
        var live = WeakReference<MainActivity>(null)

        const val POLICY_CONTROL = "policy_control"
        val LOCATION_PERMISSIONS = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val VENDOR_APP_PREFIXES = listOf("com.hcn.", "com.tmas.", "ivicar.")
    }
}

internal class OverlayReturnMarker {
    private var armedAt: Long? = null

    fun record(started: Boolean, now: Long) {
        armedAt = if (started) now else null
    }

    fun clear() {
        armedAt = null
    }

    fun consumeAge(now: Long): Long? {
        val start = armedAt ?: return null
        clear()
        return now - start
    }
}

internal fun restoreActivePaneOnResume(
    returningFromExternal: Boolean,
    paneUp: Boolean,
    overlayAgeMs: Long?,
    cameraPriority: Boolean,
): Boolean {
    val freshOverlayReturn = overlayAgeMs != null && overlayAgeMs in 0 until LAUNCH_GRACE_MS
    return returningFromExternal && paneUp && (cameraPriority || !freshOverlayReturn)
}

private val SKIN_ACTIVITIES = listOf("skin", "widget", "config", "setting")

/**
 * Which of a package's MAIN+LAUNCHER activities to open: the app's own screen, i.e. the first whose
 * class name is not a skin / widget / config screen.
 */
internal fun mainScreen(names: List<String>): String? =
    names.firstOrNull { name -> SKIN_ACTIVITIES.none { name.contains(it, ignoreCase = true) } }
        ?: names.firstOrNull()
