package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.HomeEditPermit
import com.magicpro97.za002launcher.domain.HomeEditFocus

import com.magicpro97.za002launcher.domain.CAR_MODELS
import com.magicpro97.za002launcher.domain.CarColor
import com.magicpro97.za002launcher.domain.CarModel
import com.magicpro97.za002launcher.domain.CarSign
import com.magicpro97.za002launcher.domain.DEFAULT_PLATE
import android.content.ComponentName
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.magicpro97.za002launcher.domain.Home
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.carmodel.ImportedModel
import com.magicpro97.za002launcher.NowPlaying
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.quickapps.QuickAppsConfig
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import com.magicpro97.za002launcher.UsbCanStatus
import com.magicpro97.za002launcher.data.NightMode
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.DEFAULT_BUBBLE_X
import com.magicpro97.za002launcher.data.DEFAULT_BUBBLE_Y
import com.magicpro97.za002launcher.data.Weather
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.detect.TurnCameraTrial
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.lunarLabel
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One month of the calendar card: title, Sunday-first cells (nulls lead in), precomputed lunar labels, and today. */
@Immutable
data class MonthCard(
    val title: String,
    val cells: List<LocalDate?>,
    val today: LocalDate,
    val lunarLabels: List<String> = cells.map { it?.lunarLabel().orEmpty() },
)

/**
 * Clock & date snapshot. Because it is a `data class` emitted on a separate `StateFlow`, Compose
 * only recomposes the time/date widgets when the minute actually ticks (not every second across
 * the whole screen).
 */
@Immutable
data class ClockNow(
    val time: String,
    val status: String,
    val month: MonthCard,
    val hour: Int,
)

/**
 * High-frequency vehicle CAN / GPS telemetry decoupled from [HomeUiState] so CAN bus ticks only
 * recompose the cluster widgets in [CarStatusPane] and never recompose rails, app grid, or widgets.
 */
@Immutable
data class TelemetryState(
    val climate: ClimateState = ClimateState(),
    val battery: Int? = null,
    val rangeKm: Int? = null,
    val canSpeed: Int? = null,
    val displaySpeed: Int? = null,
    val gear: String? = null,
    val parkingOn: Boolean? = null,
    val doorMask: Int = 0,
    val doorOpen: Boolean = false,
    val trunkOpen: Boolean = false,
    val seatbeltWarn: Boolean = false,
    val turnLeft: Boolean = false,
    val turnRight: Boolean = false,
    val hazard: Boolean = false,
    val highBeam: Boolean = false,
    val lowBeam: Boolean = false,
    val fogLight: Boolean = false,
    val readyOn: Boolean = false,
    val ecoOn: Boolean = false,
    val usbCanLive: Boolean = false,
    val usbCanStatus: UsbCanStatus = UsbCanStatus(),
)

/** Fixed rail entries; LAUNCHER_SETTINGS..SOUND sit on the left, GRID..VOLUME on the right. */
internal enum class Rail(val label: String) {
    LAUNCHER_SETTINGS("Cài đặt launcher"),
    VOICE("Trợ lý giọng nói"),
    MAP("Bản đồ"),
    YOUTUBE("YouTube"),
    CHROME("Chrome"),
    SOUND("Âm thanh"),
    GRID("Ứng dụng"),
    SWAP_PANE("Đổi khung trái/phải"),
    EXPAND_PANE("Phóng to toàn màn hình"),
    CLOSE_PANE("Đóng khung nổi"),
    RADIO("Radio"),
    VOLUME_UP("Tăng âm lượng"),
    VOLUME_DOWN("Giảm âm lượng"),
}

/**
 * Slow-changing immutable UI state for the launcher home screen (prefs, app grid, media, weather,
 * address/signs, pane chrome). Fast CAN/GPS telemetry lives separately in [TelemetryState].
 */
