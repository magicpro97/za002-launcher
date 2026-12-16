package com.magicpro97.za002launcher.detect

import android.view.WindowManager
import com.magicpro97.za002launcher.Home
import com.magicpro97.za002launcher.PaneSlot
import com.magicpro97.za002launcher.paneSlotEdges
import kotlin.math.roundToInt

/**
 * Debounce window holding the turn-signal side camera overlay steady across CAN relay blink
 * cycles (~400 ms ON / ~400 ms OFF on VinFast VF3 `Vf3UsbCan`). Closes cleanly only after the
 * turn-signal input stays continuously OFF for at least this duration.
 */
internal const val TURN_SIGNAL_CAMERA_HOLD_MS = 1_800L

/**
 * Window flags for the `TYPE_APPLICATION_OVERLAY` turn-signal side-camera overlay:
 * strictly non-focusable (`FLAG_NOT_FOCUSABLE`), non-touch-modal (`FLAG_NOT_TOUCH_MODAL`),
 * positioned in screen coordinates (`FLAG_LAYOUT_IN_SCREEN`), and NEVER setting
 * `FLAG_ALT_FOCUSABLE_IM` so soft keyboards (IME) in any app remain 100% unaffected.
 */
internal const val TURN_CAM_OVERLAY_WINDOW_FLAGS: Int =
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

/** Active side-camera overlay driven by the vehicle's left/right turn signals. */
enum class SideCamOverlay {
    NONE,
    LEFT,
    RIGHT;

    fun toSurroundSideOrNull(): SurroundSide? = when (this) {
        LEFT -> SurroundSide.LEFT
        RIGHT -> SurroundSide.RIGHT
        NONE -> null
    }

    fun toCameraViewAngleOrNull(): CameraViewAngle? = when (this) {
        LEFT -> CameraViewAngle.LEFT
        RIGHT -> CameraViewAngle.RIGHT
        NONE -> null
    }

    fun toPaneSlotOrNull(): PaneSlot? = when (this) {
        LEFT -> PaneSlot.LEFT
        RIGHT -> PaneSlot.RIGHT
        NONE -> null
    }
}

/**
 * Pure, deterministic, flicker-proof turn-signal camera state machine (100% JVM unit-testable):
 * - Left turn (`left && !right && !hazard`) → [SideCamOverlay.LEFT] (covers Left Pane).
 * - Right turn (`right && !left && !hazard`) → [SideCamOverlay.RIGHT] (covers Right Pane).
 * - Instant `LEFT ↔ RIGHT` switch (**0 ms**) without waiting for the previous side's hold window.
 * - Hazard (`hazard == true` or `left && right`) immediately closes / never activates side overlay.
 * - Relay blink off-pulses (< [holdMs]) keep the overlay rock-steady with zero flicker.
 * - Manual dismiss (`×`) suppresses the current turn until that side's signal stays continuously
 *   OFF for at least [holdMs], then re-arms automatically for the next turn.
 * - Reverse always wins, even when the stock app (not our full-screen overlay) owns the camera.
 *
 * Full-screen 360 priority (via [requestedFull360]):
 * - Reverse (R) → [CameraViewAngle.REAR] (when [autoOpen360OnReverse] is true).
 * - Hazard (both blinkers) → [CameraViewAngle.ALL_4] (when [autoOpen360OnHazard] is true).
 * - Closing is deferred by the same [holdMs] hold window to avoid flicker across CAN blinks.
 */
