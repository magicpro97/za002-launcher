package com.magicpro97.za002launcher.detect

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.adas.metresText
import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.AdasEmergencyAlert
import com.magicpro97.za002launcher.domain.adas.AlertSoundPolicy
import com.magicpro97.za002launcher.domain.adas.SoundOutcome
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.isOverspeeding
import com.magicpro97.za002launcher.domain.adas.selectEmergencyAlert
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** What [AdasAlertHost] needs from the settings and the speed at one moment. */
internal data class AlertInputs(val speedKmh: Int?, val speedLimitKmh: Int?, val soundOn: Boolean)

internal fun Context.alertText(alert: AdasEmergencyAlert): String {
    val m = if (alert.ultraClose) "<50cm" else metresText(alert.distanceM ?: 0)
    return when (alert.kind) {
        AdasAlertKind.COLLISION -> getString(R.string.adas_alert_collision, m)
        AdasAlertKind.BLIND_SPOT_LEFT -> getString(R.string.adas_alert_blindspot_left, m)
        AdasAlertKind.BLIND_SPOT_RIGHT -> getString(R.string.adas_alert_blindspot_right, m)
        AdasAlertKind.REAR_WARNING -> getString(
            R.string.adas_alert_rear,
            if (alert.ultraClose) "<50cm" else alert.distanceM?.let(::metresText) ?: "?",
        )
        AdasAlertKind.BLIND_SPOT -> when (alert.side) {
            SurroundSide.LEFT -> getString(R.string.adas_alert_blindspot_left, m)
            SurroundSide.RIGHT -> getString(R.string.adas_alert_blindspot_right, m)
            else -> getString(R.string.adas_alert_blindspot, m)
        }
        AdasAlertKind.LANE_DEPARTURE -> getString(R.string.adas_alert_lane)
        AdasAlertKind.OVERSPEED -> getString(R.string.adas_alert_overspeed, alert.speedLimitKmh ?: 0)
    }
}

/** Home draws its own banner; this window is for when the driver cannot see it. */
internal fun needsAlertWindow(alert: AdasEmergencyAlert, homeShown: Boolean, homeCovered: Boolean, sideCam: SideCamOverlay): Boolean {
    val sideCamDrawsIt = alert.side != null && when (sideCam) {
        SideCamOverlay.LEFT -> alert.side == SurroundSide.LEFT
        SideCamOverlay.RIGHT -> alert.side == SurroundSide.RIGHT
        SideCamOverlay.NONE -> false
    }
    return (!homeShown || homeCovered) && !sideCamDrawsIt
}

/**
 * The one place that sounds the ADAS alerts, whatever is on screen, and that writes them over another app or a
 * camera window. Before this both lived in Home's composables: with an app over all of Home the driver got
 * neither. Reverse has its own beep in [CameraOverlayHost].
 */