@Immutable
data class HomeUiState(
    val thermalTier: com.magicpro97.za002launcher.thermal.ThermalTier = com.magicpro97.za002launcher.thermal.ThermalTier.NORMAL,
    val drivingState: com.magicpro97.za002launcher.domain.DrivingState = com.magicpro97.za002launcher.domain.DrivingState.IDLING,
    val rearTrim: com.magicpro97.za002launcher.domain.camera.RearCameraTrim = com.magicpro97.za002launcher.domain.camera.RearCameraTrim.ZERO,
    val nightMode: NightMode = NightMode.AUTO,
    val weather: Weather? = null,
    val tiles: List<AppEntry> = emptyList(),
    val adasActive: Boolean = false,
    val adasEnabled: Boolean = false,
    val adasViewMode: AdasViewMode = AdasViewMode.AR,
    val adasAudioAlert: Boolean = true,
    val leadReminder: Boolean = true,
    val adasCameraFeedMode: CameraFeedMode = CameraFeedMode.QUAD_2X2,
    val cameraMap: CameraMap = CameraMap.DEFAULT,
    val quadTileInsets: Map<CameraQuadrant, QuadTileInset> = emptyMap(),
    val quadTileCalibrations: Map<CameraViewAngle, QuadTileCalibration> = QuadTileCalibration.defaults,
    val adasCameraAngle: CameraViewAngle = CameraViewAngle.FRONT,
    val adasSurroundEnabled: Boolean = true,
    val turnSignalCamEnabled: Boolean = true,
    val turnCameraDvrLayout: Boolean = false,
    val replaceStock360Enabled: Boolean = true,
    val autoOpen360OnHazard: Boolean = true,
    val autoOpen360OnReverse: Boolean = true,
    val returnHomeAfterBootEnabled: Boolean = true,
    val startupNavigatorEnabled: Boolean = false,
    val quickApps: QuickAppsConfig = QuickAppsConfig(),
    val canDrawOverlays: Boolean = true,
    val fallbackSideOverlay: SideCamOverlay = SideCamOverlay.NONE,
    val fallbackFull360Open: Boolean = false,
    val fallbackFull360Angle: CameraViewAngle = CameraViewAngle.FRONT,
    val isDefaultHome: Boolean = true,
    val targetPane: PaneLaunchMode = PaneLaunchMode.LEFT,
    val activePaneSlot: PaneSlot? = null,
    val activePanePackage: String? = null,
    val activePaneLabel: String? = null,
    val mediaNow: NowPlaying = NowPlaying(),
    val address: String? = null,
    val speedLimit: Int? = null,
    val signs: List<CarSign> = emptyList(),
    val carModel: CarModel = CAR_MODELS.first(),
    val carColor: CarColor = CarColor.YELLOW,
    val modelPhoto: Int? = CAR_MODELS.first().photo,
    val importedModel: ImportedModel? = null,
    val importedFile: File? = null,
    val selectedModelId: String = CAR_MODELS.first().id,
    val importedModels: List<ImportedModel> = emptyList(),
    val plate: String = DEFAULT_PLATE,
    val showBubble: Boolean = true,
    val bubbleX: Float = DEFAULT_BUBBLE_X,
    val bubbleY: Float = DEFAULT_BUBBLE_Y,
    val showMedia: Boolean = true,
    val showCalendar: Boolean = true,
    val columnTaken: Boolean = false,
    val hasFineLocation: Boolean = false,
)

