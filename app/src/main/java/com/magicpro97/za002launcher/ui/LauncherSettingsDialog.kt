package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.CarColor
import com.magicpro97.za002launcher.domain.HomeEditEpoch
import com.magicpro97.za002launcher.domain.HomeEditPermit
import com.magicpro97.za002launcher.domain.HomeEditFocus
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.adas.formatAdasDiagnosticLine
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.AnrDismissService
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.data.NightMode
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.exportCameraCalibration
import com.magicpro97.za002launcher.data.importCameraCalibration
import com.magicpro97.za002launcher.defaultAppNameForQuickSlot
import com.magicpro97.za002launcher.domain.quickapps.defaultPackagesForQuickSlot
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileField
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.di.appEntryPoints
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Dedicated 2-column landscape Launcher Settings dialog tailored for 1600×720 automotive screens:
 * fits all 4 sections on-screen with ZERO scrolling, true 48 dp minimum touch targets, and
 * WCAG AA contrast in both DAY and NIGHT palettes.
 */
@Composable
internal fun LauncherSettingsDialog(
    state: HomeUiState,
    telemetryFlow: StateFlow<TelemetryState>,
    actions: HomeActions,
    onEditPlate: () -> Unit,
    onDismiss: () -> Unit,
    editEpoch: HomeEditEpoch? = null,
    currentEdit: () -> HomeEditEpoch? = { null },
) {
    val palette = LocalLauncherPalette.current
    val entries = LocalContext.current.appEntryPoints()
    val gear = entries.gearSource()
    val reversing by gear.reverseChanges.collectAsStateWithLifecycle(initialValue = gear.reversing)
    if (reversing) {
        // Remove the whole dialog, including its locked fallback, before the OEM handoff.
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val alertSounds = entries.alertSounds()
    val telemetry by telemetryFlow.collectAsStateWithLifecycle()
    val surfaceBg = palette.background
    val cardBg = palette.panel.copy(alpha = 0.72f)
    val borderColor = palette.ink.copy(alpha = 0.14f)
    val parked = state.drivingState == com.magicpro97.za002launcher.domain.DrivingState.PARKED
    if (!parked) {
        DrivingSettingsLockedDialog(telemetry, onDismiss)
        return
    }
    var engineOpen by remember { mutableStateOf(false) }
    if (engineOpen) {
        EngineSoundDialog(onDismiss = { engineOpen = false })
        return
    }
    var updaterOpen by remember { mutableStateOf(false) }
    if (updaterOpen) {
        AppUpdateDialog(onDismiss = { updaterOpen = false })
        return
    }
    var diagnosticSyncOpen by remember { mutableStateOf(false) }
    if (diagnosticSyncOpen) {
        DiagnosticLogSyncDialog(onDismiss = { diagnosticSyncOpen = false })
        return
    }
    var pickingSlot by remember { mutableStateOf<Pair<QuickLaunchSlot, HomeEditPermit>?>(null) }
    val observedSlot = pickingSlot
    val activeSlot = observedSlot?.takeIf { it.second.visible(editEpoch) }
    LaunchedEffect(editEpoch, observedSlot) {
        if (observedSlot != null && activeSlot == null && pickingSlot === observedSlot) {
            observedSlot.second.cancel()
            pickingSlot = null
        }
    }
    var calibratingTurnCamera by remember { mutableStateOf(false) }
    val tilesByPkg = remember(state.tiles) { state.tiles.associateBy { it.packageName } }

    var aligningQuad by remember { mutableStateOf(false) }
    var trimmingQuad by remember { mutableStateOf(false) }
    var editingBody by remember { mutableStateOf(false) }
    if (editingBody) {
        BodyLineEditor(actions) { editingBody = false }
        return
    }
    if (aligningQuad) {
        QuadTileCalibrationEditor(state, telemetryFlow, actions) { aligningQuad = false }
        return
    }
    if (trimmingQuad) {
        QuadTileInsetEditor(state.quadTileInsets, actions.onSetQuadTileInset) { trimmingQuad = false }
        return
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val settingsWindow = rememberEngineForeground(true)
        val settingsFocus = if (settingsWindow.visible) settingsWindow.epoch() else null
        fun newEdit(): Pair<HomeEditPermit, HomeEditFocus>? {
            val epoch = editEpoch ?: return null
            return if (settingsFocus != null && settingsWindow.epoch() == settingsFocus && currentEdit() == epoch) {
                HomeEditPermit(epoch) to HomeEditFocus(settingsFocus, settingsWindow::epoch)
            } else null
        }
        Surface(
            modifier = Modifier
                .width(1140.dp)
                .heightIn(max = 684.dp)
                .border(1.dp, borderColor, RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = surfaceBg,
            contentColor = palette.ink,
        ) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.settings_launcher_title),
                        color = palette.ink,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            stringResource(R.string.action_close),
                            color = palette.accent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                HorizontalDivider(color = borderColor)
                Spacer(Modifier.height(12.dp))

                // 2-column landscape layout with safe independent vertical scroll on small/expanded states.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Left column: Home/Pane + Quad Cam 4-angle mapping + Widgets
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsSection(stringResource(R.string.settings_section_home), cardBg, palette.ink) {
                            Text(stringResource(R.string.settings_night_mode), color = palette.ink)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NightMode.entries.forEach { mode ->
                                    val label = stringResource(when (mode) {
                                        NightMode.AUTO -> R.string.settings_night_auto
                                        NightMode.DAY -> R.string.settings_night_day
                                        NightMode.NIGHT -> R.string.settings_night_night
                                    })
                                    QuadChoiceButton(
                                        label = label,
                                        description = label,
                                        selected = state.nightMode == mode,
                                        enabled = true,
                                        onClick = { actions.onSetNightMode(mode) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        Modifier
                                            .size(10.dp)
                                            .background(
                                                if (state.isDefaultHome) palette.green else palette.amber,
                                                CircleShape,
                                            ),
                                    )
                                    Text(
                                        if (state.isDefaultHome) {
                                            stringResource(R.string.settings_home_default_ok)
                                        } else {
                                            stringResource(R.string.settings_home_default_off)
                                        },
                                        color = palette.ink,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                if (!state.isDefaultHome) {
                                    ActionPill(
                                        label = stringResource(R.string.settings_set_home_btn),
                                        bg = palette.actionFill,
                                        fg = palette.onAccent,
                                        onClick = actions.onRequestDefaultHome,
                                    )
                                }
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PaneChoiceButton(
                                    label = stringResource(R.string.pane_left),
                                    selected = state.targetPane == PaneLaunchMode.LEFT,
                                    onClick = { actions.onSelectPane(PaneLaunchMode.LEFT) },
                                    modifier = Modifier.weight(1f),
                                )
                                PaneChoiceButton(
                                    label = stringResource(R.string.pane_right),
                                    selected = state.targetPane == PaneLaunchMode.RIGHT,
                                    onClick = { actions.onSelectPane(PaneLaunchMode.RIGHT) },
                                    modifier = Modifier.weight(1f),
                                )
                                PaneChoiceButton(
                                    label = stringResource(R.string.pane_fullscreen),
                                    selected = state.targetPane == PaneLaunchMode.FULLSCREEN,
                                    onClick = { actions.onSelectPane(PaneLaunchMode.FULLSCREEN) },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ActionPill(
                                    label = stringResource(R.string.settings_swap_pane),
                                    bg = palette.panel,
                                    fg = palette.ink,
                                    onClick = {
                                        onDismiss()
                                        actions.onSwapPane()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                if (state.activePaneSlot != null) {
                                    ActionPill(
                                        label = stringResource(R.string.settings_close_pane),
                                        bg = palette.danger,
                                        fg = palette.onDanger,
                                        onClick = {
                                            onDismiss()
                                            actions.onClosePane()
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            if (state.activePaneSlot != null) {
                                ActionPill(
                                    label = stringResource(R.string.settings_expand_pane),
                                    bg = palette.green,
                                    fg = inkOn(palette.green),
                                    onClick = {
                                        onDismiss()
                                        actions.onExpandPane()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_return_home_after_boot),
                                checked = state.returnHomeAfterBootEnabled,
                                onToggle = actions.onToggleReturnHomeAfterBoot,
                            )

                            if (state.startupNavigatorEnabled) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(palette.amber.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                                        .border(1.5.dp, palette.amber, RoundedCornerShape(12.dp))
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_startup_navigator_warn),
                                        color = palette.ink,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        lineHeight = 18.sp,
                                    )
                                    ActionPill(
                                        label = stringResource(R.string.settings_open_car_settings),
                                        bg = palette.amber,
                                        fg = inkOn(palette.amber),
                                        onClick = {
                                            onDismiss()
                                            actions.onOpenCarSettings()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            Text(
                                stringResource(R.string.settings_dual_pane_note),
                                color = palette.inkDim,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                            )
                        }

                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(cardBg, RoundedCornerShape(14.dp))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val quadEnabled = state.adasCameraFeedMode == CameraFeedMode.QUAD_2X2
                            CameraCalibrationActions()
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    stringResource(R.string.settings_section_quad_cam),
                                    color = palette.ink,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row(
                                    Modifier
                                        .heightIn(min = 48.dp)
                                        .alpha(if (quadEnabled) 1f else 0.45f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(
                                            enabled = quadEnabled,
                                            role = Role.Switch,
                                            onClick = actions.onToggleAdasSurround,
                                        )
                                        .padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.settings_adas_surround),
                                        color = palette.ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Switch(
                                        checked = state.adasSurroundEnabled,
                                        enabled = quadEnabled,
                                        onCheckedChange = { actions.onToggleAdasSurround() },
                                    )
                                }
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PaneChoiceButton(
                                    label = stringResource(R.string.settings_cam_feed_quad),
                                    selected = state.adasCameraFeedMode == CameraFeedMode.QUAD_2X2,
                                    onClick = { actions.onSetAdasCameraFeedMode(CameraFeedMode.QUAD_2X2) },
                                    modifier = Modifier.weight(1f),
                                )
                                PaneChoiceButton(
                                    label = stringResource(R.string.settings_cam_feed_single),
                                    selected = state.adasCameraFeedMode == CameraFeedMode.SINGLE_FULL,
                                    onClick = { actions.onSetAdasCameraFeedMode(CameraFeedMode.SINGLE_FULL) },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            val cameraPreviewBridge = LocalContext.current.appEntryPoints().cameraPreviewBridge()
                            val quadConfig by cameraPreviewBridge.quadConfigFlow.collectAsStateWithLifecycle()
                            val frontSlot = quadConfig.cameraMap.slot(CameraViewAngle.FRONT)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { aligningQuad = true }, enabled = quadEnabled) {
                                    Text(stringResource(R.string.settings_cam_quad_insets))
                                }
                                TextButton(onClick = { trimmingQuad = true }, enabled = quadEnabled) {
                                    Text(stringResource(R.string.settings_cam_quad_trim))
                                }
                                TextButton(onClick = { editingBody = true }, enabled = quadEnabled) {
                                    Text(stringResource(R.string.body_line))
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    stringResource(R.string.settings_cam_front_label),
                                    color = palette.inkDim,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                TextButton(
                                    onClick = actions.onResetQuadCameraOrder,
                                    enabled = quadEnabled,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.settings_cam_quad_reset),
                                        color = if (quadEnabled) palette.accent else palette.inkDim,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            // AR Cam: dropdown (Cam 0–3) + -90°/+90° + Lật H/V — synced with CameraMap.
                            var arCamDropdownOpen by remember { mutableStateOf(false) }
                            val arCamIndex = frontSlot.quadrant
                            val arRotDeg = frontSlot.rotationDeg
                            Row(
                                Modifier.fillMaxWidth().alpha(if (quadEnabled) 1f else 0.4f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.adas_cam_angle_front),
                                    color = palette.ink,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.width(52.dp),
                                )
                                Box {
                                    TextButton(
                                        onClick = { if (quadEnabled) arCamDropdownOpen = true },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text("Cam $arCamIndex ▾", color = palette.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                    DropdownMenu(
                                        expanded = arCamDropdownOpen,
                                        onDismissRequest = { arCamDropdownOpen = false },
                                    ) {
                                        (0..3).forEach { idx ->
                                            DropdownMenuItem(
                                                text = { Text("Cam $idx") },
                                                onClick = {
                                                    actions.onSetQuadAngleQuadrant(
                                                        CameraViewAngle.FRONT,
                                                        CameraQuadrant.fromIndex(idx),
                                                    )
                                                    arCamDropdownOpen = false
                                                },
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                QuadOrientationButton(
                                    label = stringResource(R.string.settings_cam_rot_ccw),
                                    description = stringResource(R.string.cd_cam_quad_rotate, stringResource(R.string.adas_cam_angle_front), arRotDeg),
                                    active = false,
                                    enabled = quadEnabled,
                                    onClick = { actions.onCycleQuadAngleRotationCCW(CameraViewAngle.FRONT) },
                                    modifier = Modifier.width(52.dp),
                                )
                                QuadOrientationButton(
                                    label = "${arRotDeg}°",
                                    description = stringResource(R.string.cd_cam_quad_rotate, stringResource(R.string.adas_cam_angle_front), arRotDeg),
                                    active = false,
                                    enabled = quadEnabled,
                                    onClick = { actions.onCycleQuadAngleRotation(CameraViewAngle.FRONT) },
                                    modifier = Modifier.width(56.dp),
                                )
                                QuadOrientationButton(
                                    label = "↔",
                                    description = stringResource(R.string.cd_cam_quad_flip_h, stringResource(R.string.adas_cam_angle_front)),
                                    active = frontSlot.flipX,
                                    enabled = quadEnabled,
                                    onClick = { actions.onToggleCameraFlipX(CameraViewAngle.FRONT) },
                                    modifier = Modifier.width(48.dp),
                                )
                                QuadOrientationButton(
                                    label = "↕",
                                    description = stringResource(R.string.cd_cam_quad_flip_v, stringResource(R.string.adas_cam_angle_front)),
                                    active = frontSlot.flipY,
                                    enabled = quadEnabled,
                                    onClick = { actions.onToggleCameraFlipY(CameraViewAngle.FRONT) },
                                    modifier = Modifier.width(48.dp),
                                )
                            }

                            QuadAngleMapRow(
                                angleLabel = stringResource(R.string.adas_cam_angle_rear),
                                selectedQuadrant = CameraQuadrant.fromIndex(quadConfig.cameraMap.quadrantOf(CameraViewAngle.REAR)),
                                rotationDeg = quadConfig.cameraMap.rotationOf(CameraViewAngle.REAR),
                                flipX = quadConfig.cameraMap.flipXOf(CameraViewAngle.REAR),
                                flipY = quadConfig.cameraMap.flipYOf(CameraViewAngle.REAR),
                                enabled = quadEnabled,
                                onSelect = { q -> actions.onSetQuadAngleQuadrant(CameraViewAngle.REAR, q) },
                                onCycleRotation = { actions.onCycleQuadAngleRotation(CameraViewAngle.REAR) },
                                onToggleFlipX = { actions.onToggleCameraFlipX(CameraViewAngle.REAR) },
                                onToggleFlipY = { actions.onToggleCameraFlipY(CameraViewAngle.REAR) },
                            )
                            QuadAngleMapRow(
                                angleLabel = stringResource(R.string.adas_cam_angle_left),
                                selectedQuadrant = CameraQuadrant.fromIndex(quadConfig.cameraMap.quadrantOf(CameraViewAngle.LEFT)),
                                rotationDeg = quadConfig.cameraMap.rotationOf(CameraViewAngle.LEFT),
                                flipX = quadConfig.cameraMap.flipXOf(CameraViewAngle.LEFT),
                                flipY = quadConfig.cameraMap.flipYOf(CameraViewAngle.LEFT),
                                enabled = quadEnabled,
                                onSelect = { q -> actions.onSetQuadAngleQuadrant(CameraViewAngle.LEFT, q) },
                                onCycleRotation = { actions.onCycleQuadAngleRotation(CameraViewAngle.LEFT) },
                                onToggleFlipX = { actions.onToggleCameraFlipX(CameraViewAngle.LEFT) },
                                onToggleFlipY = { actions.onToggleCameraFlipY(CameraViewAngle.LEFT) },
                            )
                            QuadAngleMapRow(
                                angleLabel = stringResource(R.string.adas_cam_angle_right),
                                selectedQuadrant = CameraQuadrant.fromIndex(quadConfig.cameraMap.quadrantOf(CameraViewAngle.RIGHT)),
                                rotationDeg = quadConfig.cameraMap.rotationOf(CameraViewAngle.RIGHT),
                                flipX = quadConfig.cameraMap.flipXOf(CameraViewAngle.RIGHT),
                                flipY = quadConfig.cameraMap.flipYOf(CameraViewAngle.RIGHT),
                                enabled = quadEnabled,
                                onSelect = { q -> actions.onSetQuadAngleQuadrant(CameraViewAngle.RIGHT, q) },
                                onCycleRotation = { actions.onCycleQuadAngleRotation(CameraViewAngle.RIGHT) },
                                onToggleFlipX = { actions.onToggleCameraFlipX(CameraViewAngle.RIGHT) },
                                onToggleFlipY = { actions.onToggleCameraFlipY(CameraViewAngle.RIGHT) },
                            )
                        }

                        SettingsSection(stringResource(R.string.settings_section_quick_apps), cardBg, palette.ink) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_quick_apps_hint),
                                    color = palette.inkDim,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { newEdit()?.let { (permit, focus) -> actions.onResetQuickApps(permit, focus) } },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_quick_apps_reset),
                                        color = palette.accent,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            QuickLaunchSlot.entries.forEach { slot ->
                                val customPkg = state.quickApps.customPackageFor(slot)
                                val customEntry = customPkg?.let { tilesByPkg[it] }
                                val defaultEntry = defaultPackagesForQuickSlot(slot).firstNotNullOfOrNull { tilesByPkg[it] }
                                val displayEntry = customEntry ?: defaultEntry
                                val isDefault = customEntry == null
                                val appTitle = buildString {
                                    append(displayEntry?.label ?: defaultAppNameForQuickSlot(slot))
                                    if (isDefault) {
                                        append(" ")
                                        append(stringResource(R.string.settings_quick_default_tag))
                                    }
                                }
                                QuickSlotConfigRow(
                                    slot = slot,
                                    appTitle = appTitle,
                                    iconEntry = displayEntry,
                                    isFullscreen = state.quickApps.isFullscreen(slot),
                                    onToggleFullscreen = { newEdit()?.let { (permit, focus) -> actions.onToggleQuickSlotFullscreen(permit, focus, slot) } },
                                    onPickApp = { if (activeSlot == null) newEdit()?.let { pickingSlot = slot to it.first } },
                                )
                            }
                        }

                        SettingsSection(stringResource(R.string.settings_section_widgets), cardBg, palette.ink) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                SettingsSwitchRow(
                                    label = stringResource(R.string.settings_widget_media),
                                    checked = state.showMedia,
                                    onToggle = actions.onToggleMedia,
                                    modifier = Modifier.weight(1f),
                                )
                                SettingsSwitchRow(
                                    label = stringResource(R.string.settings_widget_calendar),
                                    checked = state.showCalendar,
                                    onToggle = actions.onToggleCalendar,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (state.mediaNow.needsGrant) {
                                ActionPill(
                                    label = stringResource(R.string.media_grant_prompt),
                                    bg = palette.actionFill,
                                    fg = palette.onAccent,
                                    onClick = {
                                        onDismiss()
                                        actions.onGrantMedia()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    // Right column: VF3 Car & ADAS + System & USB-CAN diagnostics
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsSection(stringResource(R.string.settings_section_car), cardBg, palette.ink) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "${stringResource(R.string.settings_edit_plate)}: ${state.plate}",
                                    color = palette.ink,
                                    fontSize = 15.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                ActionPill(
                                    label = stringResource(R.string.settings_edit_plate),
                                    bg = palette.actionFill,
                                    fg = palette.onAccent,
                                    onClick = {
                                        onDismiss()
                                        onEditPlate()
                                    },
                                )
                            }

                            // 48×48 dp automotive touch targets for car color selection with TalkBack semantics.
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CarColor.entries.forEach { color ->
                                    val isChosen = color == state.carColor
                                    val colorDesc = stringResource(R.string.cd_car_color, color.label)
                                    Box(
                                        Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.RadioButton) { actions.onColor(color.id) }
                                            .semantics {
                                                contentDescription = colorDesc
                                                selected = isChosen
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(color.swatch, CircleShape)
                                                .border(
                                                    if (isChosen) 3.dp else 1.5.dp,
                                                    if (isChosen) palette.ink else borderColor,
                                                    CircleShape,
                                                ),
                                        )
                                    }
                                }
                            }

                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_bubble_360),
                                checked = state.showBubble,
                                onToggle = actions.onToggleBubble,
                            )
                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_adas_toggle),
                                checked = state.adasActive,
                                onToggle = {
                                    if (!state.adasActive) onDismiss()
                                    actions.onToggleAdas()
                                },
                            )
                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_adas_audio_alert),
                                checked = state.adasAudioAlert,
                                onToggle = actions.onToggleAdasAudio,
                            )
                            ActionPill(
                                label = stringResource(R.string.settings_test_alert_sound),
                                bg = palette.panel,
                                fg = palette.ink,
                                onClick = alertSounds::test,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_lead_reminder),
                                checked = state.leadReminder,
                                onToggle = actions.onToggleLeadReminder,
                            )
                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_turn_signal_cam),
                                checked = state.turnSignalCamEnabled,
                                onToggle = actions.onToggleTurnSignalCam,
                            )
                            ActionPill(
                                label = stringResource(R.string.turn_cam_calibration),
                                bg = palette.panel,
                                fg = palette.ink,
                                onClick = { calibratingTurnCamera = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_replace_stock_360),
                                checked = state.replaceStock360Enabled,
                                onToggle = actions.onToggleReplaceStock360,
                            )
                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_auto_360_hazard),
                                checked = state.autoOpen360OnHazard,
                                onToggle = actions.onToggleAutoOpen360OnHazard,
                            )
                            SettingsSwitchRow(
                                label = stringResource(R.string.settings_auto_360_reverse),
                                checked = state.autoOpen360OnReverse,
                                onToggle = actions.onToggleAutoOpen360OnReverse,
                            )
                            if (!state.canDrawOverlays) {
                                ActionPill(
                                    label = stringResource(R.string.settings_overlay_perm_warn),
                                    bg = palette.amber,
                                    fg = inkOn(palette.amber),
                                    onClick = {
                                        onDismiss()
                                        actions.onRequestOverlayPermission()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PaneChoiceButton(
                                    label = stringResource(R.string.adas_mode_ar),
                                    selected = state.adasViewMode == AdasViewMode.AR,
                                    onClick = { actions.onSetAdasViewMode(AdasViewMode.AR) },
                                    modifier = Modifier.weight(1f),
                                )
                                PaneChoiceButton(
                                    label = stringResource(R.string.adas_mode_sim),
                                    selected = state.adasViewMode == AdasViewMode.SIMULATION,
                                    onClick = { actions.onSetAdasViewMode(AdasViewMode.SIMULATION) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            AdasDiagnosticStatusLine(speedLimit = state.speedLimit)
                        }

                        SettingsSection(stringResource(R.string.settings_section_system), cardBg, palette.ink) {
                            val usb = telemetry.usbCanStatus
                            val dotColor = when {
                                telemetry.usbCanLive -> palette.green
                                usb.targetVidPid != null && !usb.hasPermission -> palette.amber
                                usb.connected -> palette.info
                                else -> palette.inkDim
                            }
                            val ageSec = if (usb.lastFrameAtMs > 0L) {
                                ((SystemClock.elapsedRealtime() - usb.lastFrameAtMs) / 1_000L).coerceAtLeast(0L)
                            } else {
                                0L
                            }
                            val diagText = when {
                                telemetry.usbCanLive || usb.framesReceived > 0L -> stringResource(
                                    R.string.settings_can_diag_live,
                                    usb.targetVidPid ?: "USB",
                                    usb.framesReceived,
                                    ageSec,
                                )
                                usb.targetVidPid != null && !usb.hasPermission -> stringResource(
                                    R.string.settings_can_diag_no_perm,
                                    usb.targetVidPid,
                                )
                                usb.targetVidPid != null -> stringResource(
                                    R.string.settings_can_diag_waiting,
                                    usb.targetVidPid,
                                )
                                else -> stringResource(
                                    R.string.settings_can_diag_absent,
                                    usb.detectedDevices,
                                    usb.lastError ?: stringResource(R.string.settings_can_gps_only),
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(10.dp)
                                        .background(dotColor, CircleShape),
                                )
                                Text(
                                    diagText,
                                    color = palette.ink,
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ActionPill(
                                label = stringResource(R.string.settings_can_reconnect),
                                bg = palette.actionFill,
                                fg = palette.onAccent,
                                onClick = actions.onReconnectUsbCan,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TailscaleRow()
                            ActionPill(
                                label = stringResource(R.string.log_sync_title),
                                bg = palette.panel,
                                fg = palette.ink,
                                onClick = { diagnosticSyncOpen = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            ActionPill(
                                label = stringResource(R.string.update_title),
                                bg = palette.panel,
                                fg = palette.ink,
                                onClick = { updaterOpen = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            AnrServiceSetting()
                            ActionPill(
                                label = stringResource(R.string.engine_sound_title),
                                bg = palette.panel,
                                fg = palette.ink,
                                onClick = { if (entries.engineControlsOwner().parked()) engineOpen = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ActionPill(
                                    label = stringResource(R.string.settings_android_system),
                                    bg = palette.panel,
                                    fg = palette.ink,
                                    onClick = {
                                        onDismiss()
                                        actions.onOpenSystemSettings()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                ActionPill(
                                    label = stringResource(R.string.settings_sound_eq),
                                    bg = palette.panel,
                                    fg = palette.ink,
                                    onClick = {
                                        onDismiss()
                                        actions.onRail(Rail.SOUND)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (calibratingTurnCamera) {
        LaunchedEffect(telemetry.gear) {
            // The in-app reverse fallback sits behind Settings when overlay permission is denied.
            if (telemetry.gear == "R") onDismiss()
        }
        TurnCameraCalibrationDialog(
            drivingState = state.drivingState,
            telemetry = telemetry,
            actions = actions,
        ) {
            calibratingTurnCamera = false
        }
    }
    if (activeSlot != null) {
        val (slot, permit) = activeSlot
        DisposableEffect(permit) { onDispose { permit.cancel() } }
        QuickAppPickerDialog(
            slot = slot,
            currentCustomPkg = state.quickApps.customPackageFor(slot),
            tiles = state.tiles,
            authorized = { permit.active(currentEdit()) },
            onSelectPackage = { pkg, focus ->
                if (pickingSlot?.second === permit && permit.active(currentEdit())) {
                    actions.onSetQuickSlotPackage(permit, focus, slot, pkg) {
                        if (pickingSlot?.second === permit) pickingSlot = null
                    }
                }
            },
            onDismiss = { permit.cancel(); if (pickingSlot?.second === permit) pickingSlot = null },
        )
    }
}

/**
 * Compact live ADAS diagnostic line (isolated subscription to `DetectionBus` frames so frame ticks
 * never recompose the rest of the Settings dialog).
 */
@Composable
internal fun DrivingSettingsLockedDialog(telemetry: TelemetryState, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.driving_settings_locked)) },
        text = {
            Column {
                Text(stringResource(R.string.driving_settings_park))
                Text("${telemetry.gear ?: "\u2014"}  \u00b7  ${telemetry.displaySpeed ?: "\u2014"} ${stringResource(R.string.unit_kmh)}")
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
private fun AnrServiceSetting() {
    val context = LocalContext.current
    val palette = LocalLauncherPalette.current
    var enabled by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        val service = ComponentName(context, AnrDismissService::class.java)
        enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == service }
        onPauseOrDispose { }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.anr_service_title), color = palette.ink, fontSize = 15.sp)
            Text(stringResource(R.string.anr_service_description), color = palette.inkDim, fontSize = 13.sp)
        }
        Text(
            stringResource(if (enabled) R.string.anr_enabled else R.string.anr_disabled),
            color = if (enabled) palette.green else palette.inkDim,
            fontSize = 13.sp,
        )
        ActionPill(
            label = stringResource(R.string.anr_open_settings),
            bg = palette.panel,
            fg = palette.ink,
            onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { Toast.makeText(context, R.string.anr_settings_unavailable, Toast.LENGTH_SHORT).show() }
            },
        )
    }
}

@Composable
private fun AdasDiagnosticStatusLine(speedLimit: Int?) {
    val palette = LocalLauncherPalette.current
    val detectionBus = LocalContext.current.appEntryPoints().detectionBus()
    val frame by detectionBus.frames.collectAsStateWithLifecycle()
    val summary = formatAdasDiagnosticLine(frame, speedLimit)
    Text(
        text = summary,
        color = palette.inkDim,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.background.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun CameraCalibrationActions() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun transfer(operation: suspend () -> String) {
        busy = true
        scope.launch {
            try {
                Toast.makeText(context, operation(), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, R.string.settings_calibration_error, Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer {
            context.exportCameraCalibration(uri)
            resources.getString(R.string.settings_calibration_exported)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer {
            resources.getString(R.string.settings_calibration_imported, context.importCameraCalibration(uri))
        }
    }
    Row {
        TextButton(onClick = { export.launch("za002-camera-calibration.json") }, enabled = !busy) {
            Text(stringResource(R.string.settings_calibration_export))
        }
        TextButton(onClick = { open.launch(arrayOf("application/json")) }, enabled = !busy) {
            Text(stringResource(R.string.settings_calibration_import))
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    cardBg: Color,
    titleInk: Color,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(cardBg, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = titleInk, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Switch, onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            color = palette.ink,
            fontSize = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@Composable
private fun QuadAngleMapRow(
    angleLabel: String,
    selectedQuadrant: CameraQuadrant,
    rotationDeg: Int,
    flipX: Boolean,
    flipY: Boolean,
    enabled: Boolean,
    onSelect: (CameraQuadrant) -> Unit,
    onCycleRotation: () -> Unit,
    onToggleFlipX: () -> Unit,
    onToggleFlipY: () -> Unit,
) {
    val palette = LocalLauncherPalette.current
    val rotDesc = stringResource(R.string.cd_cam_quad_rotate, angleLabel, rotationDeg)
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = angleLabel,
            color = palette.ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.width(50.dp),
        )
        QuadChoiceButton(
            label = stringResource(R.string.settings_cam_quad_tl),
            description = stringResource(R.string.cd_cam_quad_assign, angleLabel, stringResource(R.string.settings_cam_quad_tl)),
            selected = selectedQuadrant == CameraQuadrant.TOP_LEFT,
            enabled = enabled,
            onClick = { onSelect(CameraQuadrant.TOP_LEFT) },
            modifier = Modifier.weight(1f),
        )
        QuadChoiceButton(
            label = stringResource(R.string.settings_cam_quad_tr),
            description = stringResource(R.string.cd_cam_quad_assign, angleLabel, stringResource(R.string.settings_cam_quad_tr)),
            selected = selectedQuadrant == CameraQuadrant.TOP_RIGHT,
            enabled = enabled,
            onClick = { onSelect(CameraQuadrant.TOP_RIGHT) },
            modifier = Modifier.weight(1f),
        )
        QuadChoiceButton(
            label = stringResource(R.string.settings_cam_quad_bl),
            description = stringResource(R.string.cd_cam_quad_assign, angleLabel, stringResource(R.string.settings_cam_quad_bl)),
            selected = selectedQuadrant == CameraQuadrant.BOTTOM_LEFT,
            enabled = enabled,
            onClick = { onSelect(CameraQuadrant.BOTTOM_LEFT) },
            modifier = Modifier.weight(1f),
        )
        QuadChoiceButton(
            label = stringResource(R.string.settings_cam_quad_br),
            description = stringResource(R.string.cd_cam_quad_assign, angleLabel, stringResource(R.string.settings_cam_quad_br)),
            selected = selectedQuadrant == CameraQuadrant.BOTTOM_RIGHT,
            enabled = enabled,
            onClick = { onSelect(CameraQuadrant.BOTTOM_RIGHT) },
            modifier = Modifier.weight(1f),
        )
        QuadOrientationButton(
            label = "${rotationDeg}°",
            description = rotDesc,
            active = false,
            enabled = enabled,
            onClick = onCycleRotation,
            modifier = Modifier.width(56.dp),
        )
        QuadOrientationButton(
            label = "↔",
            description = stringResource(R.string.cd_cam_quad_flip_h, angleLabel),
            active = flipX,
            enabled = enabled,
            onClick = onToggleFlipX,
            modifier = Modifier.width(48.dp),
        )
        QuadOrientationButton(
            label = "↕",
            description = stringResource(R.string.cd_cam_quad_flip_v, angleLabel),
            active = flipY,
            enabled = enabled,
            onClick = onToggleFlipY,
            modifier = Modifier.width(48.dp),
        )
    }
}

@Composable
private fun QuadOrientationButton(
    label: String,
    description: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(if (active) palette.actionFill else palette.panel, shape)
            .border(1.dp, if (active) palette.actionFill else palette.accent.copy(alpha = 0.65f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active) palette.onAccent else palette.ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun QuadTileCalibrationEditor(
    state: HomeUiState,
    telemetryFlow: StateFlow<TelemetryState>,
    actions: HomeActions,
    onClose: () -> Unit,
) {
    val palette = LocalLauncherPalette.current
    val cameraPreviewBridge = LocalContext.current.appEntryPoints().cameraPreviewBridge()
    val config by cameraPreviewBridge.quadConfigFlow.collectAsStateWithLifecycle()
    val noSpeed = remember { flowOf<Int?>(null) }
    var expanded by remember { mutableStateOf<CameraViewAngle?>(null) }
    DisposableEffect(Unit) {
        cameraPreviewBridge.quadCalibrationPreviewOpen = true
        onDispose { cameraPreviewBridge.quadCalibrationPreviewOpen = false }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.width(520.dp).height(684.dp),
            shape = RoundedCornerShape(16.dp),
            color = palette.background,
            contentColor = palette.ink,
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_cam_quad_insets), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
                }
                Text(stringResource(R.string.settings_cam_quad_fine_hint), color = palette.inkDim)
                CarCenteredQuadViewport(
                    carColor = state.carColor,
                    speedFlow = noSpeed,
                    speedLimit = null,
                    telemetryFlow = telemetryFlow,
                    config = config,
                    insets = state.quadTileInsets,
                    calibrations = state.quadTileCalibrations,
                    onOpenCamera360 = null,
                    // Match the Home pane's aspect so ContentScale.Crop shows the same seam.
                    modifier = Modifier.height(204.dp).aspectRatio(QUAD_HOME_ASPECT_RATIO).align(Alignment.CenterHorizontally),
                )
                if (!state.adasEnabled) {
                    Text(stringResource(R.string.settings_cam_quad_preview_hint), color = palette.inkDim)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    for (angle in QuadTileCalibration.slots) {
                        val tile = state.quadTileCalibrations.getValue(angle)
                        val slot = config.cameraMap.slot(angle)
                        val isExpanded = expanded == angle
                        val expansion = stringResource(
                            if (isExpanded) R.string.settings_cam_quad_expanded else R.string.settings_cam_quad_collapsed,
                        )
                        val angleName = stringResource(cameraAngleLabel(angle))
                        val orientSummary = buildString {
                            append("Cam ${slot.quadrant} · ${slot.rotationDeg}°")
                            if (slot.flipX) append(" · ↔")
                            if (slot.flipY) append(" · ↕")
                        }
                        HorizontalDivider()
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { expanded = if (isExpanded) null else angle }
                                .semantics {
                                    stateDescription = expansion
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("$angleName · $orientSummary", fontWeight = FontWeight.SemiBold)
                            Text(if (isExpanded) "▴" else "▾")
                        }
                        if (isExpanded) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                QuadOrientationButton(
                                    label = stringResource(R.string.settings_cam_rot_ccw),
                                    description = stringResource(R.string.cd_cam_quad_rotate, angleName, slot.rotationDeg),
                                    active = false,
                                    enabled = true,
                                    onClick = { actions.onCycleQuadAngleRotationCCW(angle) },
                                    modifier = Modifier.weight(1f),
                                )
                                QuadOrientationButton(
                                    label = stringResource(R.string.settings_cam_rot_cw),
                                    description = stringResource(R.string.cd_cam_quad_rotate, angleName, slot.rotationDeg),
                                    active = false,
                                    enabled = true,
                                    onClick = { actions.onCycleQuadAngleRotation(angle) },
                                    modifier = Modifier.weight(1f),
                                )
                                QuadOrientationButton(
                                    label = stringResource(R.string.settings_cam_flip_h),
                                    description = stringResource(R.string.cd_cam_quad_flip_h, angleName),
                                    active = slot.flipX,
                                    enabled = true,
                                    onClick = { actions.onToggleCameraFlipX(angle) },
                                    modifier = Modifier.weight(1.25f),
                                )
                                QuadOrientationButton(
                                    label = stringResource(R.string.settings_cam_flip_v),
                                    description = stringResource(R.string.cd_cam_quad_flip_v, angleName),
                                    active = slot.flipY,
                                    enabled = true,
                                    onClick = { actions.onToggleCameraFlipY(angle) },
                                    modifier = Modifier.weight(1.15f),
                                )
                            }
                            QuadCalibrationSlider(R.string.settings_cam_quad_scale, QuadTileField.SCALE, tile) { value ->
                                actions.onUpdateQuadTileCalibration(angle) { it.copy(scale = value) }
                            }
                            QuadCalibrationSlider(R.string.settings_cam_quad_rotation, QuadTileField.ROTATION, tile) { value ->
                                actions.onUpdateQuadTileCalibration(angle) { it.copy(rotDeg = value) }
                            }
                            QuadCalibrationSlider(R.string.settings_cam_quad_dx, QuadTileField.X, tile) { value ->
                                actions.onUpdateQuadTileCalibration(angle) { it.copy(dx = value) }
                            }
                            QuadCalibrationSlider(R.string.settings_cam_quad_dy, QuadTileField.Y, tile) { value ->
                                actions.onUpdateQuadTileCalibration(angle) { it.copy(dy = value) }
                            }
                            TextButton(
                                onClick = { actions.onUpdateQuadTileCalibration(angle) { QuadTileCalibration.IDENTITY } },
                                enabled = tile != QuadTileCalibration.IDENTITY,
                            ) { Text(stringResource(R.string.settings_cam_quad_reset_tile)) }
                        }
                    }
                }
                TextButton(
                    onClick = actions.onResetQuadTileCalibrations,
                    enabled = state.quadTileCalibrations.values.any { it != QuadTileCalibration.IDENTITY },
                ) { Text(stringResource(R.string.settings_cam_quad_reset_all)) }
            }
        }
    }
}

@Composable
private fun QuadCalibrationSlider(labelRes: Int, field: QuadTileField, tile: QuadTileCalibration, onChange: (Float) -> Unit) {
    val value = field.get(tile)
    val label = stringResource(labelRes)
    val display = when (field) {
        QuadTileField.SCALE -> stringResource(R.string.settings_cam_quad_scale_value, value)
        QuadTileField.ROTATION -> stringResource(R.string.settings_cam_quad_rotation_value, value)
        QuadTileField.X, QuadTileField.Y -> stringResource(R.string.settings_cam_quad_offset_value, value * 100)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("$label: $display", Modifier.width(156.dp))
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = field.range,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
        )
    }
}

@Composable
private fun QuadTileInsetEditor(
    insets: Map<CameraQuadrant, QuadTileInset>,
    onChange: (CameraQuadrant, QuadTileInset) -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalLauncherPalette.current
    val cameraPreviewBridge = LocalContext.current.appEntryPoints().cameraPreviewBridge()
    val config by cameraPreviewBridge.quadConfigFlow.collectAsStateWithLifecycle()
    var quadrant by remember { mutableStateOf(CameraQuadrant.TOP_LEFT) }
    val inset = insets[quadrant] ?: QuadTileInset.NONE
    Box(Modifier.fillMaxSize()) {
        Popup(
            alignment = Alignment.CenterEnd,
            onDismissRequest = onClose,
            properties = PopupProperties(focusable = true),
        ) {
            Surface(
                modifier = Modifier.padding(12.dp).width(380.dp),
                shape = RoundedCornerShape(16.dp),
                color = palette.background,
                contentColor = palette.ink,
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text(stringResource(R.string.settings_cam_quad_trim), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.settings_cam_quad_insets_hint), color = palette.inkDim)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CameraQuadrant.entries.forEach { slot ->
                            val assigned = stringResource(cameraAngleLabel(config.cameraMap.angleOf(slot.index)))
                            val slotLabel = stringResource(R.string.settings_cam_quad_insets_slot, slot.index)
                            QuadChoiceButton(
                                label = "$slotLabel · $assigned",
                                description = "$slotLabel $assigned",
                                selected = slot == quadrant,
                                enabled = true,
                                onClick = { quadrant = slot },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    QuadInsetEdge(R.string.settings_cam_quad_insets_left, inset.left) { onChange(quadrant, inset.copy(left = it)) }
                    QuadInsetEdge(R.string.settings_cam_quad_insets_top, inset.top) { onChange(quadrant, inset.copy(top = it)) }
                    QuadInsetEdge(R.string.settings_cam_quad_insets_right, inset.right) { onChange(quadrant, inset.copy(right = it)) }
                    QuadInsetEdge(R.string.settings_cam_quad_insets_bottom, inset.bottom) { onChange(quadrant, inset.copy(bottom = it)) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { onChange(quadrant, QuadTileInset.NONE) }, enabled = inset != QuadTileInset.NONE) {
                            Text(stringResource(R.string.settings_cam_quad_reset))
                        }
                        TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuadInsetEdge(labelRes: Int, percent: Int, onChange: (Int) -> Unit) {
    val edge = stringResource(labelRes)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("$edge: $percent%", Modifier.weight(1f))
        for (delta in listOf(-5, 5)) {
            val next = (percent + delta).coerceIn(0, QuadTileInset.MAX_PERCENT)
            val symbol = if (delta < 0) "−" else "+"
            TextButton(
                onClick = { onChange(next) },
                enabled = next != percent,
                modifier = Modifier.semantics { contentDescription = "$edge $symbol" },
            ) { Text(symbol) }
        }
    }
}

@Composable
private fun QuadChoiceButton(
    label: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(if (selected) palette.actionFill else palette.background.copy(alpha = 0.6f), shape)
            .border(1.dp, if (selected) palette.actionFill else palette.ink.copy(alpha = 0.16f), shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) palette.onAccent else palette.ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PaneChoiceButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(if (selected) palette.actionFill else palette.background.copy(alpha = 0.6f), shape)
            .border(1.dp, if (selected) palette.actionFill else palette.ink.copy(alpha = 0.16f), shape)
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) palette.onAccent else palette.ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ActionPill(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(bg, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

private fun railForQuickSlot(slot: QuickLaunchSlot): Rail = when (slot) {
    QuickLaunchSlot.NAV -> Rail.MAP
    QuickLaunchSlot.MEDIA1 -> Rail.YOUTUBE
    QuickLaunchSlot.BROWSER -> Rail.CHROME
    QuickLaunchSlot.AUDIO -> Rail.SOUND
    QuickLaunchSlot.VOICE -> Rail.VOICE
    QuickLaunchSlot.RADIO -> Rail.RADIO
}

@Composable
private fun QuickSlotConfigRow(
    slot: QuickLaunchSlot,
    appTitle: String,
    iconEntry: AppEntry?,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onPickApp: () -> Unit,
) {
    val palette = LocalLauncherPalette.current
    val modeShape = RoundedCornerShape(12.dp)
    val railItem = railForQuickSlot(slot)
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.background.copy(alpha = 0.50f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val bmp = iconEntry?.iconBitmap?.let { remember(it) { it.asImageBitmap() } }
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
        } else {
            Box(
                Modifier
                    .size(34.dp)
                    .drawBehind { glyph(railItem, palette.ink, palette.background, palette.accent) },
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = slot.label,
                color = palette.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = appTitle,
                color = palette.inkDim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .height(48.dp)
                .clip(modeShape)
                .background(if (isFullscreen) palette.green else palette.panel, modeShape)
                .border(1.dp, if (isFullscreen) palette.green else palette.ink.copy(alpha = 0.16f), modeShape)
                .clickable(role = Role.Switch, onClick = onToggleFullscreen)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(
                    if (isFullscreen) R.string.settings_quick_mode_full else R.string.settings_quick_mode_pane,
                ),
                color = if (isFullscreen) inkOn(palette.green) else palette.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Box(
            Modifier
                .height(48.dp)
                .clip(modeShape)
                .background(palette.actionFill, modeShape)
                .clickable(role = Role.Button, onClick = onPickApp)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.settings_quick_change_app),
                color = palette.onAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

/**
 * Shared automotive Quick-App Picker dialog (reuses already-cached [tiles] from [HomeViewModel] —
 * zero new `PackageManager` IPC and zero main-thread icon decoding).
 */
@Composable
internal fun QuickAppPickerDialog(
    slot: QuickLaunchSlot,
    currentCustomPkg: String?,
    tiles: List<AppEntry>,
    onSelectPackage: (String?, HomeEditFocus) -> Unit,
    onDismiss: () -> Unit,
    authorized: () -> Boolean = { false },
) {
    val palette = LocalLauncherPalette.current
    val borderColor = palette.ink.copy(alpha = 0.16f)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val dialogWindow = rememberEngineForeground(true, onLoss = onDismiss)
        val dialogFocus = if (dialogWindow.visible) dialogWindow.epoch() else null
        fun select(pkg: String?) {
            if (dialogFocus != null && dialogWindow.epoch() == dialogFocus && authorized()) {
                onSelectPackage(pkg, HomeEditFocus(dialogFocus, dialogWindow::epoch))
            }
        }
        Surface(
            modifier = Modifier
                .width(760.dp)
                .heightIn(max = 600.dp)
                .border(1.dp, borderColor, RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = palette.background,
            contentColor = palette.ink,
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.quick_picker_title, slot.label),
                        color = palette.ink,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_close),
                            color = palette.accent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                HorizontalDivider(color = borderColor)
                Spacer(Modifier.height(10.dp))

                // Top "Mặc định hệ thống" reset choice (>= 56 dp automotive target)
                val defSelected = currentCustomPkg == null
                val defShape = RoundedCornerShape(14.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(defShape)
                        .background(if (defSelected) palette.actionFill else palette.panel, defShape)
                        .border(1.dp, if (defSelected) palette.actionFill else borderColor, defShape)
                        .clickable(role = Role.RadioButton) { select(null) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${stringResource(R.string.quick_picker_system_default)} (${defaultAppNameForQuickSlot(slot)})",
                        color = if (defSelected) palette.onAccent else palette.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(12.dp))

                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                ) {
                    items(tiles, key = { it.packageName }) { entry ->
                        val isChosen = currentCustomPkg == entry.packageName
                        val tileShape = RoundedCornerShape(14.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clip(tileShape)
                                .background(if (isChosen) palette.actionFill else palette.panel.copy(alpha = 0.8f), tileShape)
                                .border(1.dp, if (isChosen) palette.actionFill else borderColor, tileShape)
                                .clickable(role = Role.RadioButton) { select(entry.packageName) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val bmp = entry.iconBitmap?.let { remember(it) { it.asImageBitmap() } }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                            } else {
                                Box(Modifier.size(40.dp).drawBehind { musicTileGlyph() })
                            }
                            Text(
                                text = entry.label,
                                color = if (isChosen) palette.onAccent else palette.ink,
                                fontSize = 14.sp,
                                fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Start,
                            )
                        }
                    }
                }
            }
        }
    }
}
