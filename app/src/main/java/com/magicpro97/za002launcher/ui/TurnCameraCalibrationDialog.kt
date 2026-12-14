package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.detect.CameraFeedMode
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.SideCamOverlay
import com.magicpro97.za002launcher.detect.TurnCameraTrial
import com.magicpro97.za002launcher.detect.isParkedForTurnCamera
import kotlinx.coroutines.delay

@Composable
internal fun TurnCameraCalibrationDialog(
    savedDvr: Boolean,
    savedLeftCamIndex: Int?,
    savedLeftRotation: Int?,
    savedRightCamIndex: Int?,
    savedRightRotation: Int?,
    telemetry: TelemetryState,
    actions: HomeActions,
    onDismiss: () -> Unit,
) {
    var draftDvr by remember { mutableStateOf(savedDvr) }
    var parked by remember { mutableStateOf(isParkedForTurnCamera()) }
    val trial by CameraPreviewBridge.turnCameraTrial.collectAsStateWithLifecycle()
    val frame by CameraPreviewBridge.sideCamPreviewFlow.collectAsStateWithLifecycle()
    val config by CameraPreviewBridge.quadConfigFlow.collectAsStateWithLifecycle()
    var seenSides by remember(config) { mutableStateOf(emptySet<SideCamOverlay>()) }
    // Cam override draft: initialised from persisted values or quad-order defaults.
    val defLeft = config.effectiveQuadOrder().getOrNull(2) ?: 2  // QUAD_SLOT_LEFT = 2
    val defRight = config.effectiveQuadOrder().getOrNull(3) ?: 1  // QUAD_SLOT_RIGHT = 3
    val defLeftRot = config.effectiveQuadRotations().getOrNull(2) ?: 270
    val defRightRot = config.effectiveQuadRotations().getOrNull(3) ?: 90
    var draftLeftCam by remember(savedLeftCamIndex) { mutableStateOf(savedLeftCamIndex ?: defLeft) }
    var draftLeftRot by remember(savedLeftRotation) { mutableStateOf(savedLeftRotation ?: defLeftRot) }
    var draftRightCam by remember(savedRightCamIndex) { mutableStateOf(savedRightCamIndex ?: defRight) }
    var draftRightRot by remember(savedRightRotation) { mutableStateOf(savedRightRotation ?: defRightRot) }
    var leftDropOpen by remember { mutableStateOf(false) }
    var rightDropOpen by remember { mutableStateOf(false) }
    val quad = config.feedMode == CameraFeedMode.QUAD_2X2
    val allowed = quad && parked && telemetry.gear == "P" &&
        !telemetry.turnLeft && !telemetry.turnRight && !telemetry.hazard && !CameraPreviewBridge.fullScreen360Open
    val active = trial?.takeIf { allowed && it.dvrLayout == draftDvr }
    val bitmap = frame?.takeIf { active != null && it.calibration === active && !it.bitmap.isRecycled }?.bitmap

    LaunchedEffect(Unit) {
        while (true) {
            parked = isParkedForTurnCamera()
            delay(100L)
        }
    }
    LaunchedEffect(allowed) {
        if (!allowed) {
            seenSides = emptySet()
            actions.onTurnCameraTrial(null)
        }
    }
    LaunchedEffect(if (bitmap != null) active else null) {
        if (bitmap != null && active != null) seenSides = seenSides + active.side
    }
    DisposableEffect(Unit) { onDispose { actions.onTurnCameraTrial(null) } }

    val currentLabel = stringResource(R.string.turn_cam_current)
    val dvrLabel = stringResource(R.string.turn_cam_dvr)
    val leftLabel = stringResource(R.string.turn_cam_left)
    val rightLabel = stringResource(R.string.turn_cam_right)
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.turn_cam_calibration)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.turn_cam_saved, if (savedDvr) dvrLabel else currentLabel))
                Text(stringResource(if (!quad) R.string.turn_cam_quad_required else if (!allowed) R.string.turn_cam_park else R.string.turn_cam_check))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((dvr, label) in listOf(false to currentLabel, true to dvrLabel)) {
                        FilterChip(selected = draftDvr == dvr, enabled = allowed, label = { Text(label) },
                            onClick = {
                                if (draftDvr != dvr) {
                                    actions.onTurnCameraTrial(null)
                                    draftDvr = dvr
                                    seenSides = emptySet()
                                }
                            })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = allowed, onClick = {
                        actions.onTurnCameraTrial(TurnCameraTrial(SideCamOverlay.LEFT, draftDvr, draftLeftCam, draftLeftRot))
                    }) { Text(leftLabel) }
                    TextButton(enabled = allowed, onClick = {
                        actions.onTurnCameraTrial(TurnCameraTrial(SideCamOverlay.RIGHT, draftDvr, draftRightCam, draftRightRot))
                    }) { Text(rightLabel) }
                }
                if (bitmap != null) {
                    val image = remember(frame?.frameSeq, bitmap) { bitmap.asImageBitmap() }
                    Image(image, if (active?.side == SideCamOverlay.LEFT) leftLabel else rightLabel,
                        Modifier.fillMaxWidth().heightIn(max = 156.dp))
                } else if (active != null) {
                    Text(stringResource(R.string.turn_cam_wait))
                }
                // ── Cam override section ─────────────────────────────────────
                HorizontalDivider()
                Text(stringResource(R.string.turn_cam_signal_left))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        TextButton(onClick = { leftDropOpen = true }) { Text("Cam $draftLeftCam ▾") }
                        DropdownMenu(expanded = leftDropOpen, onDismissRequest = { leftDropOpen = false }) {
                            (0..3).forEach { idx ->
                                DropdownMenuItem(text = { Text("Cam $idx") }, onClick = {
                                    draftLeftCam = idx; leftDropOpen = false
                                })
                            }
                        }
                    }
                    TextButton(onClick = { draftLeftRot = ((draftLeftRot - 90 + 360) % 360) }) { Text("⟲") }
                    TextButton(onClick = { draftLeftRot = (draftLeftRot + 90) % 360 }) { Text("⟳") }
                    Text("${draftLeftRot}°")
                    TextButton(onClick = { actions.onSaveTurnSignalCamOverride(true, draftLeftCam, draftLeftRot) }) {
                        Text(stringResource(R.string.turn_cam_save))
                    }
                }
                Text(stringResource(R.string.turn_cam_signal_right))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        TextButton(onClick = { rightDropOpen = true }) { Text("Cam $draftRightCam ▾") }
                        DropdownMenu(expanded = rightDropOpen, onDismissRequest = { rightDropOpen = false }) {
                            (0..3).forEach { idx ->
                                DropdownMenuItem(text = { Text("Cam $idx") }, onClick = {
                                    draftRightCam = idx; rightDropOpen = false
                                })
                            }
                        }
                    }
                    TextButton(onClick = { draftRightRot = ((draftRightRot - 90 + 360) % 360) }) { Text("⟲") }
                    TextButton(onClick = { draftRightRot = (draftRightRot + 90) % 360 }) { Text("⟳") }
                    Text("${draftRightRot}°")
                    TextButton(onClick = { actions.onSaveTurnSignalCamOverride(false, draftRightCam, draftRightRot) }) {
                        Text(stringResource(R.string.turn_cam_save))
                    }
                }
                TextButton(onClick = {
                    draftLeftCam = defLeft; draftLeftRot = defLeftRot
                    draftRightCam = defRight; draftRightRot = defRightRot
                    actions.onResetTurnSignalCamOverrides()
                }) { Text(stringResource(R.string.turn_cam_reset_overrides)) }
            }
        },
        confirmButton = {
            TextButton(enabled = allowed && draftDvr != savedDvr && bitmap != null && seenSides.size == 2,
                onClick = { actions.onConfirmTurnCameraLayout(draftDvr) }) {
                Text(stringResource(R.string.turn_cam_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.turn_cam_close)) } },
    )
}
