package com.magicpro97.za002launcher.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicpro97.za002launcher.LocalLauncherPalette
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.isUsbCanFrameStale

/** Shown instead of a value when the telemetry source feeding the slot is unknown or stale. */
internal const val STATUS_DASH = "–"

/** Fixed width of the speed slot (dp): "8", "88" and "188" all keep the same footprint. */
internal const val STATUS_SPEED_SLOT_DP = 104

/** Height of the strip (dp) — fits the 64 dp Home status strip with 4 dp clearance. */
internal const val STATUS_BAR_H_DP = 56

/**
 * Resolved text/flag model for [DrivingStatusBar]. Pure so the stale-dash and turn-signal merge
 * rules are pinned on the JVM without a device.
 */
@Immutable
internal data class DrivingStatus(
    val speedText: String,
    val limitText: String,
    val gearText: String,
    val turnLeft: Boolean,
    val turnRight: Boolean,
    val stale: Boolean,
)

/**
 * Freshness rule for the shared strip (UX item 38 (ii)): USB-CAN frames that stopped arriving, or a
 * live flag that dropped after frames were already seen, blank the CAN-fed slots to [STATUS_DASH]
 * instead of freezing the last value on screen. An unknown posted limit always shows the dash.
 */
internal fun drivingStatus(
    displaySpeed: Int?,
    gear: String?,
    speedLimit: Int?,
    turnLeft: Boolean,
    turnRight: Boolean,
    hazard: Boolean,
    lastFrameAtMs: Long,
    usbCanLive: Boolean,
    nowMs: Long,
): DrivingStatus {
    val stale = lastFrameAtMs > 0L && (!usbCanLive || isUsbCanFrameStale(lastFrameAtMs, nowMs))
    return DrivingStatus(
        speedText = if (stale || displaySpeed == null) STATUS_DASH else displaySpeed.toString(),
        limitText = speedLimit?.takeIf { it > 0 }?.toString() ?: STATUS_DASH,
        gearText = if (stale || gear.isNullOrBlank()) STATUS_DASH else gear,
        turnLeft = !stale && (turnLeft || hazard),
        turnRight = !stale && (turnRight || hazard),
        stale = stale,
    )
}

/**
 * Pre-sampled strip state for hosts that must not collect 20 Hz telemetry themselves
 * (e.g. [RightPaneHeaderStrip][com.magicpro97.za002launcher.ui.RightPaneHeaderStrip]):
 * produced at ~3 Hz off the UI tree and read as one immutable snapshot.
 */
@Immutable
internal data class DrivingStatusSnapshot(
    val status: DrivingStatus,
    val overspeed: Boolean,
)

/** Pure snapshot used by [DrivingStatusBar] and by the throttled pane header flow. */
internal fun drivingStatusSnapshot(
    telemetry: TelemetryState,
    speedLimit: Int?,
    nowMs: Long,
): DrivingStatusSnapshot {
    val status = drivingStatus(
        displaySpeed = telemetry.displaySpeed,
        gear = telemetry.gear,
        speedLimit = speedLimit,
        turnLeft = telemetry.turnLeft,
        turnRight = telemetry.turnRight,
        hazard = telemetry.hazard,
        lastFrameAtMs = telemetry.usbCanStatus.lastFrameAtMs,
        usbCanLive = telemetry.usbCanLive,
        nowMs = nowMs,
    )
    return DrivingStatusSnapshot(
        status = status,
        overspeed = !status.stale && isOverspeeding(telemetry.displaySpeed, speedLimit),
    )
}

/**
 * One reusable driving strip for every host: the Home status strip, the in-activity camera
 * fallbacks, the side-cam / 360-R overlay windows and the expanded app pane.
 *
 * Layout stability (UX item 38 (iii)): every slot has a fixed width, the speed uses tabular digits
 * (`tnum`) and overspeed / stale only change ink, never geometry.
 */
@Composable
internal fun DrivingStatusBar(
    telemetry: TelemetryState,
    speedLimit: Int?,
    modifier: Modifier = Modifier,
    nowMs: Long = SystemClock.elapsedRealtime(),
) {
    DrivingStatusBar(drivingStatusSnapshot(telemetry, speedLimit, nowMs), modifier)
}

/** Render variant for hosts holding a pre-sampled [DrivingStatusSnapshot]. */
@Composable
internal fun DrivingStatusBar(
    snapshot: DrivingStatusSnapshot,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val status = snapshot.status
    val overspeed = snapshot.overspeed
    val speedInk = when {
        status.stale -> palette.inkDim
        overspeed -> palette.danger
        else -> palette.ink
    }
    val turnDesc = when {
        status.turnLeft && status.turnRight -> stringResource(R.string.driving_turn_hazard)
        status.turnLeft -> stringResource(R.string.driving_turn_left)
        status.turnRight -> stringResource(R.string.driving_turn_right)
        else -> stringResource(R.string.driving_turn_none)
    }
    val description = stringResource(
        R.string.cd_driving_status,
        status.speedText,
        status.limitText,
        turnDesc,
        status.gearText,
    )
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .height(STATUS_BAR_H_DP.dp)
            .clip(shape)
            .background(palette.panel.copy(alpha = 0.88f), shape)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.width(STATUS_SPEED_SLOT_DP.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = status.speedText,
                color = speedInk,
                fontSize = 48.sp,
                lineHeight = 48.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.End,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.unit_kmh),
                color = speedInk,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                modifier = Modifier.padding(bottom = 6.dp, start = 2.dp),
            )
        }
        // Fixed 40 dp slot so an unknown limit keeps the dash in place instead of collapsing.
        Box(Modifier.width(40.dp).height(STATUS_BAR_H_DP.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(34.dp).border(3.dp, palette.danger, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = status.limitText,
                    color = palette.ink,
                    fontSize = 15.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        Row(
            Modifier.width(44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val dim = palette.inkDim.copy(alpha = 0.32f)
            TurnArrow(false, status.turnLeft, palette.green, dim, Modifier.size(20.dp, 22.dp))
            TurnArrow(true, status.turnRight, palette.green, dim, Modifier.size(20.dp, 22.dp))
        }
        Text(
            text = status.gearText,
            color = if (status.stale) palette.inkDim else palette.green,
            fontSize = 26.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(26.dp),
        )
    }
}

@Composable
private fun TurnArrow(
    right: Boolean,
    active: Boolean,
    activeColor: Color,
    dimColor: Color,
    modifier: Modifier = Modifier,
) {
    val ink = if (active) activeColor else dimColor
    Box(
        modifier.drawBehind {
            val path = Path()
            val tipX = size.width * 0.78f
            val tailX = size.width * 0.22f
            val top = size.height * 0.16f
            val bottom = size.height * 0.84f
            val midY = size.height * 0.5f
            if (right) {
                path.moveTo(tailX, top)
                path.lineTo(tipX, midY)
                path.lineTo(tailX, bottom)
            } else {
                path.moveTo(tipX, top)
                path.lineTo(tailX, midY)
                path.lineTo(tipX, bottom)
            }
            path.close()
            drawPath(path, ink)
        },
    )
}