internal class AdasAlertHost(
    private val context: Context,
    scope: CoroutineScope,
    private val homeShown: () -> Boolean,
    inputs: Flow<AlertInputs>,
) {
    private val app = context.appEntryPoints()
    private val bus = app.detectionBus()
    private val bridge = app.cameraPreviewBridge()
    private val gate = app.detectGate()
    private val gear = app.gearSource()
    private val sounds = app.alertSounds()
    private val appLog = app.appLog()
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val policy = AlertSoundPolicy()
    private var banner: TextView? = null
    private var bannerText = ""
    private var bannerUntilMs = 0L
    private var overspeed = false
    private var soundedLeadMs = 0L

    private val job = scope.launch {
        combine(bus.frames, bus.laneDeparture, bus.leadLeftAtMs, inputs) { frame, lane, lead, now ->
            Step(frame, lane, lead, now)
        }.collectLatest { step ->
            // A new frame acts at once; the repeats only let a banner and stale data run out.
            while (true) {
                run(step)
                delay(500)
            }
        }
    }

    private class Step(
        val frame: Frame?, val lane: com.magicpro97.za002launcher.domain.adas.LaneDeparture?, val leadMs: Long, val inputs: AlertInputs,
    )

    private fun run(step: Step) {
        val now = SystemClock.elapsedRealtime()
        if (gear.reversing) return hide()
        val home = homeShown()
        val input = step.inputs
        overspeed = isOverspeeding(input.speedKmh, input.speedLimitKmh, overspeed)
        val alert = selectEmergencyAlert(
            frame = step.frame?.takeIf { gate.live && now - it.capturedAtMs < FRESH_MS },
            // Overspeed stays a matter of Home, as before.
            currentSpeedKmh = input.speedKmh.takeIf { home },
            speedLimitKmh = input.speedLimitKmh,
            wasOverspeeding = overspeed,
            laneDeparture = step.lane,
        )
        if (alert != null) {
            val outcome = policy.decide(alert, now, input.soundOn, standing = input.speedKmh == 0)
            if (outcome == SoundOutcome.PLAY) sounds.alert(alert.kind)
            else sounds.silent(alert.kind.name + (alert.side?.takeIf { alert.kind == AdasAlertKind.BLIND_SPOT }?.let { "_$it" } ?: ""), outcome)
        }
        val lead = step.leadMs > 0L && now - step.leadMs < LEAD_SHOW_MS
        if (lead && step.leadMs != soundedLeadMs) {
            soundedLeadMs = step.leadMs
            if (input.soundOn && alert?.kind?.isCritical != true) sounds.leadLeft()
            else sounds.silent("LEAD", if (input.soundOn) SoundOutcome.RATE else SoundOutcome.OFF)
        }
        when {
            alert != null && needsAlertWindow(alert, home, bridge.homeCovered.value, bridge.requestedSideOverlay) &&
                (alert.kind.isCritical || !lead) ->
                show(context.alertText(alert), if (alert.kind.isCritical) RED else AMBER, now)
            lead -> show(context.getString(R.string.lead_left), CALM, now)
            now >= bannerUntilMs || bannerText == context.getString(R.string.lead_left) -> hide()
        }
    }

    private fun show(text: String, color: Int, now: Long) {
        bannerUntilMs = now + HOLD_MS
        if (banner != null && text == bannerText) return
        val density = context.resources.displayMetrics.density
        val view = banner ?: TextView(context).apply {
            textSize = 26f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding((28 * density).roundToInt(), (12 * density).roundToInt(), (28 * density).roundToInt(), (12 * density).roundToInt())
        }
        view.text = text
        view.background = GradientDrawable().apply {
            setColor(PANEL)
            cornerRadius = 18 * density
            setStroke((3 * density).roundToInt(), color)
        }
        bannerText = text
        if (banner != null) return
        if (!Settings.canDrawOverlays(context)) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, ADAS_OVERLAY_WINDOW_FLAGS, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // On Home, over the camera picture: the speed above it must stay readable.
            y = ((if (homeShown() && !bridge.homeCovered.value) 300 else 72) * density).roundToInt()
            title = "ZA002 ADAS alert"
        }
        runCatching { windowManager.addView(view, params) }
            .onSuccess {
                banner = view
                appLog.writeProbe("alert banner text=$text home=${homeShown()} covered=${bridge.homeCovered.value}")
            }
            .onFailure { appLog.writeProbe("alert banner failed: $it") }
    }

    private fun hide() {
        bannerText = ""
        val view = banner ?: return
        banner = null
        runCatching { windowManager.removeViewImmediate(view) }
    }

    fun destroy() {
        job.cancel()
        hide()
    }

    private companion object {
        /** Looks are at most 1.2 s apart plus the inference; older data must not keep an alert up. */
        const val FRESH_MS = 3_000L
        const val HOLD_MS = 1_500L
        const val LEAD_SHOW_MS = 5_000L
        val RED = 0xFFE53935.toInt()
        val AMBER = 0xFFFF9800.toInt()
        val CALM = 0xFF60A5FA.toInt()
        val PANEL = 0xF20B111B.toInt()
    }
}
