package com.magicpro97.za002launcher.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.Home
import com.magicpro97.za002launcher.LauncherPalette
import com.magicpro97.za002launcher.LocalLauncherPalette
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.activitycenter.ActivityNotification
import com.magicpro97.za002launcher.activitycenter.Battery12vLevel
import com.magicpro97.za002launcher.activitycenter.Battery12vReading
import com.magicpro97.za002launcher.activitycenter.DiscoveredTpmsSensor
import com.magicpro97.za002launcher.activitycenter.ScreenToolsState
import com.magicpro97.za002launcher.activitycenter.ThermalLevel
import com.magicpro97.za002launcher.activitycenter.ThermalReading
import com.magicpro97.za002launcher.activitycenter.TpmsAvailability
import com.magicpro97.za002launcher.activitycenter.TpmsPressureUnit
import com.magicpro97.za002launcher.activitycenter.TpmsUiState
import com.magicpro97.za002launcher.activitycenter.VehicleHealthSnapshot
import com.magicpro97.za002launcher.activitycenter.WheelPosition
import com.magicpro97.za002launcher.activitycenter.WheelReading
import com.magicpro97.za002launcher.activitycenter.formatPressure
import com.magicpro97.za002launcher.activitycenter.formatRelativeTimeVi
import com.magicpro97.za002launcher.activitycenter.isValidTpmsSensorId
import kotlinx.coroutines.flow.StateFlow

@Immutable
internal data class ActivityCenterUiState(
    val open: Boolean = false,
    val notifications: List<ActivityNotification> = emptyList(),
    val unreadCount: Int = 0,
    val autoClearStatusBar: Boolean = true,
    val hasNotificationAccess: Boolean = false,
    val screenTools: ScreenToolsState = ScreenToolsState(),
    val health: VehicleHealthSnapshot = VehicleHealthSnapshot(),
    val tpms: TpmsUiState = TpmsUiState(),
)

@Immutable
internal data class ActivityCenterActions(
    val onOpen: () -> Unit,
    val onDismiss: () -> Unit,
    val onQuickScreenshot: () -> Unit,
    val onToggleScreenRecord: () -> Unit,
    val onStopScreenRecord: () -> Unit,
    val onToggleAutoClear: () -> Unit,
    val onClearAllNotifications: () -> Unit,
    val onDismissNotification: (String) -> Unit,
    val onClickNotification: (ActivityNotification) -> Unit,
    val onGrantNotificationAccess: () -> Unit,
    val onToggleTpmsScan: () -> Unit,
    val onToggleTpmsMonitoring: () -> Unit,
    val onRequestTpmsPermission: () -> Unit,
    val onSelectTpmsUnit: (TpmsPressureUnit) -> Unit,
    val onBindTpmsSensor: (WheelPosition, String) -> Unit,
    val onUnbindTpmsWheel: (WheelPosition) -> Unit,
    val onSwapTpmsWheels: (WheelPosition, WheelPosition) -> Unit,
    val loadAppIcon: suspend (String) -> ImageBitmap?,
)

/**
 * 2-column automotive Activity Center modal sheet (`1120dp × 620dp`, rounded 24dp) built for
 * 1600×720 DAY & NIGHT visibility with zero scrolling on the left controls column.
 */
