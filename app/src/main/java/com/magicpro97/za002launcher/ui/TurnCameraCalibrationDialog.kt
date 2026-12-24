package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.detect.TurnCameraTrial
import com.magicpro97.za002launcher.detect.isParkedForTurnCamera
import com.magicpro97.za002launcher.detect.gl.CameraGlTextureView
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.DrivingState
import kotlinx.coroutines.delay

@Composable
internal fun TurnCameraCalibrationDialog(
    drivingState: com.magicpro97.za002launcher.domain.DrivingState = com.magicpro97.za002launcher.domain.DrivingState.PARKED,
    telemetry: TelemetryState,
    actions: HomeActions,
    onDismiss: () -> Unit,
) {
    val gearSource = LocalContext.current.appEntryPoints().gearSource()
    val drivingLock = LocalContext.current.appEntryPoints().drivingLock()
    var parked by remember { mutableStateOf(isParkedForTurnCamera(gearSource, drivingLock)) }
    val cameraPreviewBridge = LocalContext.current.appEntryPoints().cameraPreviewBridge()
    val trial by cameraPreviewBridge.turnCameraTrial.collectAsStateWithLifecycle()
    val config by cameraPreviewBridge.quadConfigFlow.collectAsStateWithLifecycle()
    val map = config.cameraMap
    val left = map.slot(CameraViewAngle.LEFT)
    val right = map.slot(CameraViewAngle.RIGHT)
    var draftLeftCam by remember(left) { mutableStateOf(left.quadrant) }
    var draftLeftRot by remember(left) { mutableStateOf(left.rotationDeg) }
    var draftLeftFlipX by remember(left) { mutableStateOf(left.flipX) }
    var draftLeftFlipY by remember(left) { mutableStateOf(left.flipY) }
    var draftRightCam by remember(right) { mutableStateOf(right.quadrant) }
    var draftRightRot by remember(right) { mutableStateOf(right.rotationDeg) }
    var draftRightFlipX by remember(right) { mutableStateOf(right.flipX) }
    var draftRightFlipY by remember(right) { mutableStateOf(right.flipY) }
    var leftDropOpen by remember { mutableStateOf(false) }
    var rightDropOpen by remember { mutableStateOf(false) }
    val quad = config.feedMode == CameraFeedMode.QUAD_2X2
    val drivingParked = drivingState == com.magicpro97.za002launcher.domain.DrivingState.PARKED
    val allowed = quad && drivingParked && parked && telemetry.gear == "P" &&
        !telemetry.turnLeft && !telemetry.turnRight && !telemetry.hazard && !cameraPreviewBridge.fullScreen360Open
    val active = trial?.takeIf { allowed }

    fun trialMap(side: SideCamOverlay): CameraMap = if (side == SideCamOverlay.LEFT) {
        map.withSlot(CameraViewAngle.LEFT, draftLeftCam, draftLeftRot, draftLeftFlipX, draftLeftFlipY)
    } else {
        map.withSlot(CameraViewAngle.RIGHT, draftRightCam, draftRightRot, draftRightFlipX, draftRightFlipY)
    }

    val activeDraft = active?.let { trialMap(it.side) }
    LaunchedEffect(active?.side, activeDraft) {
        if (active != null && activeDraft != null && activeDraft != active.cameraMap) {
            actions.onTurnCameraTrial(TurnCameraTrial(active.side, active.dvrLayout, activeDraft))
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            parked = isParkedForTurnCamera(gearSource, drivingLock)
            delay(100L)
        }
    }
    LaunchedEffect(allowed) {
        if (!allowed) {
            leftDropOpen = false
            rightDropOpen = false
            draftLeftCam = left.quadrant
            draftLeftRot = left.rotationDeg
            draftLeftFlipX = left.flipX
            draftLeftFlipY = left.flipY
            draftRightCam = right.quadrant
            draftRightRot = right.rotationDeg
            draftRightFlipX = right.flipX
            draftRightFlipY = right.flipY
            actions.onTurnCameraTrial(null)
        }
    }
    DisposableEffect(Unit) { onDispose { actions.onTurnCameraTrial(null) } }

    val leftLabel = stringResource(R.string.turn_cam_left)
    val rightLabel = stringResource(R.string.turn_cam_right)
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.turn_cam_calibration)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!drivingParked) {
                    Text("${stringResource(R.string.driving_settings_locked)} · ${stringResource(R.string.driving_settings_park)}")
                } else {
                    Text(stringResource(if (!quad) R.string.turn_cam_quad_required else if (!allowed) R.string.turn_cam_park else R.string.turn_cam_check))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = allowed, onClick = {
                        val draftMap = trialMap(SideCamOverlay.LEFT)
                        actions.onTurnCameraTrial(TurnCameraTrial(SideCamOverlay.LEFT, dvrLayout = false, cameraMap = draftMap))
                    }) { Text(leftLabel) }
                    TextButton(enabled = allowed, onClick = {
                        val draftMap = trialMap(SideCamOverlay.RIGHT)
                        actions.onTurnCameraTrial(TurnCameraTrial(SideCamOverlay.RIGHT, dvrLayout = false, cameraMap = draftMap))
                    }) { Text(rightLabel) }
                }
                if (active != null && activeDraft != null) {
                    CameraGlTextureView(
                        GlTargetId.TURN_CALIB,
                        GlRenderSpec(
                            GlLayoutMode.SINGLE, config.feedMode, activeDraft,
                            if (active.side == SideCamOverlay.LEFT) CameraViewAngle.LEFT else CameraViewAngle.RIGHT,
                        ),
                        Modifier.fillMaxWidth().height(156.dp),
                    )
                }
                // ── Left turn-signal slot (writes directly to canonical CameraMap) ──
                HorizontalDivider()
                Text(stringResource(R.string.turn_cam_signal_left))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        TextButton(enabled = allowed, onClick = { leftDropOpen = true }) { Text("Cam $draftLeftCam ▾") }
                        DropdownMenu(expanded = allowed && leftDropOpen, onDismissRequest = { leftDropOpen = false }) {
                            (0..3).forEach { idx ->
                                DropdownMenuItem(text = { Text("Cam $idx") }, onClick = {
                                    draftLeftCam = idx; leftDropOpen = false
                                })
                            }
                        }
                    }
                    TextButton(enabled = allowed, onClick = { draftLeftRot = ((draftLeftRot - 90 + 360) % 360) }) { Text(stringResource(R.string.settings_cam_rot_ccw)) }
                    TextButton(enabled = allowed, onClick = { draftLeftRot = (draftLeftRot + 90) % 360 }) { Text(stringResource(R.string.settings_cam_rot_cw)) }
                    Text("${draftLeftRot}°")
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        enabled = allowed,
                        selected = draftLeftFlipX,
                        onClick = { draftLeftFlipX = !draftLeftFlipX },
                        label = { Text(stringResource(R.string.settings_cam_flip_h)) },
                    )
                    FilterChip(
                        enabled = allowed,
                        selected = draftLeftFlipY,
                        onClick = { draftLeftFlipY = !draftLeftFlipY },
                        label = { Text(stringResource(R.string.settings_cam_flip_v)) },
                    )
                    TextButton(enabled = allowed, onClick = {
                        actions.onSetCameraSlot(CameraViewAngle.LEFT, draftLeftCam, draftLeftRot, draftLeftFlipX, draftLeftFlipY)
                    }) {
                        Text(stringResource(R.string.turn_cam_save))
                    }
                }
                // ── Right turn-signal slot (writes directly to canonical CameraMap) ──
                HorizontalDivider()
                Text(stringResource(R.string.turn_cam_signal_right))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        TextButton(enabled = allowed, onClick = { rightDropOpen = true }) { Text("Cam $draftRightCam ▾") }
                        DropdownMenu(expanded = allowed && rightDropOpen, onDismissRequest = { rightDropOpen = false }) {
                            (0..3).forEach { idx ->
                                DropdownMenuItem(text = { Text("Cam $idx") }, onClick = {
                                    draftRightCam = idx; rightDropOpen = false
                                })
                            }
                        }
                    }
                    TextButton(enabled = allowed, onClick = { draftRightRot = ((draftRightRot - 90 + 360) % 360) }) { Text(stringResource(R.string.settings_cam_rot_ccw)) }
                    TextButton(enabled = allowed, onClick = { draftRightRot = (draftRightRot + 90) % 360 }) { Text(stringResource(R.string.settings_cam_rot_cw)) }
                    Text("${draftRightRot}°")
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        enabled = allowed,
                        selected = draftRightFlipX,
                        onClick = { draftRightFlipX = !draftRightFlipX },
                        label = { Text(stringResource(R.string.settings_cam_flip_h)) },
                    )
                    FilterChip(
                        enabled = allowed,
                        selected = draftRightFlipY,
                        onClick = { draftRightFlipY = !draftRightFlipY },
                        label = { Text(stringResource(R.string.settings_cam_flip_v)) },
                    )
                    TextButton(enabled = allowed, onClick = {
                        actions.onSetCameraSlot(CameraViewAngle.RIGHT, draftRightCam, draftRightRot, draftRightFlipX, draftRightFlipY)
                    }) {
                        Text(stringResource(R.string.turn_cam_save))
                    }
                }
                TextButton(enabled = allowed, onClick = {
                    actions.onTurnCameraTrial(null)
                    val defaultLeft = CameraMap.DEFAULT.slot(CameraViewAngle.LEFT)
                    val defaultRight = CameraMap.DEFAULT.slot(CameraViewAngle.RIGHT)
                    draftLeftCam = defaultLeft.quadrant
                    draftLeftRot = defaultLeft.rotationDeg
                    draftLeftFlipX = defaultLeft.flipX
                    draftLeftFlipY = defaultLeft.flipY
                    draftRightCam = defaultRight.quadrant
                    draftRightRot = defaultRight.rotationDeg
                    draftRightFlipX = defaultRight.flipX
                    draftRightFlipY = defaultRight.flipY
                    actions.onResetTurnCameraSlots()
                }) { Text(stringResource(R.string.turn_cam_reset_overrides)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.turn_cam_close)) } },
    )
}
