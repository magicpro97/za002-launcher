package com.magicpro97.za002launcher.activitycenter

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val MAX_RECORD_BYTES = 128L * 1024 * 1024
internal const val SCREENSHOT_RESERVE_BYTES = 24L * 1024 * 1024
internal const val MAX_RECORD_SECONDS = 600
internal const val MAX_RECORD_DURATION_MS = MAX_RECORD_SECONDS * 1_000
internal const val MIN_RECORD_FREE_BYTES = 100L * 1024L * 1024L
internal const val SCREENSHOT_MODAL_DISMISS_DELAY_MS = 250L
internal const val SCREENSHOT_RELATIVE_DIR = "Pictures/ZA002-Screenshots"
internal const val RECORD_RELATIVE_DIR = "Movies/ZA002-Records"

private val FILE_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

enum class ScreenToolsMode {
    IDLE,
    CAPTURING_SCREENSHOT,
    RECORDING,
    SAVING,
}

@Immutable
data class ScreenToolsState(
    val mode: ScreenToolsMode = ScreenToolsMode.IDLE,
    val elapsedSeconds: Int = 0,
    val lastMessage: String? = null,
) {
    val isRecording: Boolean get() = mode == ScreenToolsMode.RECORDING
    val isBusy: Boolean get() = mode != ScreenToolsMode.IDLE
    val formattedElapsed: String get() = elapsedSeconds.formatRecordDuration()
}

/** Formats elapsed seconds as `MM:SS` for the Activity Center button and floating stop pill. */
internal fun Int.formatRecordDuration(): String {
    val clamped = coerceAtLeast(0)
    val mins = clamped / 60
    val secs = clamped % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

/** Pure low-storage guard before starting a screen recording (requires >= 100 MB free). */
internal fun Long.hasEnoughStorageForRecording(minFreeBytes: Long = MIN_RECORD_FREE_BYTES): Boolean =
    this >= minFreeBytes

/**
 * Picks a thermal-friendly H.264 recording size preserving display aspect ratio with even
 * dimensions (for ZA002 1600×720 -> 1280×576 @ 20 fps, ~3 Mbps).
 */
internal fun computeRecordingSize(displayWidth: Int, displayHeight: Int): Pair<Int, Int> {
    val safeW = displayWidth.coerceAtLeast(320)
    val safeH = displayHeight.coerceAtLeast(180)
    val maxLongEdge = 1280
    val longEdge = maxOf(safeW, safeH)
    val scale = if (longEdge > maxLongEdge) maxLongEdge.toFloat() / longEdge.toFloat() else 1f
    val rawW = (safeW * scale).toInt().coerceAtLeast(320)
    val rawH = (safeH * scale).toInt().coerceAtLeast(180)
    // H.264 encoders require even dimensions (multiple of 2; align to 16 when exact).
    val evenW = (rawW and 1.inv()).coerceAtLeast(320)
    val evenH = (rawH and 1.inv()).coerceAtLeast(180)
    return evenW to evenH
}

internal fun LocalDateTime.screenshotFileName(): String =
    "ZA002_${format(FILE_TIMESTAMP_FORMATTER)}.png"

internal fun LocalDateTime.recordingFileName(): String =
    "ZA002_REC_${format(FILE_TIMESTAMP_FORMATTER)}.mp4"

/**
 * Pure state machine governing Quick Screenshot and Quick Screen Record transitions,
 * rejecting overlapping capture/record operations and enforcing the 10-minute safety cap.
 */
internal class ScreenToolsStateMachine(
    private val maxRecordSeconds: Int = MAX_RECORD_SECONDS,
) {
    private var current = ScreenToolsState()

    @Synchronized
    fun state(): ScreenToolsState = current

    @Synchronized
    fun startScreenshot(): Boolean {
        if (current.mode != ScreenToolsMode.IDLE) return false
        current = ScreenToolsState(mode = ScreenToolsMode.CAPTURING_SCREENSHOT)
        return true
    }

    @Synchronized
    fun startRecording(freeBytes: Long): Result<ScreenToolsState> {
        if (current.mode != ScreenToolsMode.IDLE) {
            return Result.failure(IllegalStateException("Đang thực hiện tác vụ ghi màn hình"))
        }
        if (!freeBytes.hasEnoughStorageForRecording()) {
            return Result.failure(IllegalStateException("Bộ nhớ trống dưới 100 MB, không thể quay màn hình"))
        }
        current = ScreenToolsState(mode = ScreenToolsMode.RECORDING, elapsedSeconds = 0)
        return Result.success(current)
    }

    /** Advances recording timer by 1 second; returns `true` when the 10-minute safety cap is hit. */
    @Synchronized
    fun tickRecordingSecond(): Boolean {
        if (current.mode != ScreenToolsMode.RECORDING) return false
        val next = current.elapsedSeconds + 1
        current = current.copy(elapsedSeconds = next)
        return next >= maxRecordSeconds
    }

    @Synchronized
    fun beginSaving(): ScreenToolsState {
        if (current.mode == ScreenToolsMode.RECORDING || current.mode == ScreenToolsMode.CAPTURING_SCREENSHOT) {
            current = current.copy(mode = ScreenToolsMode.SAVING)
        }
        return current
    }

    @Synchronized
    fun complete(message: String? = null): ScreenToolsState {
        current = ScreenToolsState(
            mode = ScreenToolsMode.IDLE,
            elapsedSeconds = 0,
            lastMessage = message,
        )
        return current
    }

    @Synchronized
    fun fail(errorMessage: String): ScreenToolsState {
        current = ScreenToolsState(
            mode = ScreenToolsMode.IDLE,
            elapsedSeconds = 0,
            lastMessage = errorMessage,
        )
        return current
    }
}

/** Shared Hilt singleton bridging [ScreenToolsService] state & toast messages to the Compose UI. */
interface ScreenToolsRepository {
    val state: StateFlow<ScreenToolsState>
    val toastMessages: SharedFlow<String>

    fun tryBeginScreenshot(): Boolean
    fun tryBeginRecording(freeBytes: Long): Result<ScreenToolsState>
    fun tickRecordingSecond(): Boolean
    fun markSaving()
    fun markCompleted(toastMessage: String?)
    fun markFailed(toastMessage: String)
}

internal class DefaultScreenToolsRepository : ScreenToolsRepository {
    private val machine = ScreenToolsStateMachine()

    private val _state = MutableStateFlow(machine.state())
    override val state: StateFlow<ScreenToolsState> = _state.asStateFlow()

    private val _toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

    override fun tryBeginScreenshot(): Boolean {
        val ok = machine.startScreenshot()
        if (ok) _state.value = machine.state()
        return ok
    }

    override fun tryBeginRecording(freeBytes: Long): Result<ScreenToolsState> {
        val res = machine.startRecording(freeBytes)
        res.onSuccess { _state.value = it }
            .onFailure { err -> err.message?.let(_toastMessages::tryEmit) }
        return res
    }

    override fun tickRecordingSecond(): Boolean {
        val hitCap = machine.tickRecordingSecond()
        _state.value = machine.state()
        return hitCap
    }

    override fun markSaving() {
        _state.value = machine.beginSaving()
    }

    override fun markCompleted(toastMessage: String?) {
        _state.value = machine.complete(toastMessage)
        if (!toastMessage.isNullOrBlank()) {
            _toastMessages.tryEmit(toastMessage)
        }
    }

    override fun markFailed(toastMessage: String) {
        _state.value = machine.fail(toastMessage)
        _toastMessages.tryEmit(toastMessage)
    }
}
