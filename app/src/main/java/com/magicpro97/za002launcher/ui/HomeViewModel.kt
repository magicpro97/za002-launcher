package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.data.SourceLog
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.speed.SPEED_HOLD_MS
import com.magicpro97.za002launcher.domain.speed.SpeedHold
import com.magicpro97.za002launcher.domain.CarSign
import com.magicpro97.za002launcher.domain.carColor
import com.magicpro97.za002launcher.domain.carModel
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import com.magicpro97.za002launcher.domain.DrivingState
import dagger.hilt.android.qualifiers.ApplicationContext
import com.magicpro97.za002launcher.activitycenter.TripLog
import com.magicpro97.za002launcher.activitycenter.VehicleAlertMonitor
import kotlinx.coroutines.flow.collectLatest
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.BootHomeGuard
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.FloatingPaneState
import com.magicpro97.za002launcher.ImportedModel
import com.magicpro97.za002launcher.LiveCanBus
import com.magicpro97.za002launcher.PaneLaunchMode
import com.magicpro97.za002launcher.PaneSlot
import com.magicpro97.za002launcher.QuickLaunchSlot
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.afterFloatingLaunch
import com.magicpro97.za002launcher.afterFullScreenTransition
import com.magicpro97.za002launcher.domain.usbOr
import com.magicpro97.za002launcher.isAutoRestoreBlockedPackage
import com.magicpro97.za002launcher.resolveActivePaneLabel
import com.magicpro97.za002launcher.resolveFloatingLaunchSlot
import com.magicpro97.za002launcher.resolveRestoredTargetPane
import com.magicpro97.za002launcher.activitycenter.ActivityCenterNotificationRepository
import com.magicpro97.za002launcher.activitycenter.ActivityNotification
import com.magicpro97.za002launcher.activitycenter.HEALTH_POLL_INTERVAL_MS
import com.magicpro97.za002launcher.activitycenter.ScreenToolsRepository
import com.magicpro97.za002launcher.activitycenter.TpmsAvailability
import com.magicpro97.za002launcher.activitycenter.TpmsPressureUnit
import com.magicpro97.za002launcher.activitycenter.TpmsRepository
import com.magicpro97.za002launcher.activitycenter.TpmsSystemAction
import com.magicpro97.za002launcher.activitycenter.VehicleHealthRepository
import com.magicpro97.za002launcher.activitycenter.VehicleHealthSnapshot
import com.magicpro97.za002launcher.activitycenter.WheelPosition
import com.magicpro97.za002launcher.data.NightMode
import com.magicpro97.za002launcher.data.isNightAt
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.CarPreferences
import com.magicpro97.za002launcher.data.CarPrefsRepository
import com.magicpro97.za002launcher.data.OFFLINE_CARD
import com.magicpro97.za002launcher.data.RESTART_CARD
import com.magicpro97.za002launcher.data.Weather
import com.magicpro97.za002launcher.data.WeatherRepository
import com.magicpro97.za002launcher.data.shouldAttemptPaneRestore
import com.magicpro97.za002launcher.detect.AdasViewMode
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.CameraFeedMode
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.TurnCameraTrial
import com.magicpro97.za002launcher.detect.isParkedForTurnCamera
import com.magicpro97.za002launcher.detect.CameraQuadrant
import com.magicpro97.za002launcher.detect.BodyLine
import com.magicpro97.za002launcher.detect.QuadTileInset
import com.magicpro97.za002launcher.detect.QuadTileCalibration
import com.magicpro97.za002launcher.detect.CameraViewAngle
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.SideCamOverlay
import com.magicpro97.za002launcher.detect.loadIviCameraMapOnce
import com.magicpro97.za002launcher.di.VehicleRuntimeFactory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * Hilt-injected state holder for the launcher home screen (Google Guide to App Architecture).
 *
 * Splits high-frequency vehicle telemetry ([telemetry]) and minute clock ([clock]) out of
 * [uiState] so 20 Hz CAN frames never recompose rails, app grid, or widgets. Owns [SpeedHold]
 * + GPS speed fallback, DataStore preferences, crash-loop-guarded pane restore, and weather loop.
 */
