package com.magicpro97.za002launcher.ui

import android.content.ComponentName
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.CarSign
import com.magicpro97.za002launcher.ClimateState
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.carColor
import com.magicpro97.za002launcher.carDrawable
import com.magicpro97.za002launcher.carModel
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.CarPreferences
import com.magicpro97.za002launcher.data.OFFLINE_CARD
import com.magicpro97.za002launcher.data.RESTART_CARD
import com.magicpro97.za002launcher.data.Weather
import com.magicpro97.za002launcher.di.AppContainer
import com.magicpro97.za002launcher.ImportedModel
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * State holder for the launcher home screen (Google Guide to App Architecture).
 * Owns vehicle signal bindings, preferences, weather refresh loop, and tile loading so they
 * survive configuration changes and stay decoupled from Activity lifecycle churn.
 */
internal class HomeViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val appLog = container.appLog
    private val carPrefs = container.carPrefsRepository
    private val weatherRepo = container.weatherRepository
    private val appGrid = container.appGridRepository

    private val _events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HomeEvent> = _events.asSharedFlow()

    private val carSignals = container.createCarSignals()
    private val carProbe = container.createCarProbe(carSignals)
    private val media = container.createMediaWatcher()
    private val address = container.createAddressProvider { msg ->
        _events.tryEmit(HomeEvent.Toast(msg))
    }

    private val _weather = MutableStateFlow<Weather?>(null)
    private val _tiles = MutableStateFlow<List<AppEntry>>(emptyList())
    private val _columnTaken = MutableStateFlow(false)
    private val _hasFineLocation = MutableStateFlow(false)
    private val _hasCoarseLocation = MutableStateFlow(false)
    private val _clock = MutableStateFlow(currentClock())
    val clock: StateFlow<ClockNow> = _clock.asStateFlow()

    private var weatherJob: Job? = null

    private val prefsFlow: StateFlow<CarPreferences> = carPrefs.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = CarPreferences(),
    )

    private val vehicleFlow = combine(
        carSignals.climate,
        carSignals.battery,
        carSignals.canSpeed,
        carSignals.gear,
        media.now,
    ) { climate, battery, canSpeed, gear, mediaNow ->
        VehicleSnapshot(climate, battery, canSpeed, gear, mediaNow)
    }

    private val locationFlow = combine(
        address.address,
        address.speedLimit,
        _weather,
        _tiles,
        _hasFineLocation,
    ) { addr, limit, weather, tiles, fine ->
        LocationSnapshot(addr, limit, weather, tiles, fine)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        prefsFlow,
        vehicleFlow,
        locationFlow,
        _columnTaken,
    ) { prefs, vehicle, loc, columnTaken ->
        val fake = BuildConfig.FAKE_SIGNALS
        val selectedImported = prefs.importedModels.firstOrNull { it.id == prefs.carModelId }
        val baseModel = carModel(prefs.carModelId)
        val paint = carColor(prefs.carColorId)
        HomeUiState(
            weather = loc.weather,
            tiles = loc.tiles,
            climate = if (fake) FakeSignals.climate else vehicle.climate,
            battery = if (fake) FakeSignals.battery else vehicle.battery,
            canSpeed = if (fake) FakeSignals.speed else vehicle.canSpeed,
            gear = if (fake) FakeSignals.gear else vehicle.gear,
            mediaNow = vehicle.mediaNow,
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
            columnTaken = columnTaken,
            hasFineLocation = loc.hasFineLocation,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    init {
        carSignals.start()
        carProbe.start()
        refreshTiles()
        startClockTicker()
        viewModelScope.launch {
            _weather.value = weatherRepo.cachedWeather()
            restartWeatherLoop()
        }
    }

    fun onForegroundStart() {
        media.start()
        address.start()
    }

    fun onForegroundStop() {
        media.stop()
        address.stop()
    }

    fun onLocationPermissionsChanged(coarse: Boolean, fine: Boolean) {
        val coarseNewlyGranted = coarse && !_hasCoarseLocation.value
        _hasCoarseLocation.value = coarse
        _hasFineLocation.value = fine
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
        viewModelScope.launch { carPrefs.setCarModel(id) }
    }

    fun selectColor(id: String) {
        viewModelScope.launch { carPrefs.setCarColor(id) }
    }

    fun savePlate(text: String) {
        viewModelScope.launch { carPrefs.setPlate(text) }
    }

    fun toggleBubble() {
        val next = !prefsFlow.value.showBubble
        viewModelScope.launch { carPrefs.setShowBubble(next) }
    }

    fun moveBubble(x: Float, y: Float) {
        viewModelScope.launch { carPrefs.setBubblePosition(x, y) }
    }

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            carPrefs.importModel(uri)
                .onSuccess { model -> _events.emit(HomeEvent.Toast("Đã nhập ${model.name}")) }
                .onFailure { err -> _events.emit(HomeEvent.Toast(err.message ?: "Không đọc được ảnh")) }
        }
    }

    fun deleteImportedModel(model: ImportedModel) {
        viewModelScope.launch { carPrefs.deleteImportedModel(model) }
    }

    suspend fun decodeModelBitmap(file: File): Bitmap? = carPrefs.decodeModelBitmap(file)

    fun rememberPaneApp(component: ComponentName) {
        viewModelScope.launch { carPrefs.setPaneApp(component.flattenToString()) }
    }

    fun restorePaneApp(freeformAvailable: Boolean) {
        if (!freeformAvailable) return
        viewModelScope.launch {
            val flattened = carPrefs.getPaneApp() ?: return@launch
            val component = ComponentName.unflattenFromString(flattened) ?: return@launch
            if (!appGrid.isLaunchable(component.packageName)) {
                carPrefs.setPaneApp(null)
                return@launch
            }
            _events.emit(HomeEvent.LaunchPane(component, "widget"))
        }
    }

    fun open360() {
        val component = appGrid.find360Component()
        if (component == null) {
            viewModelScope.launch {
                carPrefs.setShowBubble(false)
                _events.emit(HomeEvent.Toast("Chưa cài camera 360"))
            }
            return
        }
        _events.tryEmit(HomeEvent.LaunchPane(component, "rail"))
    }

    private fun startClockTicker() {
        viewModelScope.launch {
            while (isActive) {
                _clock.value = currentClock()
                delay(1_000L)
            }
        }
    }

    private fun restartWeatherLoop() {
        weatherJob?.cancel()
        weatherJob = viewModelScope.launch {
            while (isActive) {
                val out = weatherRepo.fetchWeather(appLog::writeProbe)
                _weather.value = out.weather ?: when {
                    out.restart -> RESTART_CARD
                    out.offline -> OFFLINE_CARD
                    else -> _weather.value
                }
                delay(
                    when {
                        out.restart -> REFRESH_MS
                        out.offline -> REFRESH_MS
                        out.weather == null -> RETRY_MS
                        else -> REFRESH_MS
                    },
                )
            }
        }
    }

    override fun onCleared() {
        address.close()
        media.stop()
        carProbe.stop()
        carSignals.stop()
        super.onCleared()
    }

    private data class VehicleSnapshot(
        val climate: ClimateState,
        val battery: Int?,
        val canSpeed: Int?,
        val gear: String?,
        val mediaNow: com.magicpro97.za002launcher.NowPlaying,
    )

    private data class LocationSnapshot(
        val address: String?,
        val speedLimit: Int?,
        val weather: Weather?,
        val tiles: List<AppEntry>,
        val hasFineLocation: Boolean,
    )

    /** Emulator-only stand-in for the CAN bus, compiled in with `-PfakeSignals=true`. */
    private object FakeSignals {
        val climate = ClimateState(acOn = true, fanLevel = 3, airFlow = 2, leftTemp = "22", rightTemp = "24")
        const val battery = 73
        const val speed = BuildConfig.FAKE_SPEED
        const val gear = "D"
        const val address = "495 Nguyễn Khang, Phường Quan Hoa, Quận Cầu Giấy, Thành Phố Hà Nội"
        const val speedLimit = 47
        val signs = listOf(
            CarSign(art = R.drawable.p130, label = "biển cấm dừng"),
            CarSign(art = R.drawable.i407a, label = "biển đường một chiều"),
        )
    }

    companion object {
        private const val REFRESH_MS = 15 * 60 * 1000L
        private const val RETRY_MS = 20 * 1000L

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(HomeViewModel::class.java)) {
                        "Unknown ViewModel class: ${modelClass.name}"
                    }
                    return HomeViewModel(container) as T
                }
            }
    }
}
