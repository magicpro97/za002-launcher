package com.magicpro97.za002launcher.ui

import android.content.ComponentName
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.magicpro97.za002launcher.CAR_MODELS
import com.magicpro97.za002launcher.CarColor
import com.magicpro97.za002launcher.CarModel
import com.magicpro97.za002launcher.CarSign
import com.magicpro97.za002launcher.ClimateState
import com.magicpro97.za002launcher.DEFAULT_PLATE
import com.magicpro97.za002launcher.Home
import com.magicpro97.za002launcher.ImportedModel
import com.magicpro97.za002launcher.NowPlaying
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.DEFAULT_BUBBLE_X
import com.magicpro97.za002launcher.data.DEFAULT_BUBBLE_Y
import com.magicpro97.za002launcher.data.Weather
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One month of the calendar card: title, Sunday-first cells (nulls lead in), and today. */
@Immutable
data class MonthCard(
    val title: String,
    val cells: List<LocalDate?>,
    val today: LocalDate,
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
)

/** Fixed rail entries; SOUND..CHROME sit on the left, RADIO..VOLUME on the right. */
internal enum class Rail(val label: String) {
    SOUND("Âm thanh"),
    SETTINGS("Cài đặt"),
    GRID("Ứng dụng"),
    MAP("Bản đồ"),
    YOUTUBE("YouTube"),
    CHROME("Chrome"),
    RADIO("Radio"),
    VOLUME_UP("Tăng âm lượng"),
    VOLUME_DOWN("Giảm âm lượng"),
}

/** Single immutable UI state for the launcher home screen (Google Guide to App Architecture / UDF). */
@Immutable
data class HomeUiState(
    val weather: Weather? = null,
    val tiles: List<AppEntry> = emptyList(),
    val climate: ClimateState = ClimateState(),
    val battery: Int? = null,
    val canSpeed: Int? = null,
    val gear: String? = null,
    val parkingOn: Boolean? = null,
    val adasActive: Boolean = false,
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
    val onRail: (Rail) -> Unit,
    val onTile: (AppEntry) -> Unit,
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
    val onBubbleMove: (Float, Float) -> Unit,
    val onOpen360: () -> Unit,
    val onImportModel: (Uri) -> Unit,
    val onDeleteModel: (ImportedModel) -> Unit,
    val decodeModelFile: suspend (File) -> android.graphics.Bitmap?,
)

/** One-shot UI events emitted from [HomeViewModel] to the host Activity. */
sealed interface HomeEvent {
    data class Toast(val message: String) : HomeEvent
    data class LaunchPane(val component: ComponentName, val from: String) : HomeEvent
}

internal fun currentClock(at: LocalDateTime = LocalDateTime.now()): ClockNow {
    val time = at.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
    val status = "${Home.VI_WEEKDAY[at.dayOfWeek.value - 1]}, ${at.dayOfMonth}/${at.monthValue}"
    return ClockNow(time, status, monthCard(at.toLocalDate()))
}

/** Sunday-first grid, like the screenshot's CN..T7 header. */
internal fun monthCard(day: LocalDate, today: LocalDate = day): MonthCard {
    val ym = YearMonth.from(day)
    val lead = ym.atDay(1).dayOfWeek.value % 7
    val cells = List(lead) { null } + (1..ym.lengthOfMonth()).map { ym.atDay(it) }
    return MonthCard("Tháng ${ym.monthValue}, ${ym.year}", cells, today)
}