@HiltViewModel
class HomeViewModel @Inject internal constructor(
    @ApplicationContext context: Context,
    private val appLog: AppLog,
    private val bootHomeGuard: BootHomeGuard,
    private val carPrefs: CarPrefsRepository,
    private val weatherRepo: WeatherRepository,
    private val appGrid: AppGridRepository,
    private val runtimeFactory: VehicleRuntimeFactory,
    private val notificationRepo: ActivityCenterNotificationRepository,
    private val screenToolsRepo: ScreenToolsRepository,
    private val healthRepo: VehicleHealthRepository,
    private val tpmsRepo: TpmsRepository,
    private val tripLog: TripLog,
    private val launcherWindow: LauncherWindow,
    private val cameraPreviewBridge: CameraPreviewBridge,
    private val detectGate: DetectGate,
    private val liveCanBus: LiveCanBus,
) : ViewModel() {

    private val _pendingPaneRestore = MutableStateFlow<Pair<ComponentName, PaneSlot>?>(null)
    internal val pendingPaneRestore = _pendingPaneRestore.asStateFlow()
    private val _events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HomeEvent> = _events.asSharedFlow()

    private val carSignals = runtimeFactory.createCarSignals()
    private val carProbe = if (BuildConfig.DEBUG) runtimeFactory.createCarProbe(carSignals) else null
    private val media = runtimeFactory.createMediaWatcher()
    private val address = runtimeFactory.createAddressProvider { msg ->
        _events.tryEmit(HomeEvent.Toast(msg))
    }

    private val _weather = MutableStateFlow<Weather?>(null)
    private val _tiles = MutableStateFlow<List<AppEntry>>(emptyList())
    private val _columnTaken = MutableStateFlow(false)
    private val _targetPane = MutableStateFlow(PaneLaunchMode.LEFT)
    private val _isDefaultHome = MutableStateFlow(true)
    private val _activePane = MutableStateFlow<Pair<PaneSlot?, String?>>(null to null)
    private val _hasFineLocation = MutableStateFlow(false)
    private val _hasCoarseLocation = MutableStateFlow(false)
    private val _gpsSpeed = MutableStateFlow<Int?>(null)
    private val _displaySpeed = MutableStateFlow<Int?>(null)
    private val _clock = MutableStateFlow(currentClock())
    val clock: StateFlow<ClockNow> = _clock.asStateFlow()

    private val _activityCenterOpen = MutableStateFlow(false)
    private val _health = MutableStateFlow(VehicleHealthSnapshot())
    private val _overlayFallback = MutableStateFlow(OverlayFallbackSnapshot())

    private val speedHold = SpeedHold()
    private var gpsJob: Job? = null
    private var speedExpiryJob: Job? = null
    private var weatherJob: Job? = null
    private val healthPanelVisible = MutableStateFlow(false)
    @Volatile private var foreground = false
    private var paneRestoreAttempted = false
    private var targetPaneTouched = false

    /**
     * Live floating-pane runtime state held in the ViewModel so Activity recreation never drops
     * which app/slot is active, and persisted to DataStore for cold-start/reboot recovery.
     */
    var paneUp: Boolean = false
    var activePaneSlot: PaneSlot? = null
    var activePaneComponent: ComponentName? = null
    var leftPaneComponent: ComponentName? = null
    var rightPaneComponent: ComponentName? = null
    var paneRect: Rect? = null

    private val prefsFlow: StateFlow<CarPreferences> = carPrefs.preferences
        .onEach { prefs ->
            detectGate.enabled = prefs.adasEnabled
            cameraPreviewBridge.turnCameraDvrLayout = prefs.turnCameraDvrLayout
            bootHomeGuard.setEnabled(prefs.returnHomeAfterBootEnabled)
            cameraPreviewBridge.updateUserConfig(
                feedMode = prefs.adasCameraFeedMode,
                viewAngle = prefs.adasCameraAngle,
                surroundEnabled = prefs.adasSurroundEnabled,
                cameraMap = prefs.cameraMap,
                bodyLines = prefs.bodyLines,
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = CarPreferences(),
        )

    val launcherNight: StateFlow<Boolean> = combine(prefsFlow, clock) { prefs, now ->
        prefs.nightMode.isNightAt(now.hour)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, NightMode.AUTO.isNightAt(clock.value.hour))

    fun setNightMode(mode: NightMode) {
        viewModelScope.launch { carPrefs.setNightMode(mode) }
    }

    /** Authoritative persisted ADAS toggle from DataStore, observed by MainActivity for auto-resume. */
    val adasEnabled: StateFlow<Boolean> = prefsFlow
        .map { it.adasEnabled }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
        )

    private val sourceLog = SourceLog(appLog::writeProbe)

    private val baseVehicleFlow = combine(
        carSignals.climate,
        carSignals.battery,
        carSignals.canSpeed,
        carSignals.gear,
        carSignals.parking,
    ) { climate, battery, canSpeed, gear, parking ->
        VehicleFallback(climate, battery, canSpeed, gear, parking)
    }

    private val rawVehicleFlow = combine(
        baseVehicleFlow,
        carSignals.usbFrame,
        liveCanBus.reverseChanges,
    ) { base, usb, reversing ->
        val vehicle = mergeVehicleWithUsb(base, usb, sourceLog::update)
        if (reversing) vehicle.copy(gear = "R") else vehicle
    }

    /** Dedicated high-frequency telemetry StateFlow collected ONLY by [CarStatusPane] / Settings. */
    val telemetry: StateFlow<TelemetryState> = combine(
        rawVehicleFlow,
        _displaySpeed,
        carSignals.usbStatus,
    ) { vehicle, displaySpeed, usbStatus ->
        if (BuildConfig.FAKE_SIGNALS) {
            vehicle.copy(
                climate = FakeSignals.climate,
                battery = FakeSignals.battery,
                rangeKm = FakeSignals.rangeKm,
                canSpeed = FakeSignals.speed,
                displaySpeed = FakeSignals.speed,
                gear = FakeSignals.gear,
                usbCanStatus = usbStatus,
            )
        } else {
            vehicle.copy(
                displaySpeed = displaySpeed,
                usbCanStatus = usbStatus,
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = TelemetryState(),
    )

    private val locationFlow = combine(
        address.address,
        address.speedLimit,
        _weather,
        _tiles,
        _hasFineLocation,
    ) { addr, limit, weather, tiles, fine ->
        LocationSnapshot(addr, limit, weather, tiles, fine)
    }

    private val chromeFlow = combine(
        _columnTaken,
        detectGate.liveFlow,
        _targetPane,
        _isDefaultHome,
        _activePane,
    ) { columnTaken, adasActive, targetPane, isDefaultHome, activePane ->
        ChromeSnapshot(
            columnTaken = columnTaken,
            adasActive = adasActive,
            targetPane = targetPane,
            isDefaultHome = isDefaultHome,
            activePaneSlot = activePane.first,
            activePanePackage = activePane.second,
        )
    }

    internal fun drivingStateNow() = if (BuildConfig.FAKE_SIGNALS) DrivingState.PARKED
        else carSignals.drivingState(SystemClock.elapsedRealtime())

    private inline fun editWhileParked(crossinline update: suspend () -> Unit) {
        viewModelScope.launch { if (drivingStateNow() == DrivingState.PARKED) update() }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        prefsFlow,
        locationFlow,
        media.now,
        chromeFlow,
        _overlayFallback,
    ) { prefs, loc, mediaNow, chrome, ovl ->
        val fake = BuildConfig.FAKE_SIGNALS
        val selectedImported = prefs.importedModels.firstOrNull { it.id == prefs.carModelId }
        val baseModel = carModel(prefs.carModelId)
        val paint = carColor(prefs.carColorId)
        HomeUiState(
            nightMode = prefs.nightMode,
            weather = loc.weather,
            tiles = loc.tiles,
            adasActive = chrome.adasActive,
            adasEnabled = prefs.adasEnabled,
            adasViewMode = prefs.adasViewMode,
            adasAudioAlert = prefs.adasAudioAlert,
            adasCameraFeedMode = prefs.adasCameraFeedMode,
            cameraMap = prefs.cameraMap,
            rearTrim = prefs.rearTrim,
            adasCameraAngle = prefs.adasCameraAngle,
            quadTileInsets = prefs.quadTileInsets,
            quadTileCalibrations = prefs.quadTileCalibrations,
            adasSurroundEnabled = prefs.adasSurroundEnabled,
            turnSignalCamEnabled = prefs.turnSignalCamEnabled,
            turnCameraDvrLayout = prefs.turnCameraDvrLayout,
            replaceStock360Enabled = prefs.replaceStock360Enabled,
            autoOpen360OnHazard = prefs.autoOpen360OnHazard,
            autoOpen360OnReverse = prefs.autoOpen360OnReverse,
            returnHomeAfterBootEnabled = prefs.returnHomeAfterBootEnabled,
            startupNavigatorEnabled = ovl.startupNavigatorEnabled,
            quickApps = prefs.quickApps,
            canDrawOverlays = ovl.canDrawOverlays,
            fallbackSideOverlay = ovl.sideOverlay,
            fallbackFull360Open = ovl.full360Open,
            fallbackFull360Angle = ovl.full360Angle,
            isDefaultHome = chrome.isDefaultHome,
            targetPane = chrome.targetPane,
            activePaneSlot = chrome.activePaneSlot,
            activePanePackage = chrome.activePanePackage,
            activePaneLabel = resolveActivePaneLabel(chrome.activePanePackage, loc.tiles),
            mediaNow = mediaNow,
            address = if (fake) FakeSignals.address else loc.address,
            speedLimit = if (fake) FakeSignals.speedLimit else loc.speedLimit,
            signs = if (fake) FakeSignals.signs else emptyList(),
            carModel = baseModel,
            carColor = paint,
            modelPhoto = if (selectedImported == null) baseModel.photo?.let { carDrawable(paint) } else null,
            importedModel = selectedImported,
            importedFile = selectedImported?.let(carPrefs::modelFile),
            selectedModelId = prefs.carModelId,
            importedModels = prefs.importedModels,
            plate = prefs.plate,
            showBubble = prefs.showBubble,
            bubbleX = prefs.bubbleX,
            bubbleY = prefs.bubbleY,
            showMedia = prefs.showMedia,
            showCalendar = prefs.showCalendar,
            columnTaken = chrome.columnTaken,
            hasFineLocation = loc.hasFineLocation,
        )
    }.combine(combine(liveCanBus.driving, carSignals.canSpeed,
        liveCanBus.reverseChanges) { _, _, _ -> drivingStateNow() }
        .distinctUntilChanged()) { state, driving ->
            state.copy(drivingState = driving)
        }.combine(detectGate.thermalTier) { state, tier ->
            state.copy(thermalTier = tier)
        }.stateIn(
        scope = viewModelScope,
        // Persistent automotive HOME launcher: keep UI state hot while backgrounded (e.g. during
        // >5 s Cam 360 turns or Settings) so returning to Home NEVER flashes blank HomeUiState().
        started = SharingStarted.Eagerly,
        initialValue = HomeUiState(),
    )

    private val notifSummaryFlow = combine(
        notificationRepo.notifications,
        notificationRepo.unreadCount,
        notificationRepo.autoClearStatusBar,
        notificationRepo.hasNotificationAccess,
    ) { items, unread, autoClear, hasAccess ->
        NotificationSnapshot(items, unread, autoClear, hasAccess)
    }

    /** Dedicated Activity Center StateFlow so 3s health / 1s REC / BLE TPMS updates never recompose HomeScreen. */
    internal val activityCenter: StateFlow<ActivityCenterUiState> = combine(
        _activityCenterOpen,
        notifSummaryFlow,
        screenToolsRepo.state,
        _health,
        tpmsRepo.state,
    ) { open, notif, tools, health, tpms ->
        ActivityCenterUiState(
            open = open,
            notifications = notif.items,
            unreadCount = notif.unreadCount,
            autoClearStatusBar = notif.autoClear,
            hasNotificationAccess = notif.hasAccess,
            screenTools = tools,
            health = health,
            tpms = tpms,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ActivityCenterUiState(),
    )

    /**
     * Driving strip snapshot sampled at ~3 Hz for hosts that must not collect 20 Hz [telemetry]
     * (the embedded right-pane header): distinct values only, so a steady speed emits nothing and
     * a changing one emits at most ~3 times per second.
     */
    @OptIn(FlowPreview::class)
    internal val drivingSample: StateFlow<DrivingStatusSnapshot> = combine(
        telemetry,
        uiState.map { it.speedLimit }.distinctUntilChanged(),
    ) { t, limit ->
        drivingStatusSnapshot(t, limit, SystemClock.elapsedRealtime())
    }
        .distinctUntilChanged()
        .sample(300L)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = drivingStatusSnapshot(telemetry.value, null, 0L),
        )

    init {
        carSignals.start()
        val alerts = VehicleAlertMonitor(context, appLog, liveCanBus)
        val tripActive = tripLog.start(context, viewModelScope, _health, tpmsRepo) { alerts.diskLow }
        viewModelScope.launch(Dispatchers.IO) {
            combine(healthPanelVisible, tripActive) { visible, driving -> visible || driving }
                .distinctUntilChanged()
                .collectLatest { needed ->
                    try {
                        while (needed && isActive) {
                            val snapshot = healthRepo.readSnapshot()
                            _health.value = snapshot
                            alerts.poll(snapshot, tpmsRepo.state.value.wheels, foreground)
                            delay(HEALTH_POLL_INTERVAL_MS)
                        }
                    } finally {
                        alerts.stop()
                    }
                }
        }
        carProbe?.start()
        refreshTiles()
        startClockTicker()
        observeSpeedSources()
        viewModelScope.launch {
            screenToolsRepo.toastMessages.collect { msg ->
                _events.emit(HomeEvent.Toast(msg))
            }
        }
        viewModelScope.launch {
            tpmsRepo.systemActions.collect { action ->
                when (action) {
                    TpmsSystemAction.REQUEST_ENABLE_BLUETOOTH -> _events.emit(HomeEvent.RequestEnableBluetooth)
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            loadIviCameraMapOnce(appLog, cameraPreviewBridge)
        }
        viewModelScope.launch {
            _weather.value = weatherRepo.cachedWeather()
            restartWeatherLoop()
        }
    }

    /**
     * Owns GPS fallback collection + [SpeedHold] in the ViewModel so [CarStatusPane] has zero
     * `produceState` / `LaunchedEffect` churn on every CAN speed update. GPS stays subscribed
     * while fine location is granted even when CAN is present: CAN frames drop intermittently,
     * and restarting GPS after each gap left the tile on a dash once the 10 s hold expired.
     */
    private fun observeSpeedSources() {
        viewModelScope.launch {
            _hasFineLocation.collect { fine ->
                    gpsJob?.cancel()
                    gpsJob = null
                    if (fine) {
                        gpsJob = viewModelScope.launch {
                            runtimeFactory.gpsSpeedFlow().collect { _gpsSpeed.value = it }
                        }
                    } else {
                        _gpsSpeed.value = null
                    }
                }
        }
        viewModelScope.launch {
            combine(
                rawVehicleFlow.map { it.canSpeed }.distinctUntilChanged(),
                _gpsSpeed,
            ) { canSpeed, gps -> canSpeed to gps }
                .collect { (canSpeed, gps) ->
                    val now = SystemClock.elapsedRealtime()
                    val held = speedHold.sample(canSpeed, gps, now)
                    _displaySpeed.value = held
                    speedExpiryJob?.cancel()
                    if (canSpeed == null && gps == null && held != null) {
                        speedExpiryJob = viewModelScope.launch {
                            delay(SPEED_HOLD_MS + 50L)
                            _displaySpeed.value = speedHold.display(SystemClock.elapsedRealtime())
                        }
                    }
                }
        }
    }

    fun onForegroundStart() {
        foreground = true
        media.start()
        address.start()
        notificationRepo.refreshAccessState()
        tpmsRepo.refreshAvailability()
        if (_activityCenterOpen.value) {
            healthPanelVisible.value = true
        }
    }

    fun onForegroundStop() {
        foreground = false
        media.stop()
        address.stop()
        healthPanelVisible.value = false
        tpmsRepo.stopScan()
    }

    fun openActivityCenter() {
        if (_activityCenterOpen.value) return
        _activityCenterOpen.value = true
        notificationRepo.refreshAccessState()
        notificationRepo.markAllRead()
        tpmsRepo.refreshAvailability()
        healthPanelVisible.value = true
    }

    fun dismissActivityCenter() {
        if (!_activityCenterOpen.value) return
        _activityCenterOpen.value = false
        healthPanelVisible.value = false
    }

    fun toggleNotificationAutoClear() {
        notificationRepo.setAutoClearStatusBar(!notificationRepo.autoClearStatusBar.value)
    }

    fun dismissNotification(key: String) {
        notificationRepo.dismiss(key)
    }

    fun clearAllNotifications() {
        notificationRepo.clearAll()
    }

    fun notificationPendingIntent(key: String): PendingIntent? =
        notificationRepo.pendingIntentFor(key)

    suspend fun loadNotificationIcon(packageName: String): ImageBitmap? =
        notificationRepo.loadAppIcon(packageName)

    fun toggleTpmsScan() {
        val current = tpmsRepo.state.value
        if (current.scanning) {
            tpmsRepo.stopScan()
            return
        }
        if (current.availability == TpmsAvailability.BLUETOOTH_ENABLING) return
        tpmsRepo.refreshAvailability()
        when (tpmsRepo.state.value.availability) {
            TpmsAvailability.NO_PERMISSION -> _events.tryEmit(HomeEvent.RequestTpmsPermission)
            TpmsAvailability.LOCATION_OFF -> _events.tryEmit(HomeEvent.OpenLocationSettings)
            TpmsAvailability.BLUETOOTH_OFF -> tpmsRepo.enableBluetoothAndScan()
            TpmsAvailability.BLUETOOTH_ENABLING -> Unit
            TpmsAvailability.READY, TpmsAvailability.SCANNER_UNAVAILABLE -> tpmsRepo.startBoundedScan()
            TpmsAvailability.UNSUPPORTED -> _events.tryEmit(HomeEvent.Toast("Thiết bị không hỗ trợ cảm biến BLE TPMS"))
        }
    }

    fun toggleTpmsDiagnostics() {
        tpmsRepo.setDiagnosticsEnabled(!tpmsRepo.state.value.diagnosticsEnabled)
    }

    fun markTpmsPhase(phase: com.magicpro97.za002launcher.activitycenter.TireTestPhase) {
        tpmsRepo.markTireTestPhase(phase)
    }

    fun enrollBthomeTire(mac: String, profile: com.magicpro97.za002launcher.activitycenter.PressureReference) {
        tpmsRepo.enrollBthomeTire(mac, profile)
    }

    fun enrollPassiveTire(mac: String, protocol: String) {
        tpmsRepo.enrollPassiveTire(mac, protocol)
    }

    fun toggleTpmsMonitoring() {
        tpmsRepo.setMonitoringEnabled(!tpmsRepo.state.value.monitoringEnabled)
    }

    fun onTpmsPermissionResult() {
        tpmsRepo.refreshAvailability()
        if (tpmsRepo.state.value.scanning) return
        when (tpmsRepo.state.value.availability) {
            TpmsAvailability.READY -> tpmsRepo.startBoundedScan()
            TpmsAvailability.BLUETOOTH_OFF -> tpmsRepo.enableBluetoothAndScan()
            TpmsAvailability.LOCATION_OFF -> _events.tryEmit(HomeEvent.OpenLocationSettings)
            else -> Unit
        }
    }

    fun onBluetoothEnableResult(enabled: Boolean) {
        tpmsRepo.refreshAvailability()
        if (enabled &&
            tpmsRepo.state.value.availability == TpmsAvailability.READY &&
            !tpmsRepo.state.value.scanning
        ) {
            tpmsRepo.startBoundedScan()
        }
    }

    fun selectTpmsUnit(unit: TpmsPressureUnit) {
        tpmsRepo.setUnit(unit)
    }

    fun bindTpmsSensor(position: WheelPosition, sensorId: String) {
        if (tpmsRepo.bindSensor(position, sensorId)) {
            _events.tryEmit(HomeEvent.Toast("Đã gán cảm biến $sensorId cho bánh ${position.code}"))
        } else {
            _events.tryEmit(HomeEvent.Toast("Mã cảm biến không hợp lệ"))
        }
    }

    fun unbindTpmsWheel(position: WheelPosition) {
        tpmsRepo.unbindWheel(position)
    }

    fun swapTpmsWheels(a: WheelPosition, b: WheelPosition) {
        tpmsRepo.swapWheels(a, b)
        _events.tryEmit(HomeEvent.Toast("Đã đổi vị trí bánh ${a.code} ↔ ${b.code}"))
    }

    fun onLocationPermissionsChanged(coarse: Boolean, fine: Boolean) {
        val coarseNewlyGranted = coarse && !_hasCoarseLocation.value
        _hasCoarseLocation.value = coarse
        _hasFineLocation.value = fine
        tpmsRepo.refreshAvailability()
        if (coarse || fine) {
            address.start()
        }
        if (coarseNewlyGranted) {
            restartWeatherLoop()
        }
    }

    fun onColumnTakenChanged(taken: Boolean) {
        _columnTaken.value = taken
    }

    fun selectTargetPane(mode: PaneLaunchMode) {
        targetPaneTouched = true
        _targetPane.value = mode
        viewModelScope.launch { carPrefs.setTargetPane(mode) }
    }

    fun resolveFloatingSlot(fallbackSlot: PaneSlot = PaneSlot.LEFT): PaneSlot =
        resolveFloatingLaunchSlot(
            activeSlot = if (paneUp) activePaneSlot else null,
            targetMode = _targetPane.value,
            fallbackSlot = fallbackSlot,
        )

    fun onDefaultHomeChanged(defaultHome: Boolean) {
        _isDefaultHome.value = defaultHome
    }

    fun onActivePaneChanged(slot: PaneSlot?, component: ComponentName?, persist: Boolean = true) {
        val extraFullscreen = prefsFlow.value.quickApps.extraFullscreenPackages()
        val blockedFromPane = component != null && isAutoRestoreBlockedPackage(component.packageName, extraFullscreen)
        val effectiveSlot = if (blockedFromPane) null else slot
        val effectiveComponent = if (blockedFromPane) null else component
        val current = FloatingPaneState(
            activeSlot = activePaneSlot,
            activePackage = activePaneComponent?.packageName,
            columnTaken = _columnTaken.value,
            targetMode = _targetPane.value,
        )
        val next = if (effectiveSlot != null && effectiveComponent != null) {
            current.afterFloatingLaunch(effectiveSlot, effectiveComponent.packageName)
        } else {
            current.afterFullScreenTransition()
        }
        activePaneSlot = next.activeSlot
        activePaneComponent = if (next.isActive) effectiveComponent else null
        paneUp = next.isActive
        launcherWindow.panePackage = activePaneComponent?.packageName
        _columnTaken.value = next.columnTaken
        if (_targetPane.value != next.targetMode) {
            targetPaneTouched = true
            _targetPane.value = next.targetMode
        }
        if (effectiveSlot == PaneSlot.LEFT && effectiveComponent != null) {
            leftPaneComponent = effectiveComponent
            if (rightPaneComponent == effectiveComponent) rightPaneComponent = null
        } else if (effectiveSlot == PaneSlot.RIGHT && effectiveComponent != null) {
            rightPaneComponent = effectiveComponent
            if (leftPaneComponent == effectiveComponent) leftPaneComponent = null
        }
        _activePane.value = next.activeSlot to next.activePackage
        if (persist) {
            viewModelScope.launch {
                carPrefs.setActivePane(
                    slot = next.activeSlot,
                    flattenedComponent = if (next.isActive) effectiveComponent?.flattenToString() else null,
                    syncedTargetPane = if (next.isActive) next.targetMode else null,
                )
            }
        }
    }

    fun refreshTiles() {
        viewModelScope.launch {
            _tiles.value = appGrid.loadTiles()
        }
    }

    fun controlMedia(keyCode: Int): Boolean = media.control(keyCode)

    fun toggleMedia() {
        val next = !prefsFlow.value.showMedia
        viewModelScope.launch { carPrefs.setShowMedia(next) }
    }

    fun toggleCalendar() {
        val next = !prefsFlow.value.showCalendar
        viewModelScope.launch { carPrefs.setShowCalendar(next) }
    }

    fun selectModel(id: String) {
        editWhileParked { carPrefs.setCarModel(id) }
    }

    fun selectColor(id: String) {
        editWhileParked { carPrefs.setCarColor(id) }
    }

    fun savePlate(text: String) {
        editWhileParked { carPrefs.setPlate(text) }
    }

    fun toggleBubble() {
        val next = !prefsFlow.value.showBubble
        viewModelScope.launch { carPrefs.setShowBubble(next) }
    }

    fun setAdasEnabled(enabled: Boolean) {
        detectGate.enabled = enabled
        viewModelScope.launch { carPrefs.setAdasEnabled(enabled) }
    }

    fun setAdasViewMode(mode: AdasViewMode) {
        viewModelScope.launch { carPrefs.setAdasViewMode(mode) }
    }

    fun toggleAdasAudio() {
        val next = !prefsFlow.value.adasAudioAlert
        viewModelScope.launch { carPrefs.setAdasAudioAlert(next) }
    }

    fun setAdasCameraFeedMode(mode: CameraFeedMode) {
        editWhileParked { carPrefs.setAdasCameraFeedMode(mode) }
    }

    fun setBodyLine(angle: CameraViewAngle, line: BodyLine?) {
        editWhileParked { carPrefs.setBodyLine(angle, line) }
    }

    fun setQuadTileInset(quadrant: CameraQuadrant, inset: QuadTileInset) {
        editWhileParked { carPrefs.setQuadTileInset(quadrant, inset) }
    }

    fun updateQuadTileCalibration(angle: CameraViewAngle, update: (QuadTileCalibration) -> QuadTileCalibration) {
        editWhileParked { carPrefs.updateQuadTileCalibration(angle, update) }
    }

    fun resetQuadTileCalibrations() {
        editWhileParked { carPrefs.resetQuadTileCalibrations() }
    }

    fun setCameraSlot(
        angle: CameraViewAngle,
        quadrant: Int,
        rotationDeg: Int,
        flipX: Boolean? = null,
        flipY: Boolean? = null,
    ) {
        editWhileParked { carPrefs.setCameraSlot(angle, quadrant, rotationDeg, flipX, flipY) }
    }

    fun swapCameraSlots(a: CameraViewAngle, b: CameraViewAngle) {
        editWhileParked { carPrefs.swapCameraSlots(a, b) }
    }

    fun setQuadAngleQuadrant(angle: CameraViewAngle, position: CameraQuadrant) {
        if (angle == CameraViewAngle.ALL_4) return
        val targetAngle = cameraPreviewBridge.quadConfig.cameraMap.angleOf(position.index)
        if (targetAngle == angle) return
        swapCameraSlots(angle, targetAngle)
    }

    fun cycleQuadAngleRotation(angle: CameraViewAngle) = rotateCamera(angle, 90)
    fun cycleQuadAngleRotationCCW(angle: CameraViewAngle) = rotateCamera(angle, -90)

    fun rotateCamera(angle: CameraViewAngle, deltaDeg: Int) {
        if (angle == CameraViewAngle.ALL_4) return
        editWhileParked { carPrefs.rotateCamera(angle, deltaDeg) }
    }

    fun setRearCameraTrim(trim: com.magicpro97.za002launcher.detect.RearCameraTrim) {
        editWhileParked { carPrefs.setRearCameraTrim(trim) }
    }

    fun toggleCameraFlipX(angle: CameraViewAngle) {
        if (angle == CameraViewAngle.ALL_4) return
        editWhileParked { carPrefs.toggleCameraFlipX(angle) }
    }

    fun toggleCameraFlipY(angle: CameraViewAngle) {
        if (angle == CameraViewAngle.ALL_4) return
        editWhileParked { carPrefs.toggleCameraFlipY(angle) }
    }

    fun resetQuadCameraOrder() {
        editWhileParked { carPrefs.resetCameraMap() }
    }

    fun resetTurnCameraSlots() {
        editWhileParked { carPrefs.resetCameraMap(sidesOnly = true) }
    }

    fun setAdasCameraAngle(angle: CameraViewAngle) {
        viewModelScope.launch { carPrefs.setAdasCameraAngle(angle) }
    }

    fun toggleAdasSurround() {
        val next = !prefsFlow.value.adasSurroundEnabled
        viewModelScope.launch { carPrefs.setAdasSurroundEnabled(next) }
    }

    fun toggleTurnSignalCam() {
        val next = !prefsFlow.value.turnSignalCamEnabled
        viewModelScope.launch { carPrefs.setTurnSignalCamEnabled(next) }
    }

    internal fun confirmTurnCameraLayout(trial: TurnCameraTrial) {
        if (drivingStateNow() != DrivingState.PARKED) return
        if (!liveCanBus.isParkedForTurnCamera()) return
        viewModelScope.launch {
            carPrefs.confirmTurnCameraLayout(trial.dvrLayout) {
                liveCanBus.isParkedForTurnCamera() && !cameraPreviewBridge.fullScreen360Open &&
                    cameraPreviewBridge.turnCameraTrial.value === trial
            }
        }
    }

    fun toggleReplaceStock360() {
        val next = !prefsFlow.value.replaceStock360Enabled
        viewModelScope.launch { carPrefs.setReplaceStock360Enabled(next) }
    }

    fun toggleAutoOpen360OnHazard() {
        val next = !prefsFlow.value.autoOpen360OnHazard
        viewModelScope.launch { carPrefs.setAutoOpen360OnHazard(next) }
    }

    fun toggleAutoOpen360OnReverse() {
        val next = !prefsFlow.value.autoOpen360OnReverse
        viewModelScope.launch { carPrefs.setAutoOpen360OnReverse(next) }
    }

    fun toggleReturnHomeAfterBoot() {
        val next = !prefsFlow.value.returnHomeAfterBootEnabled
        bootHomeGuard.setEnabled(next)
        viewModelScope.launch { carPrefs.setReturnHomeAfterBootEnabled(next) }
    }

    fun onStartupNavigatorChanged(enabled: Boolean) {
        if (_overlayFallback.value.startupNavigatorEnabled != enabled) {
            _overlayFallback.value = _overlayFallback.value.copy(startupNavigatorEnabled = enabled)
        }
    }

    fun setQuickSlotPackage(slot: QuickLaunchSlot, packageName: String?) {
        viewModelScope.launch { carPrefs.setQuickSlotPackage(slot, packageName) }
    }

    fun toggleQuickSlotFullscreen(slot: QuickLaunchSlot) {
        val next = !prefsFlow.value.quickApps.isFullscreen(slot)
        viewModelScope.launch { carPrefs.setQuickSlotFullscreen(slot, next) }
    }

    fun resetQuickApps() {
        viewModelScope.launch {
            carPrefs.resetQuickApps()
            _events.emit(HomeEvent.Toast("Đã khôi phục phím tắt mặc định"))
        }
    }

    fun onOverlayPermissionChanged(canDraw: Boolean) {
        if (_overlayFallback.value.canDrawOverlays != canDraw) {
            _overlayFallback.value = _overlayFallback.value.copy(canDrawOverlays = canDraw)
        }
    }

    fun setFallbackOverlayState(
        sideOverlay: SideCamOverlay,
        full360Open: Boolean,
        full360Angle: CameraViewAngle,
    ) {
        val cur = _overlayFallback.value
        if (cur.sideOverlay == sideOverlay && cur.full360Open == full360Open && cur.full360Angle == full360Angle) {
            return
        }
        _overlayFallback.value = cur.copy(
            sideOverlay = sideOverlay,
            full360Open = full360Open,
            full360Angle = full360Angle,
        )
    }

    fun reconnectUsbCan(forcePermissionPrompt: Boolean) {
        carSignals.reconnectUsbCan(forcePermissionPrompt)
        if (forcePermissionPrompt) {
            _events.tryEmit(HomeEvent.Toast("Đang quét & kết nối lại USB CAN…"))
        }
    }

    fun moveBubble(x: Float, y: Float) {
        viewModelScope.launch { carPrefs.setBubblePosition(x, y) }
    }

    fun importModel(uri: Uri) {
        editWhileParked {
            carPrefs.importModel(uri)
                .onSuccess { model -> _events.emit(HomeEvent.Toast("Đã nhập ${model.name}")) }
                .onFailure { err -> _events.emit(HomeEvent.Toast(err.message ?: "Không đọc được ảnh")) }
        }
    }

    fun deleteImportedModel(model: ImportedModel) {
        editWhileParked { carPrefs.deleteImportedModel(model) }
    }

    suspend fun decodeModelBitmap(file: File): Bitmap? = carPrefs.decodeModelBitmap(file)

    /**
     * Restores persisted pane preferences and, when [freeformAvailable] (default HOME), re-opens
     * the last active floating pane after ~500 ms with a 15 s crash-loop guard and package check.
     */
    fun restorePaneApp(freeformAvailable: Boolean) {
        if (paneRestoreAttempted) return
        paneRestoreAttempted = true
        viewModelScope.launch {
            val saved = carPrefs.getPersistedPane()
            val extraFullscreen = prefsFlow.value.quickApps.extraFullscreenPackages()
            if (!targetPaneTouched) {
                _targetPane.value = resolveRestoredTargetPane(
                    savedTarget = saved.targetPane,
                    savedActiveSlot = saved.activeSlot,
                    savedActiveApp = saved.activeApp,
                )
            }
            saved.leftApp
                ?.let(ComponentName::unflattenFromString)
                ?.takeUnless { isAutoRestoreBlockedPackage(it.packageName, extraFullscreen) }
                ?.let { leftPaneComponent = it }
            saved.rightApp
                ?.let(ComponentName::unflattenFromString)
                ?.takeUnless { isAutoRestoreBlockedPackage(it.packageName, extraFullscreen) }
                ?.let { rightPaneComponent = it }
            if (!freeformAvailable || paneUp) return@launch
            val flattened = saved.activeApp ?: return@launch
            val component = ComponentName.unflattenFromString(flattened) ?: return@launch
            if (isAutoRestoreBlockedPackage(component.packageName, extraFullscreen)) {
                appLog.writeProbe("restore pane skipped reason=always-fullscreen pkg=${component.packageName}")
                carPrefs.setActivePane(null, null)
                return@launch
            }
            val slot = saved.activeSlot ?: PaneSlot.RIGHT
            if (!appGrid.isLaunchable(component.packageName)) {
                appLog.writeProbe("restore pane skipped reason=uninstalled pkg=${component.packageName}")
                carPrefs.setActivePane(null, null)
                return@launch
            }
            val nowMs = System.currentTimeMillis()
            if (!shouldAttemptPaneRestore(saved.lastRestoreAttemptMs, saved.lastRestoreSuccessMs, nowMs)) {
                appLog.writeProbe("restore pane skipped reason=crash-loop-guard pkg=${component.packageName}")
                carPrefs.setActivePane(null, null)
                return@launch
            }
            delay(PANE_RESTORE_DELAY_MS)
            if (paneUp) return@launch
            _pendingPaneRestore.value = component to slot
        }
    }

    internal fun takePendingPaneRestore(): Pair<ComponentName, PaneSlot>? {
        val request = _pendingPaneRestore.getAndUpdate { null } ?: return null
        if (paneUp) return null
        viewModelScope.launch {
            carPrefs.recordPaneRestoreAttempt(System.currentTimeMillis())
            appLog.writeProbe("restore pane launching pkg=${request.first.packageName} slot=${request.second}")
            delay(PANE_RESTORE_CONFIRM_MS)
            carPrefs.recordPaneRestoreSuccess(System.currentTimeMillis())
        }
        return request
    }

    fun open360() {
        _events.tryEmit(HomeEvent.Open360FullScreen)
    }

    /**
     * Minute-aligned clock ticker: wakes at the next minute boundary (~60× fewer wakeups than a
     * 1 s loop) and caches [MonthCard] + lunar labels once per day.
     */
    private fun startClockTicker() {
        viewModelScope.launch {
            while (isActive) {
                _clock.value = currentClock(cachedMonth = _clock.value.month)
                val remainder = System.currentTimeMillis() % 60_000L
                val sleepMs = (60_000L - remainder + 50L).coerceIn(1_000L, 60_050L)
                delay(sleepMs)
            }
        }
    }

    private var weatherBootstrapped = false

    private fun restartWeatherLoop() {
        if (weatherJob?.isActive == true) return
        weatherJob = viewModelScope.launch {
            var next = 0L
            var failures = 0
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val moving = address.recentlyMoving(now) || drivingStateNow() == DrivingState.MOVING
                if (now >= next && ((!weatherBootstrapped && _weather.value == null) || moving)) {
                    weatherBootstrapped = true
                    val out = weatherRepo.fetchWeather(appLog::writeProbe)
                    _weather.value = out.weather ?: when {
                        out.restart -> RESTART_CARD
                        out.offline -> OFFLINE_CARD
                        else -> _weather.value
                    }
                    failures = if (out.weather != null) 0 else (failures + 1).coerceAtMost(6)
                    val interval = if (failures == 0) 30_000L else (20_000L shl (failures - 1)).coerceAtMost(300_000L)
                    next = SystemClock.elapsedRealtime() + interval
                }
                delay(5_000L)
            }
        }
    }

    override fun onCleared() {
        tpmsRepo.stopScan() // process singleton: close() is final and would leave the next Home without TPMS
        gpsJob?.cancel()
        speedExpiryJob?.cancel()
        address.close()
        media.close()
        carProbe?.stop()
        carSignals.stop()
        super.onCleared()
    }

    private data class ChromeSnapshot(
        val columnTaken: Boolean,
        val adasActive: Boolean,
        val targetPane: PaneLaunchMode,
        val isDefaultHome: Boolean,
        val activePaneSlot: PaneSlot?,
        val activePanePackage: String?,
    )

    private data class LocationSnapshot(
        val address: String?,
        val speedLimit: Int?,
        val weather: Weather?,
        val tiles: List<AppEntry>,
        val hasFineLocation: Boolean,
    )

    private data class NotificationSnapshot(
        val items: List<ActivityNotification>,
        val unreadCount: Int,
        val autoClear: Boolean,
        val hasAccess: Boolean,
    )

    private data class OverlayFallbackSnapshot(
        val canDrawOverlays: Boolean = true,
        val sideOverlay: SideCamOverlay = SideCamOverlay.NONE,
        val full360Open: Boolean = false,
        val full360Angle: CameraViewAngle = CameraViewAngle.FRONT,
        val startupNavigatorEnabled: Boolean = false,
    )

    /** Emulator-only stand-in for the CAN bus, compiled in with `-PfakeSignals=true`. */
    private object FakeSignals {
        val climate = ClimateState(acOn = true, fanLevel = 3, airFlow = 2, leftTemp = "22", rightTemp = "24")
        const val battery = 73
        const val rangeKm = 171
        const val speed = BuildConfig.FAKE_SPEED
        const val gear = "D"
        const val address = "495 Nguyễn Khang, Phường Quan Hoa, Quận Cầu Giấy, Thành Phố Hà Nội"
        const val speedLimit = 47
        val signs = listOf(
            CarSign(art = R.drawable.p130, label = "biển cấm dừng"),
            CarSign(art = R.drawable.i407a, label = "biển đường một chiều"),
        )
    }

    private companion object {
        const val PANE_RESTORE_DELAY_MS = 500L
        const val PANE_RESTORE_CONFIRM_MS = 3_000L
    }
}

/** What the car says without the USB bus. */
internal data class VehicleFallback(
    val climate: Reading<ClimateState>,
    val battery: Reading<Int>,
    val canSpeed: Int?,
    val gear: String?,
    val parking: Reading<Boolean>,
)

/**
 * Pure telemetry merger combining AutoCan/Settings/MCU fallback [base] with a live VF3 USB-CAN
 * [usb] frame. When [usb] is `null` (USB detached or stale), cleanly yields back to [base] so
 * Settings.System gear/battery and GPS speed fallback resume immediately.
 */
internal fun mergeVehicleWithUsb(
    base: VehicleFallback,
    usb: Vf3CanFrame?,
    note: (String, Reading<*>) -> Unit = { _, _ -> },
): TelemetryState {
    val battery = usbOr(usb?.batteryPercent, base.battery).also { note("battery", it) }.value
    val parking = usbOr(usb?.parkingBrake, base.parking).also { note("parking", it) }.value
    val fallbackClimate = base.climate.value ?: ClimateState()
    if (usb == null) {
        note("climate", base.climate)
        return TelemetryState(climate = fallbackClimate, battery = battery, canSpeed = base.canSpeed, gear = base.gear, parkingOn = parking)
    }
    // USB CAN is the authoritative climate source on VF3: when the blower is switched OFF
    // (`usb.fanLevel == null`), do NOT resurrect a stale `base.climate.fanLevel` via mergeWith().
    val liveClimate = ClimateState(
        acOn = usb.acOn,
        leftTemp = fallbackClimate.leftTemp,
        rightTemp = fallbackClimate.rightTemp,
        fanLevel = usb.fanLevel,
        airFlow = usb.climateFlow,
    )
    note("climate", Reading(liveClimate, Source.USB))
    return TelemetryState(
        climate = liveClimate,
        battery = battery,
        rangeKm = usb.rangeKm,
        canSpeed = usb.speedKmh,
        gear = usb.gear ?: base.gear,
        parkingOn = parking,
        doorMask = usb.doorMask,
        doorOpen = usb.doorOpen,
        trunkOpen = usb.trunkOpen,
        seatbeltWarn = usb.seatbeltWarn,
        turnLeft = usb.turnLeft,
        turnRight = usb.turnRight,
        hazard = usb.hazard,
        highBeam = usb.highBeam,
        lowBeam = usb.lowBeam,
        fogLight = usb.fogLight,
        readyOn = usb.ready,
        ecoOn = usb.eco,
        usbCanLive = true,
    )
}