@Composable
internal fun ActivityCenterSheet(
    stateFlow: StateFlow<ActivityCenterUiState>,
    actions: ActivityCenterActions,
) {
    val ui by stateFlow.collectAsStateWithLifecycle()
    val palette = LocalLauncherPalette.current
    var editingWheel by remember { mutableStateOf<WheelPosition?>(null) }
    var quickAssignSensor by remember { mutableStateOf<DiscoveredTpmsSensor?>(null) }

    Dialog(
        onDismissRequest = actions.onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        val shape = RoundedCornerShape(24.dp)
        val borderColor = palette.ink.copy(alpha = 0.16f)
        val cardBg = if (palette.isNight) palette.panel else palette.appCard

        Surface(
            modifier = Modifier
                .width(1120.dp)
                .height(620.dp)
                .border(1.dp, borderColor, shape),
            shape = shape,
            color = palette.background,
            contentColor = palette.ink,
            shadowElevation = 16.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp)) {
                // Top modal header
                Row(
                    Modifier.fillMaxWidth().height(50.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.activity_center_title),
                        color = palette.ink,
                        fontSize = 22.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val closeDesc = stringResource(R.string.cd_close_activity_center)
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(palette.panel, CircleShape)
                            .clickable(role = Role.Button, onClick = actions.onDismiss)
                            .semantics { contentDescription = closeDesc },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(22.dp).drawBehind { closeCrossGlyph(palette.ink) })
                    }
                }

                HorizontalDivider(color = borderColor)
                Spacer(Modifier.height(12.dp))

                // 2-column automotive layout: Left 46% controls/telemetry, Right 54% notifications
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Left column (~46%): Zero vertical scroll
                    Column(
                        Modifier.weight(0.46f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        QuickCaptureRow(
                            tools = ui.screenTools,
                            palette = palette,
                            onScreenshot = actions.onQuickScreenshot,
                            onToggleRecord = actions.onToggleScreenRecord,
                        )
                        HealthTelemetryRow(
                            battery = ui.health.battery12v,
                            thermal = ui.health.thermal,
                            cardBg = cardBg,
                            borderColor = borderColor,
                            palette = palette,
                        )
                        TpmsCard(
                            tpms = ui.tpms,
                            cardBg = cardBg,
                            borderColor = borderColor,
                            palette = palette,
                            onToggleScan = actions.onToggleTpmsScan,
                            onToggleMonitoring = actions.onToggleTpmsMonitoring,
                            onRequestPermission = actions.onRequestTpmsPermission,
                            onSelectUnit = actions.onSelectTpmsUnit,
                            onTapWheel = { editingWheel = it },
                            onTapDiscovered = { quickAssignSensor = it },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }

                    // Right column (~54%): Notification inbox
                    NotificationColumn(
                        notifications = ui.notifications,
                        autoClear = ui.autoClearStatusBar,
                        hasAccess = ui.hasNotificationAccess,
                        cardBg = cardBg,
                        borderColor = borderColor,
                        palette = palette,
                        onToggleAutoClear = actions.onToggleAutoClear,
                        onClearAll = actions.onClearAllNotifications,
                        onGrantAccess = actions.onGrantNotificationAccess,
                        onClickNotification = actions.onClickNotification,
                        onDismissNotification = actions.onDismissNotification,
                        loadAppIcon = actions.loadAppIcon,
                        modifier = Modifier.weight(0.54f).fillMaxHeight(),
                    )
                }
            }
        }
    }

    editingWheel?.let { wheel ->
        TpmsWheelBindDialog(
            wheel = wheel,
            current = ui.tpms.wheels[wheel] ?: WheelReading(wheel),
            discovered = ui.tpms.discovered,
            unit = ui.tpms.unit,
            palette = palette,
            onBind = { id ->
                actions.onBindTpmsSensor(wheel, id)
                editingWheel = null
            },
            onSwap = { target ->
                actions.onSwapTpmsWheels(wheel, target)
                editingWheel = null
            },
            onUnbind = {
                actions.onUnbindTpmsWheel(wheel)
                editingWheel = null
            },
            onDismiss = { editingWheel = null },
        )
    }

    quickAssignSensor?.let { sensor ->
        TpmsQuickAssignDialog(
            sensor = sensor,
            wheels = ui.tpms.wheels,
            unit = ui.tpms.unit,
            palette = palette,
            onAssign = { position ->
                actions.onBindTpmsSensor(position, sensor.sensorId)
                quickAssignSensor = null
            },
            onDismiss = { quickAssignSensor = null },
        )
    }
}