/** Callbacks grouped into one immutable holder so composables stay readable and skippable. */
@Immutable
internal data class HomeActions(
    val onSetNightMode: (NightMode) -> Unit = {},
    val onRail: (Rail) -> Unit,
    val onTile: (AppEntry, PaneLaunchMode) -> Unit,
    val onSelectPane: (PaneLaunchMode) -> Unit,
    val onRequestDefaultHome: () -> Unit,
    val onOpenSystemSettings: () -> Unit,
    val onSwapPane: () -> Unit,
    val onExpandPane: () -> Unit,
    val onClosePane: () -> Unit,
    val onMedia: (Int) -> Unit,
    val onVolume: (Int) -> Unit,
    val onGrantMedia: () -> Unit,
    val onOpenTimeSettings: () -> Unit,
    val onOpenCalendar: () -> Unit,
    val onRefreshAir: () -> Unit,
    val onRequestLocation: () -> Unit,
    val onToggleMedia: () -> Unit,
    val onToggleCalendar: () -> Unit,
    val onModel: (String) -> Unit,
    val onColor: (String) -> Unit,
    val onPlate: (String) -> Unit,
    val onToggleBubble: () -> Unit,
    val onToggleAdas: () -> Unit,
    val onSetAdasViewMode: (AdasViewMode) -> Unit,
    val onToggleAdasAudio: () -> Unit,
    val onToggleLeadReminder: () -> Unit = {},
    val onSetAdasCameraFeedMode: (CameraFeedMode) -> Unit,
    val onSetQuadAngleQuadrant: (CameraViewAngle, CameraQuadrant) -> Unit,
    val onCycleQuadAngleRotation: (CameraViewAngle) -> Unit,
    /** Rotate CCW (counter-clockwise −90°) for one view angle — used by AR camera ⟲ button. */
    val onCycleQuadAngleRotationCCW: (CameraViewAngle) -> Unit,
    val onToggleCameraFlipX: (CameraViewAngle) -> Unit = {},
    val onToggleCameraFlipY: (CameraViewAngle) -> Unit = {},
    val onResetQuadCameraOrder: () -> Unit,
    val onSetAdasCameraAngle: (CameraViewAngle) -> Unit,
    val onToggleAdasSurround: () -> Unit,
    val onToggleTurnSignalCam: () -> Unit = {},
    val onTurnCameraTrial: (TurnCameraTrial?) -> Unit = {},
    val onConfirmTurnCameraLayout: (Boolean) -> Unit = {},
    val onSetBodyLine: (CameraViewAngle, BodyLine?) -> Unit = { _, _ -> },
    val onBodyPreview: (Boolean) -> Unit = {},
    val onSetQuadTileInset: (CameraQuadrant, QuadTileInset) -> Unit = { _, _ -> },
    val onUpdateQuadTileCalibration: (CameraViewAngle, (QuadTileCalibration) -> QuadTileCalibration) -> Unit = { _, _ -> },
    val onResetQuadTileCalibrations: () -> Unit = {},
    val onSetCameraSlot: (CameraViewAngle, Int, Int, Boolean?, Boolean?) -> Unit = { _, _, _, _, _ -> },
    val onSwapCameraSlots: (CameraViewAngle, CameraViewAngle) -> Unit = { _, _ -> },
    val onResetTurnCameraSlots: () -> Unit = {},
    val onToggleReplaceStock360: () -> Unit = {},
    val onToggleAutoOpen360OnHazard: () -> Unit = {},
    val onToggleAutoOpen360OnReverse: () -> Unit = {},
    val onToggleReturnHomeAfterBoot: () -> Unit = {},
    val onOpenCarSettings: () -> Unit = {},
    val onRequestOverlayPermission: () -> Unit = {},
    val onSetQuickSlotPackage: (HomeEditPermit, HomeEditFocus, QuickLaunchSlot, String?, () -> Unit) -> Unit = { _, _, _, _, _ -> },
    val onToggleQuickSlotFullscreen: (HomeEditPermit, HomeEditFocus, QuickLaunchSlot) -> Unit = { _, _, _ -> },
    val onResetQuickApps: (HomeEditPermit, HomeEditFocus) -> Unit = { _, _ -> },
    val onDismissFallbackSideCam: () -> Unit = {},
    val onSelectFull360Angle: (CameraViewAngle) -> Unit = {},
    val onCloseFull360: () -> Unit = {},
    val onTouchFull360: () -> Unit = {},
    val onRearTrim: (com.magicpro97.za002launcher.domain.camera.RearCameraTrim) -> Unit = {},
    val onOpenStock360: () -> Unit = {},
    val onReconnectUsbCan: () -> Unit,
    val onRetryCamera: () -> Unit,
    val onBubbleMove: (HomeEditPermit, HomeEditFocus, Float, Float) -> Unit,
    val onOpen360: () -> Unit,
    val onOpenCamera360: (CameraViewAngle) -> Unit = {},
    val onImportModel: (Uri) -> Unit,
    val onDeleteModel: (ImportedModel) -> Unit,
    val decodeModelFile: suspend (File) -> android.graphics.Bitmap?,
)

/** One-shot UI events emitted from [HomeViewModel] to the host Activity. */
sealed interface HomeEvent {
    data class Toast(val message: String) : HomeEvent
    data object Open360FullScreen : HomeEvent
    data object RequestTpmsPermission : HomeEvent
    data object OpenLocationSettings : HomeEvent
    data object RequestEnableBluetooth : HomeEvent
}

private val CLOCK_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/**
 * Formats the minute clock and reuses [cachedMonth] whenever the calendar date has not changed
 * (avoids recomputing ~400 lunar trigonometry `sin()` calls every minute over 8–10 h/day).
 */
internal fun currentClock(
    at: LocalDateTime = LocalDateTime.now(),
    cachedMonth: MonthCard? = null,
): ClockNow {
    val time = at.format(CLOCK_TIME_FORMATTER)
    val status = "${Home.VI_WEEKDAY[at.dayOfWeek.value - 1]}, ${at.dayOfMonth}/${at.monthValue}"
    val today = at.toLocalDate()
    val month = if (cachedMonth != null && cachedMonth.today == today) cachedMonth else monthCard(today)
    return ClockNow(time, status, month, at.hour)
}

/** Sunday-first grid, like the screenshot's CN..T7 header. */
internal fun monthCard(day: LocalDate, today: LocalDate = day): MonthCard {
    val ym = YearMonth.from(day)
    val lead = ym.atDay(1).dayOfWeek.value % 7
    val cells = List(lead) { null } + (1..ym.lengthOfMonth()).map { ym.atDay(it) }
    return MonthCard("Tháng ${ym.monthValue}, ${ym.year}", cells, today)
}