internal class TurnSignalCameraController(
    private val holdMs: Long = TURN_SIGNAL_CAMERA_HOLD_MS,
) {
    var activeSide: SideCamOverlay = SideCamOverlay.NONE
        private set

    private var lastActiveSignalMs: Long = Long.MIN_VALUE
    private var suppressedSide: SideCamOverlay = SideCamOverlay.NONE
    private var lastSuppressedSignalMs: Long = Long.MIN_VALUE

    /** The full-screen 360 angle that vehicle signals currently request (or null = none/close). */
    var requestedFull360: CameraViewAngle? = null
        private set

    private var lastFull360SignalMs: Long = Long.MIN_VALUE

    /** True while the driving signal (R gear or hazard) is currently asserted ON. */
    private var full360SignalActive: Boolean = false

    fun update(
        leftSignal: Boolean,
        rightSignal: Boolean,
        hazard: Boolean,
        turnSignalCamEnabled: Boolean,
        fullScreen360Open: Boolean,
        nowMs: Long,
        gear: String? = null,
        /** When false, hazard never opens the full-screen 360 overlay. */
        autoOpen360OnHazard: Boolean = true,
        /** When false, reverse gear never opens the full-screen 360 overlay. */
        autoOpen360OnReverse: Boolean = true,
    ): SideCamOverlay {
        // ── Full-360 priority (always evaluated, independent of side-overlay toggles) ───────────
        val full360Signal: CameraViewAngle? = when {
            isReverseGear(gear) && autoOpen360OnReverse -> CameraViewAngle.REAR
            (hazard || (leftSignal && rightSignal)) && autoOpen360OnHazard -> CameraViewAngle.ALL_4
            else -> null
        }
        if (full360Signal != null) {
            requestedFull360 = full360Signal
            lastFull360SignalMs = nowMs
            full360SignalActive = true
        } else {
            full360SignalActive = false
            if (lastFull360SignalMs != Long.MIN_VALUE) {
                val offMs = nowMs - lastFull360SignalMs
                if (offMs >= holdMs || offMs < 0L) {
                    requestedFull360 = null
                    lastFull360SignalMs = Long.MIN_VALUE
                }
                // else: in hold window, keep requestedFull360 open
            }
        }

        // ── Side overlay (gated by turnSignalCamEnabled, reverse, and fullScreen360Open) ────────
        if (!turnSignalCamEnabled || fullScreen360Open || isReverseGear(gear)) {
            activeSide = SideCamOverlay.NONE
            lastActiveSignalMs = Long.MIN_VALUE
            return activeSide
        }

        // Hazard (explicit flag or both turn bits active together): never show side overlay.
        if (hazard || (leftSignal && rightSignal)) {
            activeSide = SideCamOverlay.NONE
            lastActiveSignalMs = Long.MIN_VALUE
            return activeSide
        }

        val requested = when {
            leftSignal -> SideCamOverlay.LEFT
            rightSignal -> SideCamOverlay.RIGHT
            else -> SideCamOverlay.NONE
        }

        if (requested != SideCamOverlay.NONE) {
            // If the driver manually dismissed this same turn, keep suppressed while relay pulses continue.
            if (requested == suppressedSide) {
                lastSuppressedSignalMs = nowMs
                activeSide = SideCamOverlay.NONE
                return activeSide
            }
            // Instant 0 ms transition (new turn or opposite-side flip clears any prior suppression).
            suppressedSide = SideCamOverlay.NONE
            lastSuppressedSignalMs = Long.MIN_VALUE
            activeSide = requested
            lastActiveSignalMs = nowMs
            return activeSide
        }

        // Both signals are currently OFF (could be a 400 ms blink trough or turn finished).
        if (suppressedSide != SideCamOverlay.NONE && lastSuppressedSignalMs != Long.MIN_VALUE) {
            val suppressedOffMs = nowMs - lastSuppressedSignalMs
            if (suppressedOffMs >= holdMs || suppressedOffMs < 0L) {
                suppressedSide = SideCamOverlay.NONE
                lastSuppressedSignalMs = Long.MIN_VALUE
            }
        }
        if (activeSide != SideCamOverlay.NONE && lastActiveSignalMs != Long.MIN_VALUE) {
            val offDurationMs = nowMs - lastActiveSignalMs
            if (offDurationMs >= holdMs || offDurationMs < 0L) {
                activeSide = SideCamOverlay.NONE
                lastActiveSignalMs = Long.MIN_VALUE
            }
        }

        return activeSide
    }

    /**
     * Manually closes the active turn-signal overlay (`×` button) and suppresses re-opening for
     * the same side until its signal stays continuously OFF for at least [holdMs].
     */
    fun dismissCurrentTurn(nowMs: Long) {
        if (activeSide == SideCamOverlay.NONE) return
        suppressedSide = activeSide
        lastSuppressedSignalMs = nowMs
        activeSide = SideCamOverlay.NONE
        lastActiveSignalMs = Long.MIN_VALUE
    }

    /**
     * Exact delay (ms) until the current hold window or dismissal suppression expires, or `null`
     * when idle — lets the host schedule a single precise Handler wakeup with zero polling.
     */
    fun nextExpiryDelayMs(nowMs: Long): Long? {
        var next: Long? = null
        if (activeSide != SideCamOverlay.NONE && lastActiveSignalMs != Long.MIN_VALUE) {
            val rem = (holdMs - (nowMs - lastActiveSignalMs)).coerceAtLeast(1L)
            next = rem
        }
        if (suppressedSide != SideCamOverlay.NONE && lastSuppressedSignalMs != Long.MIN_VALUE) {
            val rem = (holdMs - (nowMs - lastSuppressedSignalMs)).coerceAtLeast(1L)
            next = if (next == null) rem else minOf(next, rem)
        }
        // Full-360 hold: schedule expiry only while in the hold window (signal OFF, waiting to close).
        if (requestedFull360 != null && !full360SignalActive && lastFull360SignalMs != Long.MIN_VALUE) {
            val rem = (holdMs - (nowMs - lastFull360SignalMs)).coerceAtLeast(1L)
            next = if (next == null) rem else minOf(next, rem)
        }
        return next
    }

    fun reset() {
        activeSide = SideCamOverlay.NONE
        lastActiveSignalMs = Long.MIN_VALUE
        suppressedSide = SideCamOverlay.NONE
        lastSuppressedSignalMs = Long.MIN_VALUE
        requestedFull360 = null
        lastFull360SignalMs = Long.MIN_VALUE
        full360SignalActive = false
    }
}

/**
 * True when the camera pipeline should run in lightweight **preview-only** mode (Camera2 open to
 * stream frames for Turn-Signal or Full-Screen 360 without instantiating or running TFLite SSD300).
 */
internal fun shouldRunCameraPreviewOnly(
    adasEnabled: Boolean,
    turnSignalOverlayActive: Boolean,
    fullScreen360Open: Boolean,
): Boolean = !adasEnabled && (turnSignalOverlayActive || fullScreen360Open)

/**
 * Exact pixel bounds `[left, top, right, bottom]` for the turn-signal side-camera overlay,
 * matching `AppPane.paneSlotEdges` 1:1 (`LEFT`: `96,60,560,720`; `RIGHT`: `1040,60,1504,720`
 * at 1600×720 density 1.0, scaled proportionally to real display metrics).
 */
internal fun sideCamOverlayBounds(
    side: SideCamOverlay,
    density: Float,
    screenWidthPx: Int = (Home.W * density).roundToInt(),
    screenHeightPx: Int = (Home.H * density).roundToInt(),
): IntArray? {
    val slot = side.toPaneSlotOrNull() ?: return null
    return paneSlotEdges(slot, density, screenWidthPx, screenHeightPx)
}