/** Compact 1-tap floating stop pill shown while screen recording is active so driver never reopens modal. */
@Composable
internal fun FloatingRecordingStopPill(
    elapsedText: String,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val pulse = rememberInfiniteTransition(label = "rec-pill-pulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "rec-dot-alpha",
    )
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(palette.danger, shape)
            .border(1.5.dp, palette.onAccent.copy(alpha = 0.65f), shape)
            .clickable(role = Role.Button, onClick = onStop)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(11.dp)
                .alpha(dotAlpha)
                .background(palette.onDanger, CircleShape),
        )
        Text(
            text = stringResource(R.string.ac_rec_stop_pill, elapsedText),
            color = palette.onDanger,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun QuickCaptureRow(
    tools: ScreenToolsState,
    palette: LauncherPalette,
    onScreenshot: () -> Unit,
    onToggleRecord: () -> Unit,
) {
    val recActive = tools.isRecording
    Row(
        Modifier.fillMaxWidth().height(60.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val shotShape = RoundedCornerShape(16.dp)
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(shotShape)
                .background(palette.actionFill, shotShape)
                .clickable(enabled = !tools.isBusy, role = Role.Button, onClick = onScreenshot)
                .alpha(if (tools.isBusy) 0.55f else 1f)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(26.dp).drawBehind { screenshotGlyph(palette.onAccent) })
            Text(
                text = stringResource(R.string.ac_quick_screenshot),
                color = palette.onAccent,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val recBg = if (recActive) palette.danger else palette.panel
        val recFg = if (recActive) palette.onDanger else palette.ink
        val recShape = RoundedCornerShape(16.dp)
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(recShape)
                .background(recBg, recShape)
                .border(1.dp, if (recActive) palette.danger else palette.ink.copy(alpha = 0.14f), recShape)
                .clickable(role = Role.Button, onClick = onToggleRecord)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(26.dp).drawBehind {
                    recordGlyph(if (recActive) palette.onDanger else palette.danger, recording = recActive)
                },
            )
            Text(
                text = if (recActive) {
                    stringResource(R.string.ac_stop_record, tools.formattedElapsed)
                } else {
                    stringResource(R.string.ac_quick_record)
                },
                color = recFg,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HealthTelemetryRow(
    battery: Battery12vReading,
    thermal: ThermalReading,
    cardBg: Color,
    borderColor: Color,
    palette: LauncherPalette,
) {
    val battBadgeColor = when (battery.level) {
        Battery12vLevel.GOOD -> palette.green
        Battery12vLevel.NORMAL -> palette.amber
        Battery12vLevel.LOW -> palette.danger
        Battery12vLevel.UNKNOWN -> palette.inkDim
    }
    val battStatusText = when (battery.level) {
        Battery12vLevel.GOOD -> stringResource(R.string.ac_battery_good)
        Battery12vLevel.NORMAL -> stringResource(R.string.ac_battery_normal)
        Battery12vLevel.LOW -> stringResource(R.string.ac_battery_low)
        Battery12vLevel.UNKNOWN -> stringResource(R.string.ac_battery_unknown)
    }

    val thermalBadgeColor = when (thermal.level) {
        ThermalLevel.NORMAL -> palette.green
        ThermalLevel.WARM -> palette.amber
        ThermalLevel.HOT -> palette.danger
        ThermalLevel.UNKNOWN -> palette.inkDim
    }
    val thermalStatusText = when (thermal.level) {
        ThermalLevel.NORMAL -> stringResource(R.string.ac_thermal_normal)
        ThermalLevel.WARM -> stringResource(R.string.ac_thermal_warm)
        ThermalLevel.HOT -> stringResource(R.string.ac_thermal_hot)
        ThermalLevel.UNKNOWN -> stringResource(R.string.ac_thermal_unknown)
    }

    Row(
        Modifier.fillMaxWidth().height(98.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TelemetryMiniCard(
            title = stringResource(R.string.ac_battery_12v_title),
            value = battery.formattedVolts,
            badge = battStatusText,
            badgeColor = battBadgeColor,
            cardBg = cardBg,
            borderColor = borderColor,
            palette = palette,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        TelemetryMiniCard(
            title = stringResource(R.string.ac_thermal_title),
            value = thermal.formattedTemp,
            badge = thermalStatusText,
            badgeColor = thermalBadgeColor,
            cardBg = cardBg,
            borderColor = borderColor,
            palette = palette,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun TelemetryMiniCard(
    title: String,
    value: String,
    badge: String,
    badgeColor: Color,
    cardBg: Color,
    borderColor: Color,
    palette: LauncherPalette,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(cardBg, shape)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            color = palette.inkDim,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = value,
                color = palette.ink,
                fontSize = 24.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Box(
                Modifier
                    .background(badgeColor.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
                    .border(1.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = badge,
                    color = badgeColor,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TpmsCard(
    tpms: TpmsUiState,
    cardBg: Color,
    borderColor: Color,
    palette: LauncherPalette,
    onToggleScan: () -> Unit,
    onToggleMonitoring: () -> Unit,
    onRequestPermission: () -> Unit,
    onSelectUnit: (TpmsPressureUnit) -> Unit,
    onTapWheel: (WheelPosition) -> Unit,
    onTapDiscovered: (DiscoveredTpmsSensor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    val fl = tpms.wheels[WheelPosition.FL] ?: WheelReading(WheelPosition.FL)
    val fr = tpms.wheels[WheelPosition.FR] ?: WheelReading(WheelPosition.FR)
    val rl = tpms.wheels[WheelPosition.RL] ?: WheelReading(WheelPosition.RL)
    val rr = tpms.wheels[WheelPosition.RR] ?: WheelReading(WheelPosition.RR)

    Column(
        modifier
            .clip(shape)
            .background(cardBg, shape)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // TPMS header + unit toggle + primary preflight/scan button (all >= 48dp touch targets)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.ac_tpms_title),
                color = palette.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TpmsUnitToggle(
                    selected = tpms.unit,
                    palette = palette,
                    onSelect = onSelectUnit,
                )
                val scanBtnShape = RoundedCornerShape(12.dp)
                val primaryEnabled = tpms.availability != TpmsAvailability.UNSUPPORTED &&
                    tpms.availability != TpmsAvailability.BLUETOOTH_ENABLING
                val useAmberFill = tpms.scanning ||
                    tpms.availability == TpmsAvailability.NO_PERMISSION ||
                    tpms.availability == TpmsAvailability.LOCATION_OFF
                val scanBg = when {
                    !primaryEnabled -> palette.panel
                    useAmberFill -> palette.amber
                    else -> palette.actionFill
                }
                val scanFg = when {
                    !primaryEnabled -> palette.inkDim
                    useAmberFill -> if (palette.isNight) palette.background else palette.onAccent
                    else -> palette.onAccent
                }
                val primaryLabel = when {
                    tpms.scanning -> stringResource(R.string.ac_tpms_scanning, tpms.scanRemainingSec)
                    tpms.availability == TpmsAvailability.NO_PERMISSION ->
                        stringResource(R.string.ac_tpms_grant_perm)
                    tpms.availability == TpmsAvailability.LOCATION_OFF ->
                        stringResource(R.string.ac_tpms_enable_location)
                    tpms.availability == TpmsAvailability.BLUETOOTH_OFF ->
                        stringResource(R.string.ac_tpms_enable_bt_scan)
                    tpms.availability == TpmsAvailability.BLUETOOTH_ENABLING ->
                        stringResource(R.string.ac_tpms_bt_enabling)
                    tpms.availability == TpmsAvailability.SCANNER_UNAVAILABLE ->
                        stringResource(R.string.ac_tpms_retry_scan)
                    else -> stringResource(R.string.ac_tpms_scan_bind)
                }
                Box(
                    Modifier
                        .height(48.dp)
                        .clip(scanBtnShape)
                        .background(scanBg, scanBtnShape)
                        .clickable(
                            enabled = primaryEnabled,
                            role = Role.Button,
                            onClick = if (tpms.availability == TpmsAvailability.NO_PERMISSION) {
                                onRequestPermission
                            } else {
                                onToggleScan
                            },
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = primaryLabel,
                        color = scanFg,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }

        // Top-down car graphic flanked by 4 corner wheel readouts
        Row(
            Modifier.weight(1f).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WheelReadoutTile(
                    reading = fl,
                    unit = tpms.unit,
                    palette = palette,
                    onClick = { onTapWheel(WheelPosition.FL) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                WheelReadoutTile(
                    reading = rl,
                    unit = tpms.unit,
                    palette = palette,
                    onClick = { onTapWheel(WheelPosition.RL) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }

            // Center top-down car silhouette with live wheel status dots
            Box(
                Modifier
                    .width(84.dp)
                    .fillMaxHeight()
                    .heightIn(max = 156.dp)
                    .drawBehind {
                        fun wheelColor(r: WheelReading): Color = when {
                            r.isAlert -> palette.danger
                            r.hasReading -> palette.green
                            else -> palette.inkDim.copy(alpha = 0.45f)
                        }
                        tpmsCarGlyph(
                            bodyColor = palette.panel,
                            glassColor = palette.background,
                            flColor = wheelColor(fl),
                            frColor = wheelColor(fr),
                            rlColor = wheelColor(rl),
                            rrColor = wheelColor(rr),
                        )
                    },
            )

            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WheelReadoutTile(
                    reading = fr,
                    unit = tpms.unit,
                    palette = palette,
                    onClick = { onTapWheel(WheelPosition.FR) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                WheelReadoutTile(
                    reading = rr,
                    unit = tpms.unit,
                    palette = palette,
                    onClick = { onTapWheel(WheelPosition.RR) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }

        // Quick-assign chips for newly discovered TPMS sensors (all >= 48dp touch targets)
        if (tpms.discovered.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().height(48.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(
                    items = tpms.discovered,
                    key = { it.sensorId },
                ) { sensor ->
                    val chipShape = RoundedCornerShape(12.dp)
                    Row(
                        Modifier
                            .height(48.dp)
                            .clip(chipShape)
                            .background(palette.background, chipShape)
                            .border(1.dp, palette.green.copy(alpha = 0.65f), chipShape)
                            .clickable(role = Role.Button) { onTapDiscovered(sensor) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = sensor.sensorId,
                            color = palette.ink,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            text = "${sensor.pressureBar.formatPressure(tpms.unit)} ${tpms.unit.label} · ${sensor.temperatureC}°C",
                            color = palette.green,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Honest availability / live scan counter / empty-scan diagnostic / monitoring footer
        val statusText: String
        val statusSecondary: String?
        val statusColor: Color
        when {
            tpms.availability == TpmsAvailability.UNSUPPORTED -> {
                statusText = stringResource(R.string.ac_tpms_unsupported)
                statusSecondary = null
                statusColor = palette.amber
            }
            tpms.availability == TpmsAvailability.NO_PERMISSION -> {
                statusText = stringResource(R.string.ac_tpms_no_perm_hint)
                statusSecondary = null
                statusColor = palette.amber
            }
            tpms.availability == TpmsAvailability.LOCATION_OFF -> {
                statusText = stringResource(R.string.ac_tpms_location_off_hint)
                statusSecondary = null
                statusColor = palette.amber
            }
            tpms.availability == TpmsAvailability.BLUETOOTH_ENABLING -> {
                statusText = stringResource(R.string.ac_tpms_bt_enabling_hint)
                statusSecondary = null
                statusColor = palette.amber
            }
            tpms.availability == TpmsAvailability.BLUETOOTH_OFF -> {
                statusText = tpms.lastScanError?.let {
                    "$it — ${stringResource(R.string.ac_tpms_bt_off)}"
                } ?: stringResource(R.string.ac_tpms_bt_off)
                statusSecondary = null
                statusColor = if (tpms.lastScanError != null) palette.danger else palette.amber
            }
            tpms.availability == TpmsAvailability.SCANNER_UNAVAILABLE -> {
                statusText = stringResource(R.string.ac_tpms_scanner_unavailable)
                statusSecondary = null
                statusColor = palette.amber
            }
            tpms.scanning -> {
                statusText = stringResource(
                    R.string.ac_tpms_scanning_live,
                    tpms.scanRemainingSec,
                    tpms.rawBleDeviceCount,
                    tpms.discovered.size,
                )
                statusSecondary = stringResource(R.string.ac_tpms_wake_hint)
                statusColor = palette.ink
            }
            tpms.lastScanError != null -> {
                statusText = stringResource(R.string.ac_tpms_scan_error, tpms.lastScanError)
                statusSecondary = null
                statusColor = palette.danger
            }
            tpms.lastScanCompletedEmpty && tpms.discovered.isEmpty() -> {
                statusText = if (tpms.rawBleDeviceCount > 0) {
                    stringResource(R.string.ac_tpms_empty_raw_seen, tpms.rawBleDeviceCount)
                } else {
                    stringResource(R.string.ac_tpms_empty_no_ble)
                }
                statusSecondary = null
                statusColor = palette.amber
            }
            tpms.monitoringPausedReason != null -> {
                statusText = tpms.monitoringPausedReason
                statusSecondary = null
                statusColor = palette.inkDim
            }
            tpms.discovered.isNotEmpty() && tpms.boundCount < 4 -> {
                statusText = stringResource(R.string.ac_tpms_discovered_hint, tpms.discovered.size)
                statusSecondary = null
                statusColor = palette.green
            }
            tpms.boundCount == 0 -> {
                statusText = stringResource(R.string.ac_tpms_empty)
                statusSecondary = null
                statusColor = palette.inkDim
            }
            tpms.monitoringEnabled -> {
                statusText = stringResource(R.string.ac_tpms_monitoring_on_hint)
                statusSecondary = null
                statusColor = palette.inkDim
            }
            else -> {
                statusText = stringResource(R.string.ac_tpms_monitoring_off_hint)
                statusSecondary = null
                statusColor = palette.inkDim
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = statusText,
                    color = statusColor,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = if (tpms.scanning) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = if (statusSecondary != null) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (statusSecondary != null) {
                    Text(
                        text = statusSecondary,
                        color = palette.inkDim,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (tpms.availability == TpmsAvailability.READY && tpms.boundCount > 0 && !tpms.scanning) {
                val monShape = RoundedCornerShape(12.dp)
                val monBg = if (tpms.monitoringEnabled) palette.green.copy(alpha = 0.20f) else palette.panel
                val monBorder = if (tpms.monitoringEnabled) palette.green else borderColor
                Box(
                    Modifier
                        .height(48.dp)
                        .clip(monShape)
                        .background(monBg, monShape)
                        .border(1.dp, monBorder, monShape)
                        .clickable(role = Role.Switch, onClick = onToggleMonitoring)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (tpms.monitoringEnabled) R.string.ac_tpms_monitoring_on else R.string.ac_tpms_monitoring_off,
                        ),
                        color = if (tpms.monitoringEnabled) palette.green else palette.inkDim,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun TpmsUnitToggle(
    selected: TpmsPressureUnit,
    palette: LauncherPalette,
    onSelect: (TpmsPressureUnit) -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .height(48.dp)
            .clip(shape)
            .background(palette.background, shape)
            .border(1.dp, palette.ink.copy(alpha = 0.16f), shape)
            .padding(3.dp),
    ) {
        TpmsPressureUnit.entries.forEach { unit ->
            val active = unit == selected
            val pill = RoundedCornerShape(9.dp)
            Box(
                Modifier
                    .fillMaxHeight()
                    .clip(pill)
                    .background(if (active) palette.actionFill else Color.Transparent, pill)
                    .clickable(role = Role.RadioButton) { onSelect(unit) }
                    .semantics { this.selected = active }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = unit.label,
                    color = if (active) palette.onAccent else palette.inkDim,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun WheelReadoutTile(
    reading: WheelReading,
    unit: TpmsPressureUnit,
    palette: LauncherPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val tileBorder = when {
        reading.isAlert -> palette.danger
        reading.hasReading -> palette.green.copy(alpha = 0.55f)
        else -> palette.ink.copy(alpha = 0.14f)
    }
    val tileBg = if (reading.isAlert) {
        palette.danger.copy(alpha = 0.14f)
    } else {
        palette.background.copy(alpha = 0.72f)
    }
    Column(
        modifier
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(tileBg, shape)
            .border(if (reading.isAlert) 1.5.dp else 1.dp, tileBorder, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = reading.position.code,
                color = if (reading.isAlert) palette.danger else palette.inkDim,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = reading.sensorId ?: "Gán ID",
                color = palette.inkDim,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = reading.pressureBar?.let { "${it.formatPressure(unit)} ${unit.label}" } ?: "-- ${unit.label}",
                color = if (reading.isAlert) palette.danger else palette.ink,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                text = reading.temperatureC?.let { "${it}°C" } ?: "--°C",
                color = palette.inkDim,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        reading.alertReasonVi?.let { reason ->
            Text(
                text = reason,
                color = palette.danger,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun NotificationColumn(
    notifications: List<ActivityNotification>,
    autoClear: Boolean,
    hasAccess: Boolean,
    cardBg: Color,
    borderColor: Color,
    palette: LauncherPalette,
    onToggleAutoClear: () -> Unit,
    onClearAll: () -> Unit,
    onGrantAccess: () -> Unit,
    onClickNotification: (ActivityNotification) -> Unit,
    onDismissNotification: (String) -> Unit,
    loadAppIcon: suspend (String) -> ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    val containerShape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .clip(containerShape)
            .background(cardBg, containerShape)
            .border(1.dp, borderColor, containerShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Right header: Thông báo (N) + Tự xóa thanh trạng thái pill + Xóa tất cả
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.ac_notif_header, notifications.size),
                color = palette.ink,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val toggleShape = RoundedCornerShape(14.dp)
                val toggleBg = if (autoClear) palette.green.copy(alpha = 0.20f) else palette.panel
                val toggleBorder = if (autoClear) palette.green else borderColor
                Row(
                    Modifier
                        .height(48.dp)
                        .clip(toggleShape)
                        .background(toggleBg, toggleShape)
                        .border(1.dp, toggleBorder, toggleShape)
                        .clickable(role = Role.Switch, onClick = onToggleAutoClear)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(if (autoClear) palette.green else palette.inkDim, CircleShape),
                    )
                    Text(
                        text = stringResource(R.string.ac_notif_auto_clear),
                        color = if (autoClear) palette.green else palette.inkDim,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }

                val clearShape = RoundedCornerShape(14.dp)
                val hasItems = notifications.isNotEmpty()
                Box(
                    Modifier
                        .height(48.dp)
                        .clip(clearShape)
                        .background(if (hasItems) palette.panel else palette.panel.copy(alpha = 0.45f), clearShape)
                        .clickable(enabled = hasItems, role = Role.Button, onClick = onClearAll)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.ac_notif_clear_all),
                        color = if (hasItems) palette.ink else palette.inkDim.copy(alpha = 0.5f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }

        if (!hasAccess) {
            val grantShape = RoundedCornerShape(14.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(grantShape)
                    .background(palette.actionFill.copy(alpha = 0.16f), grantShape)
                    .border(1.dp, palette.actionFill, grantShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.ac_notif_grant_desc),
                    color = palette.ink,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                Box(
                    Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.actionFill, RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onGrantAccess)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.ac_notif_grant_btn),
                        color = palette.onAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }

        if (notifications.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.ac_notif_empty),
                    color = palette.inkDim,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else {
            val nowMs = remember(notifications) { System.currentTimeMillis() }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = notifications,
                    key = { it.id },
                    contentType = { "activity-notification" },
                ) { item ->
                    NotificationItemCard(
                        item = item,
                        nowMs = nowMs,
                        palette = palette,
                        borderColor = borderColor,
                        loadAppIcon = loadAppIcon,
                        onClick = { onClickNotification(item) },
                        onDismiss = { onDismissNotification(item.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationItemCard(
    item: ActivityNotification,
    nowMs: Long,
    palette: LauncherPalette,
    borderColor: Color,
    loadAppIcon: suspend (String) -> ImageBitmap?,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val icon by produceState<ImageBitmap?>(initialValue = null, key1 = item.packageName) {
        value = loadAppIcon(item.packageName)
    }
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.background.copy(alpha = 0.72f), shape)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            Image(
                bitmap = icon!!,
                contentDescription = item.appName,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panel, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(20.dp).drawBehind { bellGlyph(palette.inkDim) })
            }
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.appName,
                    color = palette.inkDim,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.postedAtMs.formatRelativeTimeVi(nowMs),
                    color = palette.inkDim,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                )
            }
            Text(
                text = item.title,
                color = palette.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.body.isNotBlank()) {
                Text(
                    text = item.body,
                    color = palette.inkDim,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        val dismissDesc = stringResource(R.string.cd_dismiss_notification)
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onDismiss)
                .semantics { contentDescription = dismissDesc },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(18.dp).drawBehind { closeCrossGlyph(palette.inkDim) })
        }
    }
}

@Composable
private fun TpmsWheelBindDialog(
    wheel: WheelPosition,
    current: WheelReading,
    discovered: List<DiscoveredTpmsSensor>,
    unit: TpmsPressureUnit,
    palette: LauncherPalette,
    onBind: (String) -> Unit,
    onSwap: (WheelPosition) -> Unit,
    onUnbind: () -> Unit,
    onDismiss: () -> Unit,
) {
    var manualId by remember(wheel, current.sensorId) { mutableStateOf(current.sensorId.orEmpty()) }
    val validManual = manualId.isValidTpmsSensorId()
    val shape = RoundedCornerShape(20.dp)
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .width(520.dp)
                .border(1.dp, palette.ink.copy(alpha = 0.16f), shape),
            shape = shape,
            color = palette.background,
            contentColor = palette.ink,
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.ac_tpms_bind_title, "${wheel.code} (${wheel.labelVi})"),
                    color = palette.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )

                if (discovered.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        discovered.take(4).forEach { sensor ->
                            val rowShape = RoundedCornerShape(12.dp)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clip(rowShape)
                                    .background(palette.panel, rowShape)
                                    .clickable(role = Role.Button) { onBind(sensor.sensorId) }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "ID: ${sensor.sensorId}",
                                        color = palette.ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Box(
                                        Modifier
                                            .background(palette.accent.copy(alpha = 0.20f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = sensor.protocol,
                                            color = palette.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                Text(
                                    text = "${sensor.pressureBar.formatPressure(unit)} ${unit.label} · ${sensor.temperatureC}°C",
                                    color = palette.green,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = manualId,
                    onValueChange = { manualId = it.uppercase().take(6) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.ac_tpms_manual_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )

                // Quick wheel swap row
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ac_tpms_swap_with),
                        color = palette.inkDim,
                        fontSize = 13.sp,
                    )
                    WheelPosition.entries.filter { it != wheel }.forEach { other ->
                        Box(
                            Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.panel, RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { onSwap(other) }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(other.code, color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (current.sensorId != null) {
                        TextButton(onClick = onUnbind, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(
                                text = stringResource(R.string.ac_tpms_unbind),
                                color = palette.danger,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.action_cancel), color = palette.inkDim)
                        }
                        Box(
                            Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (validManual) palette.actionFill else palette.panel,
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable(enabled = validManual, role = Role.Button) { onBind(manualId) }
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.action_save),
                                color = if (validManual) palette.onAccent else palette.inkDim,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TpmsQuickAssignDialog(
    sensor: DiscoveredTpmsSensor,
    wheels: Map<WheelPosition, WheelReading>,
    unit: TpmsPressureUnit,
    palette: LauncherPalette,
    onAssign: (WheelPosition) -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .width(460.dp)
                .border(1.dp, palette.ink.copy(alpha = 0.16f), shape),
            shape = shape,
            color = palette.background,
            contentColor = palette.ink,
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.ac_tpms_quick_assign_title, sensor.sensorId),
                    color = palette.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${sensor.protocol} · ${sensor.pressureBar.formatPressure(unit)} ${unit.label} · ${sensor.temperatureC}°C",
                    color = palette.green,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        WheelPosition.FL to WheelPosition.FR,
                        WheelPosition.RL to WheelPosition.RR,
                    ).forEach { (left, right) ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(left, right).forEach { pos ->
                                val boundId = wheels[pos]?.sensorId
                                val btnShape = RoundedCornerShape(12.dp)
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 56.dp)
                                        .clip(btnShape)
                                        .background(palette.panel, btnShape)
                                        .border(1.dp, palette.ink.copy(alpha = 0.14f), btnShape)
                                        .clickable(role = Role.Button) { onAssign(pos) }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = "${pos.code} · ${pos.labelVi}",
                                        color = palette.ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = boundId?.let { "Đang gán: $it" } ?: "Chưa gán",
                                        color = palette.inkDim,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.action_cancel), color = palette.inkDim)
                    }
                }
            }
        }
    }
}