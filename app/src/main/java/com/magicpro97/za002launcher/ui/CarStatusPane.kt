package com.magicpro97.za002launcher.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.CAR_BOX_W
import com.magicpro97.za002launcher.CarColor
import com.magicpro97.za002launcher.CarModel
import com.magicpro97.za002launcher.CarSign
import com.magicpro97.za002launcher.Home
import com.magicpro97.za002launcher.IconChip
import com.magicpro97.za002launcher.ImportedModel
import com.magicpro97.za002launcher.LocalLauncherPalette
import com.magicpro97.za002launcher.OVERLAY_SCALE
import com.magicpro97.za002launcher.PLATE_MAX
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.detect.AdasSource
import com.magicpro97.za002launcher.detect.AdasViewMode
import com.magicpro97.za002launcher.detect.BLOB_FAR_SCALE
import com.magicpro97.za002launcher.detect.CAR_QUAD_BOT_WEIGHT
import com.magicpro97.za002launcher.detect.CAR_QUAD_CENTER_WEIGHT
import com.magicpro97.za002launcher.detect.CAR_QUAD_LEFT_WEIGHT
import com.magicpro97.za002launcher.detect.CAR_QUAD_MID_WEIGHT
import com.magicpro97.za002launcher.detect.CAR_QUAD_RIGHT_WEIGHT
import com.magicpro97.za002launcher.detect.CAR_QUAD_TOP_WEIGHT
import com.magicpro97.za002launcher.detect.CameraFeedMode
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.CameraQuadrant
import com.magicpro97.za002launcher.detect.CameraViewAngle
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.Frame
import com.magicpro97.za002launcher.detect.LANE_TOP_TAPER
import com.magicpro97.za002launcher.detect.LaneLevel
import com.magicpro97.za002launcher.detect.MAP_FRAME_W
import com.magicpro97.za002launcher.detect.MapBlob
import com.magicpro97.za002launcher.detect.MapPanel
import com.magicpro97.za002launcher.detect.NormalizedRoi
import com.magicpro97.za002launcher.detect.ObjectClass
import com.magicpro97.za002launcher.detect.OverlayRenderer
import com.magicpro97.za002launcher.detect.SideRiskSummary
import com.magicpro97.za002launcher.detect.SurroundSide
import com.magicpro97.za002launcher.detect.SurroundSnapshot
import com.magicpro97.za002launcher.detect.Track
import com.magicpro97.za002launcher.detect.WarnLevel
import com.magicpro97.za002launcher.detect.displayBlobBoost
import com.magicpro97.za002launcher.detect.displayMapRangeM
import com.magicpro97.za002launcher.detect.mapBlob
import com.magicpro97.za002launcher.detect.mapLane
import com.magicpro97.za002launcher.detect.minDisplayBlobDp
import com.magicpro97.za002launcher.detect.normalizeQuadRotation
import com.magicpro97.za002launcher.detect.normalizedRoi
import com.magicpro97.za002launcher.detect.quadrantCenterCropTransform
import com.magicpro97.za002launcher.detect.rotationForAngle
import com.magicpro97.za002launcher.inkOn
import com.magicpro97.za002launcher.p127Drawable
import com.magicpro97.za002launcher.sanitizePlate
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val CAR_PHOTO_SCALE = 0.50f
private const val CAR_VIEW_H = 362f
private const val MAP_LEFT = 32f
private const val MAP_TOP = 54f
private const val MAP_W = 400f
private const val MAP_H = 192f
private const val EGO_BOTTOM_IDLE = 350f
private const val EGO_BOTTOM_SIM = 274f
private const val EGO_LIFT_IDLE_DP = -10
private const val EGO_LIFT_SIM_DP = -68

private val ASPHALT_BG = Color(0xFF0A1120)
private val ASPHALT_ROAD = Color(0xFF142038)

/** Zero-allocation synchronous hysteresis latch for overspeed UI state inside Compose. */
private class OverspeedLatch {
    var active: Boolean = false
    fun update(speedKmh: Int?, speedLimitKmh: Int?): Boolean {
        active = isOverspeeding(speedKmh, speedLimitKmh, wasOverspeeding = active)
        return active
    }
}

private fun createHudTextPaint(): android.graphics.Paint =
    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = android.graphics.Paint.Align.LEFT
    }

private fun headingDeg(vx: Float, vy: Float): Float {
    val speed = hypot(vx, vy)
    if (speed < OverlayRenderer.ARROW_MIN_PX_PER_S) return 0f
    return Math.toDegrees(atan2(vx.toDouble(), -vy.toDouble())).toFloat()
}

/**
 * Center VinFast VF3 instrument cluster + ADAS viewport (`480×720 dp`).
 * High-frequency CAN/GPS telemetry is collected strictly inside [ClusterTelemetryHeader] so
 * 20 Hz CAN ticks never recompose the car photo, AR TextureView, bottom buttons, or outer home.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CarStatusPane(
    state: HomeUiState,
    telemetryFlow: StateFlow<TelemetryState>,
    actions: HomeActions,
    onEditPlate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    var showModelDialog by remember { mutableStateOf(false) }
    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) actions.onImportModel(uri)
    }
    val limitDesc = state.speedLimit?.let { stringResource(R.string.cd_speed_limit_sign, it) }
    val signRow = remember(state.speedLimit, state.signs, limitDesc) {
        listOfNotNull(
            state.speedLimit?.let { CarSign(p127Drawable(it), it, limitDesc.orEmpty()) },
        ) + state.signs
    }
    val speedFlow = remember(telemetryFlow) {
        telemetryFlow.map { it.displaySpeed }.distinctUntilChanged()
    }

    Box(modifier) {
        ClusterTelemetryHeader(
            telemetryFlow = telemetryFlow,
            speedLimit = state.speedLimit,
            hasFineLocation = state.hasFineLocation,
            onRefreshAir = actions.onRefreshAir,
            onRequestLocation = actions.onRequestLocation,
            modifier = Modifier.at(0, 0, Home.CAR, 254),
        )

        CarScreen(
            label = state.importedModel?.name ?: state.carModel.label,
            photo = state.modelPhoto,
            importedFile = state.importedFile,
            vector = state.carModel,
            carColor = state.carColor,
            plate = state.plate,
            plateInk = palette.ink,
            speedFlow = speedFlow,
            speedLimit = state.speedLimit,
            telemetryFlow = telemetryFlow,
            adasActive = state.adasActive,
            adasViewMode = state.adasViewMode,
            adasAudioAlert = state.adasAudioAlert,
            adasCameraFeedMode = state.adasCameraFeedMode,
            adasFrontQuadrant = state.adasFrontQuadrant,
            adasCameraAngle = state.adasCameraAngle,
            signs = signRow,
            decodeModelFile = actions.decodeModelFile,
            onSelectAdasViewMode = actions.onSetAdasViewMode,
            onSelectCameraAngle = actions.onSetAdasCameraAngle,
            onRetryCamera = actions.onRetryCamera,
            onEditPlate = onEditPlate,
            modifier = Modifier.at(0, 254, Home.CAR, CAR_VIEW_H.toInt()),
        )

        // True 48 dp automotive touch-target control bar (car color dots live at 48 dp in Settings).
        Row(
            Modifier
                .at(12, 620, Home.CAR - 24, 48),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarActionButton(
                label = stringResource(R.string.chip_import_model),
                on = state.importedModel != null,
                description = stringResource(R.string.cd_import_model),
                onClick = { showModelDialog = true },
                modifier = Modifier.weight(1f),
            )
            CarActionButton(
                label = stringResource(R.string.chip_360),
                on = state.replaceStock360Enabled || state.showBubble,
                description = stringResource(R.string.cd_show_360),
                onClick = actions.onOpen360,
                modifier = Modifier.weight(1f),
            )
            CarActionButton(
                label = stringResource(R.string.chip_adas),
                on = state.adasActive,
                description = if (state.adasActive) {
                    stringResource(R.string.cd_adas_on)
                } else {
                    stringResource(R.string.cd_adas_off)
                },
                onClick = actions.onToggleAdas,
                modifier = Modifier.weight(1f),
            )
        }

        if (showModelDialog) {
            ModelDialog(
                models = state.importedModels,
                selectedId = state.selectedModelId,
                onSelect = { actions.onModel(it); showModelDialog = false },
                onDelete = actions.onDeleteModel,
                onPick = {
                    showModelDialog = false
                    pickModel.launch(arrayOf("image/*"))
                },
                onDismiss = { showModelDialog = false },
            )
        }

        Text(
            state.address ?: "",
            color = palette.inkDim,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.at(8, 676, Home.CAR - 16, 30),
        )
    }
}

@Composable
private fun ClusterTelemetryHeader(
    telemetryFlow: StateFlow<TelemetryState>,
    speedLimit: Int?,
    hasFineLocation: Boolean,
    onRefreshAir: () -> Unit,
    onRequestLocation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val telemetry by telemetryFlow.collectAsStateWithLifecycle()
    val overspeedLatch = remember { OverspeedLatch() }
    val overspeed = overspeedLatch.update(telemetry.displaySpeed, speedLimit)
    val speedInk = if (overspeed) palette.danger else palette.ink

    Box(modifier) {
        val dimTelltale = palette.inkDim.copy(alpha = 0.38f)
        val parkingInk = if (telemetry.parkingOn == true) palette.danger else dimTelltale
        val trunkInk = if (telemetry.trunkOpen) palette.danger else dimTelltale
        val seatbeltInk = if (telemetry.seatbeltWarn) palette.danger else dimTelltale
        val leftBlink = telemetry.turnLeft || telemetry.hazard
        val rightBlink = telemetry.turnRight || telemetry.hazard
        val leftDoorOpen = (telemetry.doorMask and 0x05) != 0
        val rightDoorOpen = (telemetry.doorMask and 0x0A) != 0
        val doorDesc = when {
            leftDoorOpen && rightDoorOpen -> stringResource(R.string.cd_door_both_open)
            leftDoorOpen -> stringResource(R.string.cd_door_left_open)
            rightDoorOpen -> stringResource(R.string.cd_door_right_open)
            else -> stringResource(R.string.cd_door_status)
        }
        val parkingDesc = stringResource(R.string.cd_parking_brake)
        val trunkDesc = stringResource(R.string.cd_trunk_open)
        val seatbeltDesc = stringResource(R.string.cd_seatbelt)
        val dialDesc = stringResource(R.string.cd_climate_dial)

        // Row 1 (y = 13..56): Safety telltales + Climate + VF3 7-step Temp Dial
        IconChip(
            36, 34,
            modifier = Modifier.at(8, 16, 36, 36).semantics { contentDescription = parkingDesc },
        ) { parkingGlyph(parkingInk) }
        IconChip(
            36, 34,
            modifier = Modifier.at(48, 16, 36, 36).semantics { contentDescription = doorDesc },
        ) { doorGlyph(telemetry.doorMask, dimTelltale, palette.danger, palette.cutout) }
        IconChip(
            36, 34,
            modifier = Modifier.at(88, 16, 36, 36).semantics { contentDescription = trunkDesc },
        ) { trunkOpenGlyph(trunkInk, palette.cutout) }
        IconChip(
            36, 34,
            modifier = Modifier.at(128, 16, 36, 36).semantics { contentDescription = seatbeltDesc },
        ) { seatbeltGlyph(seatbeltInk) }

        Row(
            Modifier.at(168, 14, 152, 42).clickable(onClick = onRefreshAir),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            Text(telemetry.climate.leftTemp?.let { "L $it" } ?: "", color = palette.ink, fontSize = 14.sp, maxLines = 1)
            Text(telemetry.climate.rightTemp?.let { "R $it" } ?: "", color = palette.ink, fontSize = 14.sp, maxLines = 1)
            Text(
                stringResource(R.string.label_ac),
                color = if (telemetry.climate.acOn == true) palette.green else palette.inkDim,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        val fanActive = telemetry.climate.fanLevel != null
        val fanPillBg = if (fanActive) Home.blue else palette.panel.copy(alpha = 0.65f)
        val fanPillInk = if (fanActive) palette.onAccent else palette.inkDim
        Box(Modifier.at(326, 14, 76, 42).background(fanPillBg, RoundedCornerShape(21.dp))) {
            Row(
                Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconChip(22, 22) { fanGlyph(fanPillInk) }
                Text(
                    telemetry.climate.fanLevel?.toString() ?: "–",
                    color = fanPillInk,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(20.dp),
                )
            }
        }
        CarIcon(Modifier.at(414, 12, 46, 46).semantics { contentDescription = dialDesc }) {
            climateTempLevelGlyph(telemetry.climate.airFlow, palette.glyph, palette.isNight)
        }

        // Row 2 (y = 56..188): Turn signals + ISO Headlamps + Speedometer + CAN/GPS badge (zero overlap)
        TurnIndicator(
            right = false,
            active = leftBlink,
            activeColor = palette.green,
            dimColor = dimTelltale,
            description = stringResource(R.string.cd_turn_left),
            modifier = Modifier.at(20, 72, 34, 28),
        )
        TurnIndicator(
            right = true,
            active = rightBlink,
            activeColor = palette.green,
            dimColor = dimTelltale,
            description = stringResource(R.string.cd_turn_right),
            modifier = Modifier.at(426, 72, 34, 28),
        )

        val lowDesc = stringResource(R.string.cd_low_beam)
        val highDesc = stringResource(R.string.cd_high_beam)
        val fogDesc = stringResource(R.string.cd_fog_light)
        Row(
            Modifier.at(12, 116, 98, 28),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarIcon(Modifier.size(28.dp, 24.dp).semantics { contentDescription = lowDesc }) {
                lowBeamGlyph(if (telemetry.lowBeam) palette.green else dimTelltale)
            }
            CarIcon(Modifier.size(28.dp, 24.dp).semantics { contentDescription = highDesc }) {
                highBeamGlyph(if (telemetry.highBeam) palette.info else dimTelltale)
            }
            CarIcon(Modifier.size(28.dp, 24.dp).semantics { contentDescription = fogDesc }) {
                fogLightGlyph(if (telemetry.fogLight) palette.amber else dimTelltale)
            }
        }

        CanSourceBadge(
            usbCanLive = telemetry.usbCanLive,
            modifier = Modifier.at(376, 116, 88, 28),
        )

        Text(
            telemetry.displaySpeed?.toString() ?: "",
            color = speedInk,
            fontSize = 86.sp,
            lineHeight = 94.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .at(116, 56, 248, 102)
                .clickable(enabled = !hasFineLocation && telemetry.canSpeed == null, onClick = onRequestLocation),
        )
        Text(
            stringResource(R.string.unit_kmh),
            color = speedInk,
            fontSize = 22.sp,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.at(116, 158, 248, 28),
        )
        Text(
            vf3ClimateTempLabel(telemetry.climate.airFlow),
            color = palette.inkDim,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.at(368, 160, 98, 24),
        )

        // Row 3 (y = 190..250): READY/ECO (14..168) | Gear (174..276) | Range & Battery (282..468)
        Row(
            Modifier.at(14, 204, 154, 28),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (telemetry.readyOn) {
                Text(
                    stringResource(R.string.label_ready),
                    color = palette.green,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            if (telemetry.ecoOn) {
                Text(
                    stringResource(R.string.label_eco),
                    color = palette.info,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Text(
            telemetry.gear ?: "",
            color = palette.green,
            fontSize = 46.sp,
            lineHeight = 50.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.at(174, 190, 102, 50),
        )
        Row(
            Modifier.at(282, 204, 186, 28),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            val kmLabel = telemetry.rangeKm?.let { stringResource(R.string.unit_km, it) } ?: ""
            Text(kmLabel, color = palette.inkDim, fontSize = 15.sp, maxLines = 1)
            if (kmLabel.isNotEmpty()) Spacer(Modifier.width(6.dp))
            val batColor = batteryLevelColor(telemetry.battery, palette.green, palette.amber, palette.danger)
            Text(telemetry.battery?.let { "$it%" } ?: "", color = palette.ink, fontSize = 17.sp, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            IconChip(42, 42, chipH = 22, iconH = 22) {
                batteryGlyph(palette.glyph, batColor, telemetry.battery)
            }
        }

        val powerDesc = stringResource(R.string.cd_power_bar)
        Box(
            Modifier
                .at(40, 244, 400, 6)
                .semantics { contentDescription = powerDesc }
                .drawBehind {
                    batteryEnergyBarGlyph(
                        batteryPercent = telemetry.battery,
                        greenColor = palette.green,
                        trackColor = palette.panel.copy(alpha = 0.7f),
                        amberColor = palette.amber,
                        dangerColor = palette.danger,
                        tickColor = palette.ink.copy(alpha = 0.22f),
                    )
                },
        )
    }
}

@Composable
internal fun PlateDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_plate_title)) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (!it.contains('\n') && it.length <= PLATE_MAX) draft = it },
                singleLine = true,
                label = { Text(stringResource(R.string.dialog_plate_hint, PLATE_MAX)) },
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(sanitizePlate(draft)) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun ModelDialog(
    models: List<ImportedModel>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onDelete: (ImportedModel) -> Unit,
    onPick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_model_title)) },
        text = {
            Column {
                if (models.isEmpty()) {
                    Text(stringResource(R.string.dialog_model_empty))
                } else {
                    models.forEach { m ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onSelect(m.id) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                (if (m.id == selectedId) "● " else "○ ") + m.name,
                                color = if (m.id == selectedId) scheme.primary else scheme.onSurface,
                                fontSize = 16.sp,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onDelete(m) }) { Text(stringResource(R.string.action_delete)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onPick) { Text(stringResource(R.string.action_import_image)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun CarActionButton(
    label: String,
    on: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val shape = RoundedCornerShape(14.dp)
    val bg = if (on) Home.blue else palette.panel.copy(alpha = 0.72f)
    val fg = if (on) inkOn(Home.blue) else palette.ink
    val border = if (on) Home.blue else palette.ink.copy(alpha = 0.16f)
    Box(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CarScreen(
    label: String,
    photo: Int?,
    importedFile: File?,
    vector: CarModel,
    carColor: CarColor,
    plate: String,
    plateInk: Color,
    speedFlow: kotlinx.coroutines.flow.Flow<Int?>,
    speedLimit: Int?,
    telemetryFlow: StateFlow<TelemetryState>,
    adasActive: Boolean,
    adasViewMode: AdasViewMode,
    adasAudioAlert: Boolean,
    adasCameraFeedMode: CameraFeedMode,
    adasFrontQuadrant: CameraQuadrant?,
    adasCameraAngle: CameraViewAngle,
    signs: List<CarSign>,
    decodeModelFile: suspend (File) -> Bitmap?,
    onSelectAdasViewMode: (AdasViewMode) -> Unit,
    onSelectCameraAngle: (CameraViewAngle) -> Unit,
    onRetryCamera: () -> Unit,
    onEditPlate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val importedBitmap by produceState<ImageBitmap?>(null, importedFile) {
        val file = importedFile
        value = if (file == null) null else decodeModelFile(file)?.asImageBitmap()
    }
    val carDesc = stringResource(R.string.cd_car_image, label)
    val plateDesc = stringResource(R.string.cd_car_plate)
    val showArLive = adasActive && adasViewMode == AdasViewMode.AR
    val showSimLive = adasActive && adasViewMode == AdasViewMode.SIMULATION

    Box(modifier.clipToBounds()) {
        when {
            showArLive -> {
                AdasArViewport(
                    fallbackPhoto = photo,
                    fallbackImported = importedBitmap,
                    carColor = carColor,
                    speedFlow = speedFlow,
                    speedLimit = speedLimit,
                    telemetryFlow = telemetryFlow,
                    signs = signs,
                    audioAlertEnabled = adasAudioAlert,
                    feedMode = adasCameraFeedMode,
                    frontQuadrant = adasFrontQuadrant,
                    cameraAngle = adasCameraAngle,
                    onSelectMode = onSelectAdasViewMode,
                    onSelectCameraAngle = onSelectCameraAngle,
                    onRetryCamera = onRetryCamera,
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                )
            }
            showSimLive -> {
                AdasSimulationViewport(
                    photo = photo,
                    importedBitmap = importedBitmap,
                    vector = vector,
                    carDesc = carDesc,
                    speedFlow = speedFlow,
                    speedLimit = speedLimit,
                    signs = signs,
                    audioAlertEnabled = adasAudioAlert,
                    onSelectMode = onSelectAdasViewMode,
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                )
            }
            else -> {
                // Idle car presentation (no ADAS active): plate, signs, VF3 model + live overspeed alert.
                EgoCarGraphic(
                    photo = photo,
                    importedBitmap = importedBitmap,
                    vector = vector,
                    carDesc = carDesc,
                    liftedForDock = false,
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    plate,
                    color = plateInk,
                    fontSize = 38.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .offset(0.dp, 0.dp)
                        .size(Home.CAR.dp, 46.dp)
                        .combinedClickable(onClick = {}, onLongClick = onEditPlate)
                        .semantics { contentDescription = plateDesc },
                )
                IdleOverspeedOverlay(
                    speedFlow = speedFlow,
                    speedLimit = speedLimit,
                    signs = signs,
                    audioAlertEnabled = adasAudioAlert,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * Isolated idle-mode speed-limit & overspeed alert child so speed ticks never recompose the
 * VF3 car graphic or license plate while still alerting the driver when exceeding posted limits.
 */
@Composable
private fun IdleOverspeedOverlay(
    speedFlow: kotlinx.coroutines.flow.Flow<Int?>,
    speedLimit: Int?,
    signs: List<CarSign>,
    audioAlertEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val speed by speedFlow.collectAsStateWithLifecycle(initialValue = null)
    val latch = remember { OverspeedLatch() }
    val overspeed = latch.update(speed, speedLimit)
    val alert = remember(speed, speedLimit, overspeed) {
        selectEmergencyAlert(
            frame = null,
            currentSpeedKmh = speed,
            speedLimitKmh = speedLimit,
            wasOverspeeding = overspeed,
        )
    }
    AdasAlertBeeper(alert = alert, enabled = audioAlertEnabled)

    Box(modifier) {
        SignRow(
            signs = signs,
            overspeed = overspeed,
            maxSignSize = 48.dp,
            modifier = Modifier.offset(0.dp, 46.dp).size(Home.CAR.dp, 52.dp),
        )
        if (alert != null) {
            AdasEmergencyBanner(
                alert = alert,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 102.dp, start = 14.dp, end = 14.dp),
            )
        }
    }
}

@Composable
private fun EgoCarGraphic(
    photo: Int?,
    importedBitmap: ImageBitmap?,
    vector: CarModel,
    carDesc: String,
    liftedForDock: Boolean,
    modifier: Modifier = Modifier,
) {
    val liftDp = if (liftedForDock) EGO_LIFT_SIM_DP else EGO_LIFT_IDLE_DP
    val scale = if (liftedForDock) CAR_PHOTO_SCALE * OVERLAY_SCALE * 0.92f else CAR_PHOTO_SCALE * OVERLAY_SCALE
    val egoBottom = if (liftedForDock) EGO_BOTTOM_SIM else EGO_BOTTOM_IDLE
    Box(modifier) {
        when {
            importedBitmap != null -> Image(
                importedBitmap,
                contentDescription = carDesc,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize(scale)
                    .align(Alignment.BottomCenter)
                    .offset(0.dp, liftDp.dp),
            )
            photo != null -> Image(
                painterResource(photo),
                contentDescription = carDesc,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize(scale)
                    .align(Alignment.BottomCenter)
                    .offset(0.dp, liftDp.dp),
            )
            else -> {
                val len = vector.length * scale
                val bodyPath = remember { Path() }
                val winPath = remember { Path() }
                Canvas(Modifier.fillMaxSize()) {
                    val sx = size.width / CAR_BOX_W
                    val sy = size.height / CAR_VIEW_H
                    withTransform({ scale(sx, sy, pivot = Offset.Zero) }) {
                        drawCar(vector, cx = CAR_BOX_W / 2f, top = egoBottom - len, bottom = egoBottom, bodyPath, winPath)
                    }
                }
            }
        }
    }
}

/**
 * Caches the last TextureView quad center-crop parameters so `setTransform` only runs when
 * viewport dimensions, Camera2 buffer size, or selected ROI actually change (0 allocations).
 */
private class TextureMatrixCache {
    val matrix = Matrix()
    var lastViewW = 0
    var lastViewH = 0
    var lastBufW = 0
    var lastBufH = 0
    var lastRoi: NormalizedRoi? = null
    var lastRotationDeg = -1

    fun applyIfChanged(
        tv: TextureView,
        viewW: Int,
        viewH: Int,
        bufW: Int,
        bufH: Int,
        roi: NormalizedRoi,
        rotationDeg: Int,
    ) {
        if (viewW <= 0 || viewH <= 0) return
        val safeBufW = bufW.coerceAtLeast(1)
        val safeBufH = bufH.coerceAtLeast(1)
        val normRot = normalizeQuadRotation(rotationDeg)
        if (
            viewW == lastViewW &&
            viewH == lastViewH &&
            safeBufW == lastBufW &&
            safeBufH == lastBufH &&
            roi == lastRoi &&
            normRot == lastRotationDeg
        ) {
            return
        }
        lastViewW = viewW
        lastViewH = viewH
        lastBufW = safeBufW
        lastBufH = safeBufH
        lastRoi = roi
        lastRotationDeg = normRot
        quadrantCenterCropTransform(
            viewW = viewW.toFloat(),
            viewH = viewH.toFloat(),
            bufW = safeBufW.toFloat(),
            bufH = safeBufH.toFloat(),
            roi = roi,
            rotationDeg = normRot,
        ).applyTo(matrix)
        tv.setTransform(matrix)
    }
}

/** Zero-allocation mutable projection cache for DrawScope AR bounding-box & lane mapping. */
private class ArCropCache {
    private var lastViewW = 0f
    private var lastViewH = 0f
    private var lastBufW = 0f
    private var lastBufH = 0f
    private var lastRoi: NormalizedRoi? = null
    private var lastRotationDeg = -1
    private var scaleX = 1f
    private var scaleY = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    fun ensureUpdated(
        viewW: Float,
        viewH: Float,
        bufW: Float,
        bufH: Float,
        roi: NormalizedRoi,
        rotationDeg: Int = 0,
    ) {
        val normRot = normalizeQuadRotation(rotationDeg)
        if (
            viewW == lastViewW &&
            viewH == lastViewH &&
            bufW == lastBufW &&
            bufH == lastBufH &&
            roi == lastRoi &&
            normRot == lastRotationDeg
        ) {
            return
        }
        lastViewW = viewW
        lastViewH = viewH
        lastBufW = bufW
        lastBufH = bufH
        lastRoi = roi
        lastRotationDeg = normRot
        val crop = quadrantCenterCropTransform(viewW, viewH, bufW, bufH, roi, normRot).crop
        scaleX = crop.scaleX
        scaleY = crop.scaleY
        offsetX = crop.offsetX
        offsetY = crop.offsetY
    }

    fun mapFrameX(x: Float, frameW: Float): Float =
        if (frameW > 0f) offsetX + (x / frameW) * scaleX else offsetX

    fun mapFrameY(y: Float, frameH: Float): Float =
        if (frameH > 0f) offsetY + (y / frameH) * scaleY else offsetY

    /** Maps a normalized point `(su, sv) ∈ [0..1]²` inside sub-quadrant [subRoi] in `ALL_4` mosaic. */
    fun mapSubNormX(su: Float, subRoi: NormalizedRoi): Float =
        offsetX + (subRoi.left + su * subRoi.width) * scaleX

    fun mapSubNormY(sv: Float, subRoi: NormalizedRoi): Float =
        offsetY + (subRoi.top + sv * subRoi.height) * scaleY
}

/**
 * Live 30 fps front-camera AR viewport with 2×2 quad-camera GPU crop & 1-tap angle switcher.
 *
 * Does NOT collect [DetectionBus.frames] at the root so [TextureView], scrims, [SignRow], and
 * bottom controls NEVER recompose on per-frame detections; only [AdasArLiveOverlay] and
 * [AdasStatusPillLive] subscribe to live frames.
 */
@Composable
private fun AdasArViewport(
    fallbackPhoto: Int?,
    fallbackImported: ImageBitmap?,
    carColor: CarColor,
    speedFlow: kotlinx.coroutines.flow.Flow<Int?>,
    speedLimit: Int?,
    telemetryFlow: StateFlow<TelemetryState>,
    signs: List<CarSign>,
    audioAlertEnabled: Boolean,
    feedMode: CameraFeedMode,
    frontQuadrant: CameraQuadrant?,
    cameraAngle: CameraViewAngle,
    onSelectMode: (AdasViewMode) -> Unit,
    onSelectCameraAngle: (CameraViewAngle) -> Unit,
    onRetryCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source by DetectGate.sourceFlow.collectAsStateWithLifecycle()
    val errorReason by DetectGate.cameraErrorReasonFlow.collectAsStateWithLifecycle()
    val cameraSize by CameraPreviewBridge.cameraSizeFlow.collectAsStateWithLifecycle()
    val quadConfig by CameraPreviewBridge.quadConfigFlow.collectAsStateWithLifecycle()
    val effectiveOrder = remember(quadConfig) { quadConfig.effectiveQuadOrder() }
    val effectiveRotations = remember(quadConfig) { quadConfig.effectiveQuadRotations() }
    val viewRoi = remember(feedMode, cameraAngle, effectiveOrder) {
        normalizedRoi(
            feedMode = feedMode,
            angle = cameraAngle,
            frontQuadrant = null,
            quadOrder = effectiveOrder,
        )
    }
    val viewRotationDeg = remember(feedMode, cameraAngle, effectiveRotations) {
        rotationForAngle(
            feedMode = feedMode,
            angle = cameraAngle,
            rotations = effectiveRotations,
        )
    }
    val shape = RoundedCornerShape(16.dp)
    val matrixCache = remember { TextureMatrixCache() }
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    DisposableEffect(Unit) {
        CameraPreviewBridge.arModeActive = true
        onDispose {
            CameraPreviewBridge.arModeActive = false
            val s = activeSurface
            activeSurface = null
            if (s != null) {
                CameraPreviewBridge.detach(s)
                try { s.release() } catch (_: Throwable) {}
            }
        }
    }

    // Keep TextureView mounted across CAMERA_YIELDED (hidden via alpha=0f) so Surface stays valid
    // across Cam 360 cycles and `resume-after-360` negotiates dual-surface 30fps on attempt 1.
    val mountTextureView = source != AdasSource.CAMERA_ERROR
    val textureVisible = source != AdasSource.CAMERA_YIELDED && source != AdasSource.CAMERA_ERROR
    val showCarCenteredQuad = textureVisible && feedMode == CameraFeedMode.QUAD_2X2 && cameraAngle == CameraViewAngle.ALL_4

    Box(
        modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(shape)
            .background(ASPHALT_BG, shape),
    ) {
        if (mountTextureView) {
            // Keep TextureView mounted at alpha=0f during car-centered 4 Cam or CAMERA_YIELDED so
            // switching angles or resuming after Cam 360 is instantaneous with valid Surface.
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = true
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                val cfg = CameraPreviewBridge.quadConfig
                                matrixCache.applyIfChanged(
                                    tv = this@apply,
                                    viewW = w,
                                    viewH = h,
                                    bufW = CameraPreviewBridge.cameraWidth,
                                    bufH = CameraPreviewBridge.cameraHeight,
                                    roi = cfg.viewRoi(),
                                    rotationDeg = cfg.viewRotationDeg(),
                                )
                                activeSurface?.let { old ->
                                    CameraPreviewBridge.detach(old)
                                    try { old.release() } catch (_: Throwable) {}
                                }
                                val s = Surface(st)
                                activeSurface = s
                                CameraPreviewBridge.attach(s)
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                val cfg = CameraPreviewBridge.quadConfig
                                matrixCache.applyIfChanged(
                                    tv = this@apply,
                                    viewW = w,
                                    viewH = h,
                                    bufW = CameraPreviewBridge.cameraWidth,
                                    bufH = CameraPreviewBridge.cameraHeight,
                                    roi = cfg.viewRoi(),
                                    rotationDeg = cfg.viewRotationDeg(),
                                )
                            }

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                val s = activeSurface
                                activeSurface = null
                                if (s != null) {
                                    CameraPreviewBridge.detach(s)
                                    try { s.release() } catch (_: Throwable) {}
                                }
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                },
                update = { tv ->
                    matrixCache.applyIfChanged(
                        tv = tv,
                        viewW = tv.width,
                        viewH = tv.height,
                        bufW = cameraSize.first,
                        bufH = cameraSize.second,
                        roi = viewRoi,
                        rotationDeg = viewRotationDeg,
                    )
                },
                onRelease = { tv ->
                    tv.surfaceTextureListener = null
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (!textureVisible || showCarCenteredQuad) 0f else 1f },
            )
        }
        if (!textureVisible) {
            when {
                fallbackImported != null -> Image(
                    fallbackImported,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alpha = 0.45f,
                    modifier = Modifier.fillMaxSize(0.5f).align(Alignment.Center),
                )
                fallbackPhoto != null -> Image(
                    painterResource(fallbackPhoto),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alpha = 0.45f,
                    modifier = Modifier.fillMaxSize(0.5f).align(Alignment.Center),
                )
            }
            if (source == AdasSource.CAMERA_ERROR) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.adas_camera_error, errorReason ?: "HAL"),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .background(Color(0xD809101E), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    val retryShape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier
                            .height(48.dp)
                            .clip(retryShape)
                            .background(Home.blue, retryShape)
                            .clickable(role = Role.Button, onClick = onRetryCamera)
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.adas_camera_retry),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        if (showCarCenteredQuad) {
            CarCenteredQuadViewport(
                carColor = carColor,
                speedFlow = speedFlow,
                speedLimit = speedLimit,
                telemetryFlow = telemetryFlow,
                audioAlertEnabled = audioAlertEnabled,
                onSelectCameraAngle = onSelectCameraAngle,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 54.dp)
                    .clipToBounds(),
            )
        } else {
            // Dedicated live-frame child: fallback bitmap + AR HUD Canvas + peripheral 4-way alerts + banner/beep.
            AdasArLiveOverlay(
                showFallbackVideo = textureVisible,
                feedMode = feedMode,
                frontQuadrant = null,
                cameraAngle = cameraAngle,
                quadOrder = effectiveOrder,
                quadRotations = effectiveRotations,
                bufWidth = cameraSize.first,
                bufHeight = cameraSize.second,
                viewRoi = viewRoi,
                viewRotationDeg = viewRotationDeg,
                shape = shape,
                speedFlow = speedFlow,
                speedLimit = speedLimit,
                audioAlertEnabled = audioAlertEnabled,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Subtle top/bottom scrims for HUD legibility in bright sunlight (keeps horizon 44..304 dp clear).
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color(0xB809101E), Color.Transparent))),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC09101E)))),
        )

        // Top HUD row (0..44 dp): compact status badge (left) + unclipped 36 dp speed-limit sign (right).
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AdasStatusPillLive(rangeSuffix = null)
            if (signs.isNotEmpty()) {
                LiveSignRow(
                    signs = signs,
                    speedFlow = speedFlow,
                    speedLimit = speedLimit,
                    maxSignSize = 36.dp,
                    modifier = Modifier.height(38.dp),
                )
            }
        }

        // Bottom hood dock: 48 dp mode switcher + 48 dp 1-tap quad camera angle switcher.
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (feedMode == CameraFeedMode.QUAD_2X2) {
                Arrangement.SpaceBetween
            } else {
                Arrangement.Center
            },
        ) {
            AdasModeSwitcher(
                mode = AdasViewMode.AR,
                onSelectMode = onSelectMode,
            )
            if (feedMode == CameraFeedMode.QUAD_2X2) {
                CameraAngleChip(
                    angle = cameraAngle,
                    onCycle = { onSelectCameraAngle(cameraAngle.nextAngle()) },
                    onResetFront = { onSelectCameraAngle(CameraViewAngle.FRONT) },
                )
            }
        }
    }
}

/**
 * Isolated 5-region car-centered `4 Cam` (`ALL_4`) surround view:
 * - Top (`31%` height, full width): upright `FRONT` camera
 * - Middle (`38%` height): `LEFT` (`33%`), top-down VF3 car (`34%`, painted in user's [carColor]
 *   with live turn-signal blinkers), `RIGHT` (`33%`)
 * - Bottom (`31%` height, full width): upright `REAR` camera
 *
 * Collects ONLY `surroundPreviewFlow`, `DetectionBus.frames`, and turn-signal bits so clock,
 * weather, rail, and speed cluster widgets NEVER recompose.
 */
@Composable
private fun CarCenteredQuadViewport(
    carColor: CarColor,
    speedFlow: kotlinx.coroutines.flow.Flow<Int?>,
    speedLimit: Int?,
    telemetryFlow: StateFlow<TelemetryState>,
    audioAlertEnabled: Boolean,
    onSelectCameraAngle: (CameraViewAngle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val preview by CameraPreviewBridge.surroundPreviewFlow.collectAsStateWithLifecycle()
    val detect by DetectionBus.frames.collectAsStateWithLifecycle()
    val speed by speedFlow.collectAsStateWithLifecycle(initialValue = null)
    val overspeedLatch = remember { OverspeedLatch() }
    val overspeed = overspeedLatch.update(speed, speedLimit)
    val signalFlow = remember(telemetryFlow) {
        telemetryFlow.map { Triple(it.turnLeft, it.turnRight, it.hazard) }.distinctUntilChanged()
    }
    val signals by signalFlow.collectAsStateWithLifecycle(initialValue = Triple(false, false, false))
    val leftSig = signals.first || signals.third
    val rightSig = signals.second || signals.third
    val blinkAlpha = if (leftSig || rightSig) {
        val pulse = rememberInfiniteTransition(label = "car-quad-blink")
        pulse.animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
            label = "car-quad-blink-alpha",
        ).value
    } else {
        0f
    }

    val surround = detect?.surround ?: SurroundSnapshot()
    val alert = remember(detect, speed, speedLimit, overspeed) {
        selectEmergencyAlert(
            frame = detect,
            currentSpeedKmh = speed,
            speedLimitKmh = speedLimit,
            wasOverspeeding = overspeed,
        )
    }
    AdasAlertBeeper(alert = alert, enabled = audioAlertEnabled)

    Box(modifier.background(ASPHALT_BG)) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            QuadCameraTile(
                label = stringResource(R.string.adas_cam_angle_front),
                bitmap = preview?.front,
                frameSeq = preview?.frameSeq ?: 0L,
                summary = surround.front,
                badgeAlignment = Alignment.BottomStart,
                onClick = { onSelectCameraAngle(CameraViewAngle.FRONT) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(CAR_QUAD_TOP_WEIGHT),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(CAR_QUAD_MID_WEIGHT),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                QuadCameraTile(
                    label = stringResource(R.string.adas_cam_angle_left),
                    bitmap = preview?.left,
                    frameSeq = preview?.frameSeq ?: 0L,
                    summary = surround.left,
                    onClick = { onSelectCameraAngle(CameraViewAngle.LEFT) },
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(CAR_QUAD_LEFT_WEIGHT),
                )
                CenterVf3CarTile(
                    carColor = carColor,
                    leftSignal = leftSig,
                    rightSignal = rightSig,
                    blinkAlpha = blinkAlpha,
                    onClick = { onSelectCameraAngle(CameraViewAngle.FRONT) },
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(CAR_QUAD_CENTER_WEIGHT),
                )
                QuadCameraTile(
                    label = stringResource(R.string.adas_cam_angle_right),
                    bitmap = preview?.right,
                    frameSeq = preview?.frameSeq ?: 0L,
                    summary = surround.right,
                    onClick = { onSelectCameraAngle(CameraViewAngle.RIGHT) },
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(CAR_QUAD_RIGHT_WEIGHT),
                )
            }
            QuadCameraTile(
                label = stringResource(R.string.adas_cam_angle_rear),
                bitmap = preview?.rear,
                frameSeq = preview?.frameSeq ?: 0L,
                summary = surround.rear,
                onClick = { onSelectCameraAngle(CameraViewAngle.REAR) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(CAR_QUAD_BOT_WEIGHT),
            )
        }

        if (alert != null) {
            AdasEmergencyBanner(
                alert = alert,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 42.dp, start = 14.dp, end = 14.dp),
            )
        }
    }
}

@Composable
private fun QuadCameraTile(
    label: String,
    bitmap: Bitmap?,
    frameSeq: Long,
    summary: SideRiskSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeAlignment: Alignment = Alignment.TopStart,
) {
    val palette = LocalLauncherPalette.current
    val tileShape = RoundedCornerShape(10.dp)
    val warnBorderColor = when (summary.level) {
        WarnLevel.RED -> Home.red
        WarnLevel.ORANGE -> Color(0xFFFF9800)
        else -> if (palette.isNight) Color(0x664A6FA5) else Color(0x8838BDF8)
    }
    val borderWidth = if (summary.level >= WarnLevel.ORANGE) 2.5.dp else 1.5.dp
    val zoomDesc = stringResource(R.string.cd_cam_quad_zoom, label)
    val distM = summary.closestRoundedM
    val badgeText = if (distM != null && summary.level >= WarnLevel.YELLOW) "$label · ${distM}m" else label
    val badgeBorder = when (summary.level) {
        WarnLevel.RED -> Home.red
        WarnLevel.ORANGE -> Color(0xFFFF9800)
        else -> Color(0x55FFFFFF)
    }

    Box(
        modifier
            .clip(tileShape)
            .background(Color(0xFF0E1524), tileShape)
            .border(borderWidth, warnBorderColor, tileShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = zoomDesc },
    ) {
        if (bitmap != null && !bitmap.isRecycled) {
            val img = remember(bitmap, frameSeq) { bitmap.asImageBitmap() }
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier
                .align(badgeAlignment)
                .padding(4.dp)
                .background(Color(0xCC09101E), RoundedCornerShape(7.dp))
                .border(1.dp, badgeBorder, RoundedCornerShape(7.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                text = badgeText,
                color = Color.White,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CenterVf3CarTile(
    carColor: CarColor,
    leftSignal: Boolean,
    rightSignal: Boolean,
    blinkAlpha: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val shape = RoundedCornerShape(10.dp)
    val bayBg = if (palette.isNight) Color(0xFF10192B) else Color(0xFF162238)
    val borderColor = if (palette.isNight) Color(0x664A6FA5) else Color(0x9938BDF8)
    val bodyColor = carColor.swatch
    val centerDesc = stringResource(R.string.cd_cam_quad_center_car)

    Box(
        modifier
            .clip(shape)
            .background(bayBg, shape)
            .border(1.5.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = centerDesc },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val cw = (size.width * 0.44f).coerceIn(28f, size.width * 0.56f)
            val ch = (size.height * 0.78f).coerceIn(48f, size.height * 0.88f)
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val left = cx - cw * 0.5f
            val top = cy - ch * 0.5f

            // Subtle ground halo under the ego VF3.
            drawRoundRect(
                color = Color(0x3338BDF8),
                topLeft = Offset(left - 5f, top - 5f),
                size = Size(cw + 10f, ch + 10f),
                cornerRadius = CornerRadius(14f, 14f),
            )
            // 4 wheels protruding slightly from fenders.
            val wheelW = 4.5f
            val wheelH = ch * 0.19f
            val wheelColor = Color(0xFF0A0D14)
            drawRoundRect(wheelColor, Offset(left - wheelW + 1f, top + ch * 0.14f), Size(wheelW, wheelH), CornerRadius(2f))
            drawRoundRect(wheelColor, Offset(left + cw - 1f, top + ch * 0.14f), Size(wheelW, wheelH), CornerRadius(2f))
            drawRoundRect(wheelColor, Offset(left - wheelW + 1f, top + ch * 0.67f), Size(wheelW, wheelH), CornerRadius(2f))
            drawRoundRect(wheelColor, Offset(left + cw - 1f, top + ch * 0.67f), Size(wheelW, wheelH), CornerRadius(2f))

            // VF3 boxy top-down body painted in the user's chosen Settings carColor.
            drawRoundRect(
                color = bodyColor,
                topLeft = Offset(left, top),
                size = Size(cw, ch),
                cornerRadius = CornerRadius(cw * 0.24f, cw * 0.24f),
            )
            drawRoundRect(
                color = Color(0xAA0A101C),
                topLeft = Offset(left, top),
                size = Size(cw, ch),
                cornerRadius = CornerRadius(cw * 0.24f, cw * 0.24f),
                style = Stroke(width = 1.6f),
            )
            // Front windshield + panoramic dark cabin roof + rear glass.
            val glassInset = cw * 0.14f
            drawRoundRect(
                color = Color(0xDD131D30),
                topLeft = Offset(left + glassInset, top + ch * 0.22f),
                size = Size(cw - glassInset * 2f, ch * 0.54f),
                cornerRadius = CornerRadius(cw * 0.14f, cw * 0.14f),
            )
            // Roof panel tint inside cabin.
            val roofInset = cw * 0.21f
            drawRoundRect(
                color = bodyColor.copy(alpha = 0.72f),
                topLeft = Offset(left + roofInset, top + ch * 0.36f),
                size = Size(cw - roofInset * 2f, ch * 0.30f),
                cornerRadius = CornerRadius(cw * 0.08f, cw * 0.08f),
            )
            // Headlights (front = top) & taillights (rear = bottom).
            val lampW = cw * 0.24f
            val lampH = 3.5f
            drawRoundRect(Color(0xFFF8FAFC), Offset(left + cw * 0.10f, top + 1.5f), Size(lampW, lampH), CornerRadius(2f))
            drawRoundRect(Color(0xFFF8FAFC), Offset(left + cw * 0.66f, top + 1.5f), Size(lampW, lampH), CornerRadius(2f))
            drawRoundRect(Color(0xFFEF4444), Offset(left + cw * 0.10f, top + ch - lampH - 1.5f), Size(lampW, lampH), CornerRadius(2f))
            drawRoundRect(Color(0xFFEF4444), Offset(left + cw * 0.66f, top + ch - lampH - 1.5f), Size(lampW, lampH), CornerRadius(2f))

            // Synchronized animated Left / Right turn-signal glow strips on either side of the car.
            if (leftSignal && blinkAlpha > 0f) {
                val amber = Color(0xFFFFB020).copy(alpha = blinkAlpha)
                drawRoundRect(amber, Offset(3f, top + ch * 0.08f), Size(5f, ch * 0.84f), CornerRadius(3f))
                drawCircle(amber, radius = 4.5f, center = Offset(left + 2f, top + 5f))
                drawCircle(amber, radius = 4.5f, center = Offset(left + 2f, top + ch - 5f))
            }
            if (rightSignal && blinkAlpha > 0f) {
                val amber = Color(0xFFFFB020).copy(alpha = blinkAlpha)
                drawRoundRect(amber, Offset(size.width - 8f, top + ch * 0.08f), Size(5f, ch * 0.84f), CornerRadius(3f))
                drawCircle(amber, radius = 4.5f, center = Offset(left + cw - 2f, top + 5f))
                drawCircle(amber, radius = 4.5f, center = Offset(left + cw - 2f, top + ch - 5f))
            }
        }
    }
}

@Composable
private fun AdasArLiveOverlay(
    showFallbackVideo: Boolean,
    feedMode: CameraFeedMode,
    frontQuadrant: CameraQuadrant?,
    cameraAngle: CameraViewAngle,
    quadOrder: List<Int>,
    quadRotations: List<Int>,
    bufWidth: Int,
    bufHeight: Int,
    viewRoi: NormalizedRoi,
    viewRotationDeg: Int,
    shape: RoundedCornerShape,
    speedFlow: kotlinx.coroutines.flow.Flow<Int?>,
    speedLimit: Int?,
    audioAlertEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val detect by DetectionBus.frames.collectAsStateWithLifecycle()
    val previewActive by DetectGate.previewActiveFlow.collectAsStateWithLifecycle()
    val speed by speedFlow.collectAsStateWithLifecycle(initialValue = null)
    val overspeedLatch = remember { OverspeedLatch() }
    val overspeed = overspeedLatch.update(speed, speedLimit)
    val corridorPath = remember { Path() }
    val textPaint = remember { createHudTextPaint() }
    val placedPills = remember { List(4) { PlacedPill() } }
    val cropCache = remember { ArCropCache() }

    val alert = remember(detect, speed, speedLimit, overspeed) {
        selectEmergencyAlert(
            frame = detect,
            currentSpeedKmh = speed,
            speedLimitKmh = speedLimit,
            wasOverspeeding = overspeed,
        )
    }
    val frontWarn = detect?.tracks?.maxOfOrNull { it.warning.level } ?: WarnLevel.NONE
    val surroundWarn = detect?.surround?.highestRiskLevel ?: WarnLevel.NONE
    val maxWarn = if (surroundWarn.ordinal > frontWarn.ordinal) surroundWarn else frontWarn
    val borderColor = when {
        alert?.kind?.isCritical == true || maxWarn == WarnLevel.RED -> Home.red
        alert != null || maxWarn == WarnLevel.ORANGE -> Color(0xFFFF9800)
        else -> Color(0x5538BDF8)
    }
    val borderWidth = if (alert?.kind?.isCritical == true || maxWarn == WarnLevel.RED) 3.dp else 1.dp

    AdasAlertBeeper(alert = alert, enabled = audioAlertEnabled)

    Box(modifier.border(borderWidth, borderColor, shape)) {
        if (showFallbackVideo && !previewActive) {
            val fallbackBitmap = detect?.bitmap
            if (fallbackBitmap != null && !fallbackBitmap.isRecycled) {
                val img = remember(fallbackBitmap) { fallbackBitmap.asImageBitmap() }
                Image(
                    bitmap = img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            val densityScale = size.height / CAR_VIEW_H
            drawArOverlay(
                frame = detect,
                feedMode = feedMode,
                frontQuadrant = frontQuadrant,
                cameraAngle = cameraAngle,
                quadOrder = quadOrder,
                quadRotations = quadRotations,
                previewActive = previewActive,
                bufWidth = bufWidth,
                bufHeight = bufHeight,
                viewRoi = viewRoi,
                viewRotationDeg = viewRotationDeg,
                cropCache = cropCache,
                densityScale = densityScale,
                corridorPath = corridorPath,
                textPaint = textPaint,
                placedPills = placedPills,
            )
            // Peripheral 4-way edge alerts when a non-visible camera side has ORANGE/RED hazard
            // (anchored at outer bezel & hood zone so horizon 44..272 dp stays 100% unobstructed).
            if (feedMode == CameraFeedMode.QUAD_2X2 && cameraAngle != CameraViewAngle.ALL_4) {
                detect?.surround?.let { surround ->
                    drawArPeripheralAlerts(
                        surround = surround,
                        activeAngle = cameraAngle,
                        hasBannerAtTop = alert != null,
                        densityScale = densityScale,
                        textPaint = textPaint,
                    )
                }
            }
        }

        if (alert != null) {
            AdasEmergencyBanner(
                alert = alert,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 48.dp, start = 14.dp, end = 14.dp),
            )
        }
    }
}

/**
 * Top-down ADAS Simulation viewport enclosed in a dark asphalt rounded surface consistent with
 * [AdasArViewport] so white/yellow lanes stay ultra-high-contrast in DAY sunlight.
 * The VF3 car is lifted above the bottom switcher dock and the switcher sits on the top z-layer.
 */
@Composable
private fun AdasSimulationViewport(
    photo: Int?,
    importedBitmap: ImageBitmap?,
    vector: CarModel,
    carDesc: String,
    speedFlow: kotlinx.coroutines.flow.Flow<Int?>,
    speedLimit: Int?,
    signs: List<CarSign>,
    audioAlertEnabled: Boolean,
    onSelectMode: (AdasViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val speed by speedFlow.collectAsStateWithLifecycle(initialValue = null)
    val speedKmh = speed?.toFloat()
    val overspeedLatch = remember { OverspeedLatch() }
    val overspeed = overspeedLatch.update(speed, speedLimit)
    val targetRangeM = displayMapRangeM(speedKmh, fallbackRangeM = 24f)
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(shape)
            .background(ASPHALT_BG, shape),
    ) {
        // Isolated live-frame simulation canvas + dynamic border + emergency alert banner/beep.
        DetectMapCanvas(
            speedKmh = speedKmh,
            speedInt = speed,
            speedLimit = speedLimit,
            overspeed = overspeed,
            shape = shape,
            audioAlertEnabled = audioAlertEnabled,
            modifier = Modifier.fillMaxSize().clipToBounds(),
        )

        // Ego VF3 car lifted cleanly above the bottom 44 dp switcher dock (zero overlap).
        EgoCarGraphic(
            photo = photo,
            importedBitmap = importedBitmap,
            vector = vector,
            carDesc = carDesc,
            liftedForDock = true,
            modifier = Modifier.fillMaxSize(),
        )

        // Top HUD bar inside the asphalt viewport: status pill (left) + compact 36 dp signs (right).
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AdasStatusPillLive(rangeSuffix = "${targetRangeM.roundToInt()}m")
            if (signs.isNotEmpty()) {
                SignRow(
                    signs = signs,
                    overspeed = overspeed,
                    maxSignSize = 36.dp,
                    modifier = Modifier.height(38.dp),
                )
            }
        }

        // Top z-layer bottom switcher dock so VF3 graphic never covers or collides with it.
        AdasModeSwitcher(
            mode = AdasViewMode.SIMULATION,
            onSelectMode = onSelectMode,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
        )
    }
}

private fun DrawScope.drawArOverlay(
    frame: Frame?,
    feedMode: CameraFeedMode,
    frontQuadrant: CameraQuadrant?,
    cameraAngle: CameraViewAngle,
    quadOrder: List<Int>,
    quadRotations: List<Int>,
    previewActive: Boolean,
    bufWidth: Int,
    bufHeight: Int,
    viewRoi: NormalizedRoi,
    viewRotationDeg: Int,
    cropCache: ArCropCache,
    densityScale: Float,
    corridorPath: Path,
    textPaint: android.graphics.Paint,
    placedPills: List<PlacedPill>,
) {
    val f = frame ?: return
    val srcW = f.frameWidth.toFloat()
    val srcH = f.frameHeight.toFloat()
    if (srcW <= 0f || srcH <= 0f) return
    if (previewActive && bufWidth > 0 && bufHeight > 0) {
        cropCache.ensureUpdated(size.width, size.height, bufWidth.toFloat(), bufHeight.toFloat(), viewRoi, viewRotationDeg)
    } else {
        cropCache.ensureUpdated(size.width, size.height, srcW, srcH, NormalizedRoi.FULL, rotationDeg = 0)
    }

    val effectiveAngle = if (feedMode == CameraFeedMode.SINGLE_FULL) CameraViewAngle.FRONT else cameraAngle

    // Special 2×2 overview (`ALL_4`): project each of the 4 sides strictly inside its own quadrant.
    if (effectiveAngle == CameraViewAngle.ALL_4) {
        drawQuadAll4Tracks(
            frame = f,
            srcW = srcW,
            srcH = srcH,
            frontQuadrant = frontQuadrant,
            quadOrder = quadOrder,
            quadRotations = quadRotations,
            cropCache = cropCache,
            densityScale = densityScale,
            textPaint = textPaint,
        )
        return
    }

    // 1. AR perspective lane corridor ONLY when viewing the front camera.
    if (effectiveAngle == CameraViewAngle.FRONT) {
        f.lane?.let { lane ->
            val ink = Color(OverlayRenderer.colorFor(lane.level))
            val blX = cropCache.mapFrameX(lane.leftAt(lane.bottomY), srcW)
            val brX = cropCache.mapFrameX(lane.rightAt(lane.bottomY), srcW)
            val tlX = cropCache.mapFrameX(lane.leftAt(lane.topY), srcW)
            val trX = cropCache.mapFrameX(lane.rightAt(lane.topY), srcW)
            val topY = cropCache.mapFrameY(lane.topY, srcH)
            val botY = cropCache.mapFrameY(lane.bottomY, srcH)
            corridorPath.rewind()
            corridorPath.moveTo(blX, botY)
            corridorPath.lineTo(tlX, topY)
            corridorPath.lineTo(trX, topY)
            corridorPath.lineTo(brX, botY)
            corridorPath.close()
            drawPath(corridorPath, ink.copy(alpha = 0.16f))
            val strokeW = 3.2f * densityScale
            drawLine(ink.copy(alpha = 0.90f), Offset(blX, botY), Offset(tlX, topY), strokeW)
            drawLine(ink.copy(alpha = 0.90f), Offset(brX, botY), Offset(trX, topY), strokeW)
        }
    }

    // 2. Render pre-sorted top-4 tracks belonging strictly to the active camera angle.
    val activeTracks: List<Track> = when (effectiveAngle) {
        CameraViewAngle.FRONT -> f.surround.front.topTracks.ifEmpty { f.arTracks }
        CameraViewAngle.LEFT -> f.surround.left.topTracks
        CameraViewAngle.RIGHT -> f.surround.right.topTracks
        CameraViewAngle.REAR -> f.surround.rear.topTracks
        CameraViewAngle.ALL_4 -> emptyList()
    }
    var placedCount = 0
    val minY = 48f * densityScale
    val textSizePx = 15f * densityScale
    textPaint.textSize = textSizePx
    val padX = 8f * densityScale
    val pillH = 23f * densityScale
    val maxY = (size.height - 62f * densityScale - pillH).coerceAtLeast(minY)

    for (t in activeTracks) {
        val w = t.warning
        val l = cropCache.mapFrameX(w.left, srcW)
        val top = cropCache.mapFrameY(w.top, srcH)
        val r = cropCache.mapFrameX(w.right, srcW)
        val b = cropCache.mapFrameY(w.bottom, srcH)
        val bw = (r - l).coerceAtLeast(18f * densityScale)
        val bh = (b - top).coerceAtLeast(18f * densityScale)
        val ink = Color(OverlayRenderer.colorFor(w.level))
        val alpha = t.hold.coerceIn(0.25f, 1f)
        val edge = ink.copy(alpha = alpha)
        val strokeW = (if (w.level == WarnLevel.RED) 3.4f else 2.5f) * densityScale
        val corner = (minOf(bw, bh) * 0.24f).coerceIn(9f * densityScale, 24f * densityScale)

        drawRoundRect(
            ink.copy(alpha = 0.14f * alpha),
            Offset(l, top),
            Size(bw, bh),
            CornerRadius(6f * densityScale),
        )
        drawLine(edge, Offset(l, top), Offset(l + corner, top), strokeW)
        drawLine(edge, Offset(l, top), Offset(l, top + corner), strokeW)
        drawLine(edge, Offset(r - corner, top), Offset(r, top), strokeW)
        drawLine(edge, Offset(r, top), Offset(r, top + corner), strokeW)
        drawLine(edge, Offset(l, b - corner), Offset(l, b), strokeW)
        drawLine(edge, Offset(l, b), Offset(l + corner, b), strokeW)
        drawLine(edge, Offset(r - corner, b), Offset(r, b), strokeW)
        drawLine(edge, Offset(r, b - corner), Offset(r, b), strokeW)

        // Crisp bold white 15sp distance tag with collision avoidance in dense traffic.
        if (w.distanceM.isFinite() && w.distanceM > 0f) {
            val tag = "${arClassShortLabel(w.objectClass)} ${w.distanceM.roundToInt()}m"
            val textW = textPaint.measureText(tag)
            val pillW = textW + padX * 2f
            val pillX = l.coerceIn(6f * densityScale, (size.width - pillW - 6f * densityScale).coerceAtLeast(6f * densityScale))
            val preferredY = top - pillH - 4f * densityScale
            val pillY = resolvePillY(
                preferredY = preferredY,
                pillX = pillX,
                pillW = pillW,
                pillH = pillH,
                placed = placedPills,
                placedCount = placedCount,
                minY = minY,
                maxY = maxY,
                gapPx = 4f * densityScale,
            )
            if (placedCount < placedPills.size) {
                placedPills[placedCount].apply {
                    x = pillX
                    y = pillY
                    this.w = pillW
                    h = pillH
                }
                placedCount++
            }
            drawRoundRect(
                Color(0xE609101E).copy(alpha = (0.92f * alpha).coerceIn(0f, 1f)),
                Offset(pillX, pillY),
                Size(pillW, pillH),
                CornerRadius(8f * densityScale),
            )
            drawRoundRect(
                edge,
                Offset(pillX, pillY),
                Size(pillW, pillH),
                CornerRadius(8f * densityScale),
                style = Stroke(1.8f * densityScale),
            )
            textPaint.color = android.graphics.Color.argb((255 * alpha).toInt().coerceIn(0, 255), 255, 255, 255)
            drawContext.canvas.nativeCanvas.drawText(
                tag,
                pillX + padX,
                pillY + pillH - 5.5f * densityScale,
                textPaint,
            )
        }
    }
}

/**
 * Projects all 4 surround directions into their exact 2×2 cells when viewing `ALL_4` mosaic,
 * inverse-mapping each straightened AI bounding box back into the unrotated quadrant orientation
 * with zero per-frame allocations.
 */
private fun DrawScope.drawQuadAll4Tracks(
    frame: Frame,
    srcW: Float,
    srcH: Float,
    frontQuadrant: CameraQuadrant?,
    quadOrder: List<Int>,
    quadRotations: List<Int>,
    cropCache: ArCropCache,
    densityScale: Float,
    textPaint: android.graphics.Paint,
) {
    textPaint.textSize = 12f * densityScale
    val padX = 5f * densityScale
    val pillH = 17f * densityScale
    for (side in SurroundSide.entries) {
        val summary = frame.surround.summaryFor(side)
        val tracks = if (side == SurroundSide.FRONT) summary.topTracks.ifEmpty { frame.arTracks } else summary.topTracks
        if (tracks.isEmpty()) continue
        val angle = side.toCameraViewAngle()
        val qRoi = normalizedRoi(CameraFeedMode.QUAD_2X2, angle, frontQuadrant, quadOrder)
        val sideRot = rotationForAngle(CameraFeedMode.QUAD_2X2, angle, quadRotations)
        for (t in tracks) {
            val w = t.warning
            val u0 = (w.left / srcW).coerceIn(0f, 1f)
            val v0 = (w.top / srcH).coerceIn(0f, 1f)
            val u1 = (w.right / srcW).coerceIn(u0, 1f)
            val v1 = (w.bottom / srcH).coerceIn(v0, 1f)
            val su0: Float
            val sv0: Float
            val su1: Float
            val sv1: Float
            when (sideRot) {
                90 -> {
                    su0 = v0; sv0 = 1f - u1; su1 = v1; sv1 = 1f - u0
                }
                180 -> {
                    su0 = 1f - u1; sv0 = 1f - v1; su1 = 1f - u0; sv1 = 1f - v0
                }
                270 -> {
                    su0 = 1f - v1; sv0 = u0; su1 = 1f - v0; sv1 = u1
                }
                else -> {
                    su0 = u0; sv0 = v0; su1 = u1; sv1 = v1
                }
            }
            val l = cropCache.mapSubNormX(su0, qRoi)
            val top = cropCache.mapSubNormY(sv0, qRoi)
            val r = cropCache.mapSubNormX(su1, qRoi)
            val b = cropCache.mapSubNormY(sv1, qRoi)
            val bw = (r - l).coerceAtLeast(10f * densityScale)
            val bh = (b - top).coerceAtLeast(10f * densityScale)
            val ink = Color(OverlayRenderer.colorFor(w.level))
            val alpha = t.hold.coerceIn(0.25f, 1f)
            val edge = ink.copy(alpha = alpha)
            val strokeW = (if (w.level == WarnLevel.RED) 2.4f else 1.8f) * densityScale
            drawRoundRect(
                ink.copy(alpha = 0.14f * alpha),
                Offset(l, top),
                Size(bw, bh),
                CornerRadius(4f * densityScale),
            )
            drawRoundRect(
                edge,
                Offset(l, top),
                Size(bw, bh),
                CornerRadius(4f * densityScale),
                style = Stroke(strokeW),
            )
            if (w.distanceM.isFinite() && w.distanceM > 0f) {
                val tag = "${w.distanceM.roundToInt()}m"
                val pillW = textPaint.measureText(tag) + padX * 2f
                val pillX = l.coerceIn(4f * densityScale, (size.width - pillW - 4f * densityScale).coerceAtLeast(4f * densityScale))
                val pillY = (top - pillH - 2f * densityScale).coerceIn(4f * densityScale, (size.height - pillH - 4f * densityScale).coerceAtLeast(4f * densityScale))
                drawRoundRect(
                    Color(0xE009101E),
                    Offset(pillX, pillY),
                    Size(pillW, pillH),
                    CornerRadius(5f * densityScale),
                )
                textPaint.color = android.graphics.Color.argb((255 * alpha).toInt().coerceIn(0, 255), 255, 255, 255)
                drawContext.canvas.nativeCanvas.drawText(tag, pillX + padX, pillY + pillH - 4f * densityScale, textPaint)
            }
        }
    }
}

/**
 * Draws peripheral bezel glow strips + compact distance pills (`◀ Xm`, `Xm ▶`, `▼ Xm`, `▲ Xm`)
 * when an off-screen camera direction has an `ORANGE` or `RED` hazard. Anchored strictly on the
 * outer bezel and lower hood zone (above the 48 dp bottom dock) so the horizon stays 100% clear.
 */
private fun DrawScope.drawArPeripheralAlerts(
    surround: SurroundSnapshot,
    activeAngle: CameraViewAngle,
    hasBannerAtTop: Boolean,
    densityScale: Float,
    textPaint: android.graphics.Paint,
) {
    val barThickness = 6f * densityScale
    val hoodPillY = size.height - 84f * densityScale
    val pillH = 24f * densityScale
    val padX = 9f * densityScale
    textPaint.textSize = 14f * densityScale

    fun drawEdgePill(label: String, x: Float, y: Float, ink: Color) {
        val pillW = textPaint.measureText(label) + padX * 2f
        val clampedX = x.coerceIn(8f * densityScale, (size.width - pillW - 8f * densityScale).coerceAtLeast(8f * densityScale))
        drawRoundRect(Color(0xEB09101E), Offset(clampedX, y), Size(pillW, pillH), CornerRadius(10f * densityScale))
        drawRoundRect(ink, Offset(clampedX, y), Size(pillW, pillH), CornerRadius(10f * densityScale), style = Stroke(2f * densityScale))
        textPaint.color = android.graphics.Color.WHITE
        drawContext.canvas.nativeCanvas.drawText(label, clampedX + padX, y + pillH - 6f * densityScale, textPaint)
    }

    // Left blind-spot peripheral warning
    if (activeAngle != CameraViewAngle.LEFT && surround.left.level >= WarnLevel.ORANGE) {
        val ink = if (surround.left.level == WarnLevel.RED) Home.red else Color(0xFFFF9800)
        drawRect(ink.copy(alpha = 0.88f), Offset(0f, 52f * densityScale), Size(barThickness, size.height - 116f * densityScale))
        val dist = surround.left.closestRoundedM
        val label = if (dist != null) "◀ ${dist}m" else "◀"
        drawEdgePill(label, 10f * densityScale, hoodPillY, ink)
    }

    // Right blind-spot peripheral warning
    if (activeAngle != CameraViewAngle.RIGHT && surround.right.level >= WarnLevel.ORANGE) {
        val ink = if (surround.right.level == WarnLevel.RED) Home.red else Color(0xFFFF9800)
        drawRect(ink.copy(alpha = 0.88f), Offset(size.width - barThickness, 52f * densityScale), Size(barThickness, size.height - 116f * densityScale))
        val dist = surround.right.closestRoundedM
        val label = if (dist != null) "${dist}m ▶" else "▶"
        val pillW = textPaint.measureText(label) + padX * 2f
        drawEdgePill(label, size.width - pillW - 10f * densityScale, hoodPillY, ink)
    }

    // Rear approach peripheral warning (strictly above the 48 dp bottom dock)
    if (activeAngle != CameraViewAngle.REAR && surround.rear.level >= WarnLevel.ORANGE) {
        val ink = if (surround.rear.level == WarnLevel.RED) Home.red else Color(0xFFFF9800)
        val stripW = size.width * 0.38f
        drawRoundRect(
            ink.copy(alpha = 0.88f),
            Offset((size.width - stripW) * 0.5f, size.height - 58f * densityScale),
            Size(stripW, 4.5f * densityScale),
            CornerRadius(3f * densityScale),
        )
        val dist = surround.rear.closestRoundedM
        val label = if (dist != null) "▼ ${dist}m" else "▼"
        val pillW = textPaint.measureText(label) + padX * 2f
        drawEdgePill(label, (size.width - pillW) * 0.5f, hoodPillY, ink)
    }

    // Forward peripheral warning when driver is temporarily viewing Left/Right/Rear
    if (activeAngle != CameraViewAngle.FRONT && surround.front.level >= WarnLevel.ORANGE && !hasBannerAtTop) {
        val ink = if (surround.front.level == WarnLevel.RED) Home.red else Color(0xFFFF9800)
        val stripW = size.width * 0.38f
        drawRoundRect(
            ink.copy(alpha = 0.88f),
            Offset((size.width - stripW) * 0.5f, 44f * densityScale),
            Size(stripW, 4.5f * densityScale),
            CornerRadius(3f * densityScale),
        )
        val dist = surround.front.closestRoundedM
        val label = if (dist != null) "▲ ${dist}m" else "▲"
        val pillW = textPaint.measureText(label) + padX * 2f
        drawEdgePill(label, (size.width - pillW) * 0.5f, 52f * densityScale, ink)
    }
}

private fun arClassShortLabel(c: ObjectClass): String = when (c) {
    ObjectClass.PEDESTRIAN -> "Người"
    ObjectClass.MOTORCYCLE -> "Xe máy"
    ObjectClass.CAR -> "Ô tô"
    ObjectClass.TRUCK -> "Xe tải"
}

/**
 * Isolated composable subscribing to [DetectionBus.frames] for Simulation mode so high-frequency
 * detections only redraw this Canvas without recomposing the VF3 photo, top signs, or switcher.
 */
@Composable
private fun DetectMapCanvas(
    speedKmh: Float?,
    speedInt: Int?,
    speedLimit: Int?,
    overspeed: Boolean,
    shape: RoundedCornerShape,
    audioAlertEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val detect by DetectionBus.frames.collectAsStateWithLifecycle()
    val targetRangeM = displayMapRangeM(speedKmh, fallbackRangeM = detect?.rangeM ?: 24f)
    val scratchPath = remember { Path() }
    val textPaint = remember { createHudTextPaint() }

    val alert = remember(detect, speedInt, speedLimit, overspeed) {
        selectEmergencyAlert(
            frame = detect,
            currentSpeedKmh = speedInt,
            speedLimitKmh = speedLimit,
            wasOverspeeding = overspeed,
        )
    }
    val frontWarn = detect?.tracks?.maxOfOrNull { it.warning.level } ?: WarnLevel.NONE
    val surroundWarn = detect?.surround?.highestRiskLevel ?: WarnLevel.NONE
    val maxWarn = if (surroundWarn.ordinal > frontWarn.ordinal) surroundWarn else frontWarn
    val borderColor = when {
        alert?.kind?.isCritical == true || maxWarn == WarnLevel.RED -> Home.red
        alert != null || maxWarn == WarnLevel.ORANGE -> Color(0xFFFF9800)
        else -> Color(0x5538BDF8)
    }
    val borderWidth = if (alert?.kind?.isCritical == true || maxWarn == WarnLevel.RED) 3.dp else 1.dp

    AdasAlertBeeper(alert = alert, enabled = audioAlertEnabled)

    Box(modifier.border(borderWidth, borderColor, shape)) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            val sx = size.width / (CAR_BOX_W - 16f)
            val sy = size.height / (CAR_VIEW_H - 8f)
            val panel = MapPanel(MAP_LEFT * sx, MAP_TOP * sy, MAP_W * sx, MAP_H * sy, targetRangeM)

            // High-contrast perspective asphalt road surface (always readable in DAY & NIGHT)
            scratchPath.rewind()
            scratchPath.moveTo(panel.left + panel.w * 0.12f, panel.bottom)
            scratchPath.lineTo(panel.left + panel.w * 0.34f, panel.top + panel.h * 0.06f)
            scratchPath.lineTo(panel.left + panel.w * 0.66f, panel.top + panel.h * 0.06f)
            scratchPath.lineTo(panel.left + panel.w * 0.88f, panel.bottom)
            scratchPath.close()
            drawPath(scratchPath, ASPHALT_ROAD)

            if (detect?.lane == null) {
                val guideColor = Color(0xFF38BDF8).copy(alpha = 0.45f)
                val sw = 3f * sy
                drawLine(
                    guideColor,
                    Offset(panel.left + panel.w * 0.16f, panel.bottom),
                    Offset(panel.left + panel.w * 0.35f, panel.top + panel.h * 0.08f),
                    sw,
                )
                drawLine(
                    guideColor,
                    Offset(panel.left + panel.w * 0.84f, panel.bottom),
                    Offset(panel.left + panel.w * 0.65f, panel.top + panel.h * 0.08f),
                    sw,
                )
            }
            detectMap(detect, panel, scale = sy, speedKmh = speedKmh, quadPath = scratchPath, textPaint = textPaint)

            // 4-way surround BSD & rear radar arcs around the VF3 silhouette (strictly above bottom dock).
            detect?.surround?.let { surround ->
                drawSimulationSurroundArcs(
                    surround = surround,
                    sx = sx,
                    sy = sy,
                    textPaint = textPaint,
                )
            }
        }

        if (alert != null) {
            AdasEmergencyBanner(
                alert = alert,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 48.dp, start = 14.dp, end = 14.dp),
            )
        }
    }
}

/**
 * Draws side Blind-Spot Detection (BSD) arcs beside the VF3 flanks and a rear-approach warning arc
 * behind the VF3 bumper, kept strictly above the bottom mode switcher (`y <= 298 dp`).
 */
private fun DrawScope.drawSimulationSurroundArcs(
    surround: SurroundSnapshot,
    sx: Float,
    sy: Float,
    textPaint: android.graphics.Paint,
) {
    val cx = size.width * 0.5f
    val egoCenterY = 222f * sy
    val sideRadiusX = 112f * sx
    val sideRadiusY = 66f * sy
    val arcTopLeft = Offset(cx - sideRadiusX, egoCenterY - sideRadiusY)
    val arcSize = Size(sideRadiusX * 2f, sideRadiusY * 2f)
    val pillH = 22f * sy
    val padX = 7f * sx
    textPaint.textSize = 13f * sy

    fun drawSurroundPill(text: String, centerX: Float, topY: Float, ink: Color) {
        val pillW = textPaint.measureText(text) + padX * 2f
        val leftX = (centerX - pillW * 0.5f).coerceIn(6f * sx, (size.width - pillW - 6f * sx).coerceAtLeast(6f * sx))
        drawRoundRect(Color(0xEB09101E), Offset(leftX, topY), Size(pillW, pillH), CornerRadius(9f * sy))
        drawRoundRect(ink, Offset(leftX, topY), Size(pillW, pillH), CornerRadius(9f * sy), style = Stroke(1.8f * sy))
        textPaint.color = android.graphics.Color.WHITE
        drawContext.canvas.nativeCanvas.drawText(text, leftX + padX, topY + pillH - 5.5f * sy, textPaint)
    }

    fun arcColor(summary: SideRiskSummary): Color? = when (summary.level) {
        WarnLevel.RED -> Home.red
        WarnLevel.ORANGE -> Color(0xFFFF9800)
        WarnLevel.YELLOW -> Color(0xFFFFC107)
        WarnLevel.NONE -> null
    }

    fun drawSurroundVehicleGlyph(
        track: Track,
        vx: Float,
        vy: Float,
        ink: Color,
    ) {
        val alpha = track.hold.coerceIn(0.35f, 1f)
        val (vw, vh) = when (track.warning.objectClass) {
            ObjectClass.TRUCK -> 26f * sx to 48f * sy
            ObjectClass.CAR -> 22f * sx to 38f * sy
            ObjectClass.MOTORCYCLE -> 13f * sx to 26f * sy
            ObjectClass.PEDESTRIAN -> 14f * sx to 14f * sy
        }
        val body = ink.copy(alpha = 0.42f * alpha)
        val edge = ink.copy(alpha = alpha)
        val tl = Offset(vx - vw * 0.5f, vy - vh * 0.5f)
        val radius = if (track.warning.objectClass == ObjectClass.PEDESTRIAN) vw * 0.5f else vw * 0.28f
        drawRoundRect(body, tl, Size(vw, vh), CornerRadius(radius))
        drawRoundRect(edge, tl, Size(vw, vh), CornerRadius(radius), style = Stroke(2f * sy))
    }

    // Left blind-spot radar arc + detected side vehicle silhouettes
    arcColor(surround.left)?.let { ink ->
        val strong = surround.left.level >= WarnLevel.ORANGE
        val outerW = (if (surround.left.level == WarnLevel.RED) 7.5f else 5.5f) * sx
        drawArc(
            color = ink.copy(alpha = if (strong) 0.28f else 0.14f),
            startAngle = 148f,
            sweepAngle = 64f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = 18f * sx),
        )
        drawArc(
            color = ink.copy(alpha = if (strong) 0.95f else 0.45f),
            startAngle = 148f,
            sweepAngle = 64f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = outerW),
        )
        surround.left.topTracks.take(2).forEachIndexed { idx, track ->
            val dist = track.warning.distanceM.coerceIn(1f, 18f)
            val normDist = (dist / 18f).coerceIn(0f, 1f)
            val vx = (cx - sideRadiusX - (18f + normDist * 56f) * sx).coerceAtLeast(22f * sx)
            val vy = (egoCenterY + (idx * 26f - 12f) * sy).coerceIn(panelTopSafeY(sy), size.height - 72f * sy)
            drawSurroundVehicleGlyph(track, vx, vy, ink)
        }
        if (strong) {
            val label = surround.left.closestRoundedM?.let { "◀ ${it}m" } ?: "◀ BSD"
            drawSurroundPill(label, cx - sideRadiusX - 44f * sx, egoCenterY - pillH * 0.5f, ink)
        }
    }

    // Right blind-spot radar arc + detected side vehicle silhouettes
    arcColor(surround.right)?.let { ink ->
        val strong = surround.right.level >= WarnLevel.ORANGE
        val outerW = (if (surround.right.level == WarnLevel.RED) 7.5f else 5.5f) * sx
        drawArc(
            color = ink.copy(alpha = if (strong) 0.28f else 0.14f),
            startAngle = -32f,
            sweepAngle = 64f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = 18f * sx),
        )
        drawArc(
            color = ink.copy(alpha = if (strong) 0.95f else 0.45f),
            startAngle = -32f,
            sweepAngle = 64f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = outerW),
        )
        surround.right.topTracks.take(2).forEachIndexed { idx, track ->
            val dist = track.warning.distanceM.coerceIn(1f, 18f)
            val normDist = (dist / 18f).coerceIn(0f, 1f)
            val vx = (cx + sideRadiusX + (18f + normDist * 56f) * sx).coerceAtMost(size.width - 22f * sx)
            val vy = (egoCenterY + (idx * 26f - 12f) * sy).coerceIn(panelTopSafeY(sy), size.height - 72f * sy)
            drawSurroundVehicleGlyph(track, vx, vy, ink)
        }
        if (strong) {
            val label = surround.right.closestRoundedM?.let { "${it}m ▶" } ?: "BSD ▶"
            drawSurroundPill(label, cx + sideRadiusX + 44f * sx, egoCenterY - pillH * 0.5f, ink)
        }
    }

    // Rear bumper approach arc + rear vehicle silhouette + distance pill above bottom switcher
    arcColor(surround.rear)?.let { ink ->
        val strong = surround.rear.level >= WarnLevel.ORANGE
        val rearArcRx = 86f * sx
        val rearArcRy = 34f * sy
        val rearArcCenterY = 256f * sy
        val rearTopLeft = Offset(cx - rearArcRx, rearArcCenterY - rearArcRy)
        val rearArcSize = Size(rearArcRx * 2f, rearArcRy * 2f)
        val outerW = (if (surround.rear.level == WarnLevel.RED) 6.5f else 4.5f) * sy
        drawArc(
            color = ink.copy(alpha = if (strong) 0.28f else 0.14f),
            startAngle = 52f,
            sweepAngle = 76f,
            useCenter = false,
            topLeft = rearTopLeft,
            size = rearArcSize,
            style = Stroke(width = 14f * sy),
        )
        drawArc(
            color = ink.copy(alpha = if (strong) 0.95f else 0.45f),
            startAngle = 52f,
            sweepAngle = 76f,
            useCenter = false,
            topLeft = rearTopLeft,
            size = rearArcSize,
            style = Stroke(width = outerW),
        )
        surround.rear.topTracks.firstOrNull()?.let { track ->
            drawSurroundVehicleGlyph(track, cx, (rearArcCenterY + 18f * sy).coerceAtMost(size.height - 64f * sy), ink)
        }
        if (strong) {
            val label = surround.rear.closestRoundedM?.let { "▼ ${it}m" } ?: "▼ SAU"
            val pillTop = (size.height - 56f * sy - pillH).coerceAtLeast(rearArcCenterY + 6f * sy)
            drawSurroundPill(label, cx, pillTop, ink)
        }
    }
}

private fun panelTopSafeY(sy: Float): Float = (MAP_TOP + 24f) * sy

/** High-visibility unified emergency ADAS alert banner across all 4 surround directions. */
@Composable
private fun AdasEmergencyBanner(
    alert: AdasEmergencyAlert,
    modifier: Modifier = Modifier,
) {
    val bg = when (alert.kind) {
        AdasAlertKind.COLLISION,
        AdasAlertKind.BLIND_SPOT_LEFT,
        AdasAlertKind.BLIND_SPOT_RIGHT,
        AdasAlertKind.REAR_WARNING,
        AdasAlertKind.OVERSPEED -> Color(0xE6D32F2F)
        AdasAlertKind.BLIND_SPOT -> Color(0xE6E65100)
        AdasAlertKind.LANE_DEPARTURE -> Color(0xE6D97706)
    }
    val text = when (alert.kind) {
        AdasAlertKind.COLLISION -> stringResource(R.string.adas_alert_collision, alert.distanceM ?: 0)
        AdasAlertKind.BLIND_SPOT_LEFT -> stringResource(R.string.adas_alert_blindspot_left, alert.distanceM ?: 0)
        AdasAlertKind.BLIND_SPOT_RIGHT -> stringResource(R.string.adas_alert_blindspot_right, alert.distanceM ?: 0)
        AdasAlertKind.REAR_WARNING -> stringResource(R.string.adas_alert_rear, alert.distanceM ?: 0)
        AdasAlertKind.BLIND_SPOT -> stringResource(R.string.adas_alert_blindspot, alert.distanceM ?: 0)
        AdasAlertKind.LANE_DEPARTURE -> stringResource(R.string.adas_alert_lane)
        AdasAlertKind.OVERSPEED -> stringResource(R.string.adas_alert_overspeed, alert.speedLimitKmh ?: 0)
    }
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .background(bg, shape)
            .border(1.5.dp, Color.White.copy(alpha = 0.85f), shape)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Lifecycle-safe, rate-limited audible emergency beeper using [ToneGenerator].
 * Releases native AudioTrack handles unconditionally inside [DisposableEffect.onDispose].
 */
@Composable
private fun AdasAlertBeeper(alert: AdasEmergencyAlert?, enabled: Boolean) {
    val limiter = remember { AdasAlertRateLimiter() }
    val toneHolder = remember { mutableStateOf<ToneGenerator?>(null) }

    DisposableEffect(enabled) {
        if (enabled) {
            toneHolder.value = runCatching {
                ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
            }.getOrNull()
        }
        onDispose {
            toneHolder.value?.let { tg ->
                try { tg.stopTone() } catch (_: Throwable) {}
                try { tg.release() } catch (_: Throwable) {}
            }
            toneHolder.value = null
            limiter.reset()
        }
    }

    LaunchedEffect(alert, enabled) {
        if (!enabled || alert == null) return@LaunchedEffect
        val now = SystemClock.elapsedRealtime()
        if (!limiter.shouldBeep(alert.kind, now)) return@LaunchedEffect
        val tone = when (alert.kind) {
            AdasAlertKind.COLLISION,
            AdasAlertKind.BLIND_SPOT_LEFT,
            AdasAlertKind.BLIND_SPOT_RIGHT,
            AdasAlertKind.REAR_WARNING -> ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD
            AdasAlertKind.BLIND_SPOT,
            AdasAlertKind.OVERSPEED -> ToneGenerator.TONE_PROP_BEEP2
            AdasAlertKind.LANE_DEPARTURE -> ToneGenerator.TONE_PROP_BEEP
        }
        val durationMs = if (alert.kind.isCritical) 240 else 160
        try {
            toneHolder.value?.startTone(tone, durationMs)
        } catch (_: Throwable) {
        }
    }
}

@Composable
private fun AdasStatusPillLive(
    rangeSuffix: String?,
    modifier: Modifier = Modifier,
) {
    val detect by DetectionBus.frames.collectAsStateWithLifecycle()
    val source by DetectGate.sourceFlow.collectAsStateWithLifecycle()
    val errorReason by DetectGate.cameraErrorReasonFlow.collectAsStateWithLifecycle()
    AdasStatusPill(
        detect = detect,
        source = source,
        errorReason = errorReason,
        rangeSuffix = rangeSuffix,
        modifier = modifier,
    )
}

@Composable
private fun AdasStatusPill(
    detect: Frame?,
    source: AdasSource,
    errorReason: String?,
    rangeSuffix: String?,
    modifier: Modifier = Modifier,
) {
    val surroundTotal = detect?.surround?.let {
        it.front.objectCount + it.left.objectCount + it.right.objectCount + it.rear.objectCount
    } ?: 0
    val count = maxOf(detect?.tracks?.size ?: 0, surroundTotal)
    val frontWarn = detect?.tracks?.maxOfOrNull { it.warning.level } ?: WarnLevel.NONE
    val surroundWarn = detect?.surround?.highestRiskLevel ?: WarnLevel.NONE
    val maxWarn = if (surroundWarn.ordinal > frontWarn.ordinal) surroundWarn else frontWarn
    val baseText = when {
        count > 0 -> stringResource(R.string.adas_objects_detected, count)
        source == AdasSource.CAMERA -> stringResource(R.string.adas_camera_live)
        source == AdasSource.CAMERA_OPENING -> stringResource(R.string.adas_camera_opening)
        source == AdasSource.CAMERA_YIELDED -> stringResource(R.string.adas_camera_yielded)
        source == AdasSource.CAMERA_ERROR -> stringResource(R.string.adas_camera_error, errorReason ?: "HAL")
        detect != null -> stringResource(R.string.adas_scanning)
        else -> stringResource(R.string.adas_waiting_camera)
    }
    val statusText = if (rangeSuffix != null) "$baseText · $rangeSuffix" else baseText
    val dotColor = when {
        maxWarn == WarnLevel.RED -> Home.red
        maxWarn == WarnLevel.ORANGE -> Color(0xFFFF9800)
        maxWarn == WarnLevel.YELLOW -> Color(0xFFFFC107)
        source == AdasSource.CAMERA || detect != null -> Home.green
        source == AdasSource.CAMERA_ERROR -> Home.red
        source == AdasSource.CAMERA_YIELDED -> Color(0xFFF59E0B)
        else -> Color(0xFF38BDF8)
    }
    Row(
        modifier
            .background(Color(0xCC0D1628), RoundedCornerShape(14.dp))
            .border(1.dp, dotColor.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).background(dotColor, CircleShape))
        Text(statusText, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun AdasModeSwitcher(
    mode: AdasViewMode,
    onSelectMode: (AdasViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val arDesc = stringResource(R.string.cd_adas_mode_ar)
    val simDesc = stringResource(R.string.cd_adas_mode_sim)
    val trackShape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .height(48.dp)
            .clip(trackShape)
            .background(Color(0xE00B1221), trackShape)
            .border(1.dp, Color.White.copy(alpha = 0.24f), trackShape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        AdasModeSegment(
            label = stringResource(R.string.adas_mode_ar),
            selected = mode == AdasViewMode.AR,
            description = arDesc,
            onClick = { onSelectMode(AdasViewMode.AR) },
        )
        AdasModeSegment(
            label = stringResource(R.string.adas_mode_sim),
            selected = mode == AdasViewMode.SIMULATION,
            description = simDesc,
            onClick = { onSelectMode(AdasViewMode.SIMULATION) },
        )
    }
}

@Composable
private fun AdasModeSegment(
    label: String,
    selected: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    val segShape = RoundedCornerShape(21.dp)
    Box(
        Modifier
            .width(96.dp)
            .height(42.dp)
            .clip(segShape)
            .background(if (selected) Home.blue else Color.Transparent, segShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color(0xFFC5D0E3),
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * 48 dp 1-tap camera angle switcher in the bottom hood dock:
 * cycles Trước → Trái → Phải → Sau → 4 Cam; long-press jumps directly back to Trước.
 * High-contrast dark pill with bright border stays crisp over road video in both DAY and NIGHT.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CameraAngleChip(
    angle: CameraViewAngle,
    onCycle: () -> Unit,
    onResetFront: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(
        when (angle) {
            CameraViewAngle.FRONT -> R.string.adas_cam_angle_front
            CameraViewAngle.LEFT -> R.string.adas_cam_angle_left
            CameraViewAngle.RIGHT -> R.string.adas_cam_angle_right
            CameraViewAngle.REAR -> R.string.adas_cam_angle_rear
            CameraViewAngle.ALL_4 -> R.string.adas_cam_angle_all4
        },
    )
    val desc = stringResource(R.string.cd_adas_cam_angle_cycle, label)
    val isFront = angle == CameraViewAngle.FRONT
    val accent = if (isFront) Color(0xFF38BDF8) else Color(0xFFF59E0B)
    val chipShape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .height(48.dp)
            .widthIn(min = 108.dp)
            .clip(chipShape)
            .background(Color(0xE60B1221), chipShape)
            .border(1.5.dp, accent.copy(alpha = 0.85f), chipShape)
            .combinedClickable(
                role = Role.Button,
                onClick = onCycle,
                onLongClick = onResetFront,
            )
            .semantics { contentDescription = desc }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Box(Modifier.size(8.dp).background(accent, CircleShape))
        Text(
            text = label,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            text = "▸",
            color = accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun LiveSignRow(
    signs: List<CarSign>,
    speedFlow: kotlinx.coroutines.flow.Flow<Int?>,
    speedLimit: Int?,
    modifier: Modifier = Modifier,
    maxSignSize: Dp = 52.dp,
) {
    val speed by speedFlow.collectAsStateWithLifecycle(initialValue = null)
    val latch = remember { OverspeedLatch() }
    val overspeed = latch.update(speed, speedLimit)
    SignRow(signs = signs, overspeed = overspeed, maxSignSize = maxSignSize, modifier = modifier)
}

@Composable
private fun SignRow(
    signs: List<CarSign>,
    modifier: Modifier = Modifier,
    overspeed: Boolean = false,
    maxSignSize: Dp = 52.dp,
) {
    if (signs.isEmpty()) return
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        signs.forEach { sign ->
            val desired = if (sign.kmh != null) 52.dp else 38.dp
            val side = minOf(desired, maxSignSize)
            val highlightOverspeed = overspeed && sign.kmh != null
            Box(
                Modifier
                    .size(side)
                    .then(
                        if (highlightOverspeed) {
                            Modifier
                                .background(Home.red.copy(alpha = 0.28f), CircleShape)
                                .border(2.5.dp, Home.red, CircleShape)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val art = sign.art
                if (art != null) {
                    Image(
                        painterResource(art),
                        contentDescription = sign.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f
                        drawCircle(Color.White, r)
                        drawCircle(Color(0xFFD32F2F), r * 0.86f, style = Stroke(r * 0.28f))
                    }
                    Text(
                        sign.kmh?.toString() ?: "",
                        color = Color.Black,
                        fontSize = (side.value * 0.46f).sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun DrawScope.detectMap(
    frame: Frame?,
    panel: MapPanel,
    scale: Float,
    speedKmh: Float?,
    quadPath: Path,
    textPaint: android.graphics.Paint,
) {
    val frameW = frame?.frameWidth?.toFloat() ?: MAP_FRAME_W
    val lane = frame?.lane?.let { mapLane(it, panel, frameW) }
    if (lane != null) {
        val ink = Color(OverlayRenderer.colorFor(lane.level))
        val band = (0.6f * panel.pxPerM).coerceIn(3.5f * scale, 12f * scale)
        val steps = 6
        for (step in 0 until steps) {
            val t0 = step / steps.toFloat()
            val t1 = (step + 1) / steps.toFloat()
            val near = 1f - t0
            val a = OverlayRenderer.LANE_BAND_ALPHA_FAR +
                (OverlayRenderer.LANE_BAND_ALPHA_NEAR - OverlayRenderer.LANE_BAND_ALPHA_FAR) * near
            val tone = ink.copy(alpha = (a / 255f).coerceIn(0f, 1f))
            val y0 = panel.bottom - panel.h * t0
            val y1 = panel.bottom - panel.h * t1
            val half0 = band * (1f - (1f - LANE_TOP_TAPER) * t0) / 2f
            val half1 = band * (1f - (1f - LANE_TOP_TAPER) * t1) / 2f
            for (side in 0..1) {
                val bottomX = if (side == 0) lane.leftBottom else lane.rightBottom
                val topX = if (side == 0) lane.leftTop else lane.rightTop
                val x0 = bottomX + (topX - bottomX) * t0
                val x1 = bottomX + (topX - bottomX) * t1
                quadPath.rewind()
                quadPath.moveTo(x0 - half0, y0)
                quadPath.lineTo(x1 - half1, y1)
                quadPath.lineTo(x1 + half1, y1)
                quadPath.lineTo(x0 + half0, y0)
                quadPath.close()
                drawPath(quadPath, tone)
            }
        }
        drawLine(
            Color(0x59FFFFFF),
            Offset((lane.leftBottom + lane.rightBottom) / 2f, panel.bottom),
            Offset((lane.leftTop + lane.rightTop) / 2f, panel.top),
            2f * scale,
        )
        if (lane.level != LaneLevel.GREEN) {
            drawRoundRect(
                ink,
                Offset(panel.left, panel.top),
                Size(panel.w, panel.h),
                CornerRadius(10f * scale),
                style = Stroke(2f * scale),
            )
        }
    }
    val blobBoost = displayBlobBoost(speedKmh)
    for (t in frame?.tracks.orEmpty()) {
        val blob = mapBlob(t.warning, panel, frameW) ?: continue
        val near = ((blob.cy - panel.top) / panel.h).coerceIn(0f, 1f)
        val objSpeed = hypot(t.vxPxPerS, t.vyPxPerS)
        drawBlob(blob, panel, near, headingDeg(t.vxPxPerS, t.vyPxPerS), objSpeed, t.hold, scale, blobBoost, textPaint)
    }
}

private fun DrawScope.drawBlob(
    b: MapBlob,
    panel: MapPanel,
    near: Float,
    headingDeg: Float,
    speedPxPerS: Float,
    hold: Float,
    densityScale: Float,
    speedBoost: Float,
    textPaint: android.graphics.Paint,
) {
    val ink = Color(OverlayRenderer.colorFor(b.level))
    val a = hold.coerceIn(0f, 1f)
    val depthScale = BLOB_FAR_SCALE + (1f - BLOB_FAR_SCALE) * near
    val (minWdp, minHdp) = minDisplayBlobDp(b.objectClass)
    val floorScale = 0.78f + 0.22f * near
    val minW = minWdp * floorScale * densityScale
    val minH = minHdp * floorScale * densityScale
    val maxW = panel.w * 0.36f
    val maxH = panel.h * 0.48f
    val w = (b.w * depthScale * speedBoost).coerceIn(minW, maxW.coerceAtLeast(minW))
    val h = (b.h * depthScale * speedBoost).coerceIn(minH, maxH.coerceAtLeast(minH))
    val body = ink.copy(alpha = (OverlayRenderer.BODY_ALPHA / 255f * 0.78f * a).coerceIn(0f, 1f))
    val edge = ink.copy(alpha = a)
    val edgeW = (if (b.level == WarnLevel.RED) 2.8f else 2.0f) * densityScale
    val topLeft = Offset(b.cx - w / 2f, b.cy - h / 2f)
    withTransform({ rotate(headingDeg, Offset(b.cx, b.cy)) }) {
        when (b.objectClass) {
            ObjectClass.PEDESTRIAN -> {
                drawOval(body, Offset(b.cx - w * 0.65f, b.cy - h * 0.35f), Size(w * 1.3f, h * 0.75f))
                drawOval(edge, Offset(b.cx - w * 0.65f, b.cy - h * 0.35f), Size(w * 1.3f, h * 0.75f), style = Stroke(edgeW))
                drawCircle(edge, w * 0.38f, Offset(b.cx, b.cy))
            }
            ObjectClass.MOTORCYCLE -> {
                drawOval(body, topLeft, Size(w, h), style = Fill)
                drawOval(edge, topLeft, Size(w, h), style = Stroke(edgeW))
                drawCircle(edge, w * 0.30f, Offset(b.cx, b.cy - h * 0.30f), style = Stroke(edgeW))
                drawCircle(edge, w * 0.30f, Offset(b.cx, b.cy + h * 0.30f), style = Stroke(edgeW))
            }
            ObjectClass.CAR -> {
                drawRoundRect(body, topLeft, Size(w, h), CornerRadius(w * 0.3f))
                drawRect(
                    ink.copy(alpha = (0.50f * a).coerceIn(0f, 1f)),
                    Offset(topLeft.x + w * 0.14f, topLeft.y + h * 0.28f),
                    Size(w * 0.72f, h * 0.34f),
                )
                drawRoundRect(edge, topLeft, Size(w, h), CornerRadius(w * 0.3f), style = Stroke(edgeW))
            }
            ObjectClass.TRUCK -> {
                drawRoundRect(body, topLeft, Size(w, h), CornerRadius(w * 0.15f))
                drawRect(
                    ink.copy(alpha = (0.50f * a).coerceIn(0f, 1f)),
                    Offset(b.cx - w * 0.36f, topLeft.y + h * 0.06f),
                    Size(w * 0.72f, h * 0.2f),
                )
                drawRoundRect(edge, topLeft, Size(w, h), CornerRadius(w * 0.15f), style = Stroke(edgeW))
            }
        }
        if (b.danger) {
            drawCircle(edge, maxOf(w, h) / 2f + 5f * densityScale, Offset(b.cx, b.cy), style = Stroke(2.8f * densityScale))
        }
    }
    if (speedPxPerS >= OverlayRenderer.ARROW_MIN_PX_PER_S) {
        val rad = Math.toRadians(headingDeg.toDouble())
        val ux = sin(rad).toFloat()
        val uy = -cos(rad).toFloat()
        val len = (speedPxPerS * 0.06f * densityScale).coerceAtMost(h * 1.5f + 12f * densityScale)
        drawLine(edge, Offset(b.cx, b.cy), Offset(b.cx + ux * len, b.cy + uy * len), edgeW)
    }
    val d = b.distanceM
    if (d.isFinite() && d > 0f) {
        // High-contrast crisp white badge without per-frame setShadowLayer() allocation.
        textPaint.textSize = 14f * densityScale
        val label = "~${d.roundToInt()}m"
        val labelW = textPaint.measureText(label)
        val padX = 4f * densityScale
        val pillH = 18f * densityScale
        val pillW = labelW + padX * 2f
        val rawX = b.cx + w / 2f + 4f * densityScale
        val pillX = if (rawX + pillW <= panel.left + panel.w) {
            rawX
        } else {
            (b.cx - w / 2f - pillW - 4f * densityScale).coerceAtLeast(panel.left + 2f * densityScale)
        }
        val pillY = (b.cy - h / 2f - pillH * 0.6f).coerceAtLeast(panel.top + 2f * densityScale)
        drawRoundRect(
            Color(0xD809101E).copy(alpha = (0.90f * a).coerceIn(0f, 1f)),
            Offset(pillX, pillY),
            Size(pillW, pillH),
            CornerRadius(5f * densityScale),
        )
        textPaint.color = android.graphics.Color.argb((255 * a).toInt().coerceIn(0, 255), 255, 255, 255)
        drawContext.canvas.nativeCanvas.drawText(label, pillX + padX, pillY + pillH - 4f * densityScale, textPaint)
    }
}

private fun DrawScope.drawCar(
    model: CarModel,
    cx: Float,
    top: Float,
    bottom: Float,
    bodyPath: Path,
    winPath: Path,
) {
    val w = model.width
    val len = bottom - top
    val l = cx - w / 2f
    val r = cx + w / 2f
    val corner = w * 0.16f

    drawOval(Color(0x66000000), Offset(cx - w * 0.62f, bottom - len * 0.02f), Size(w * 1.24f, len * 0.10f))
    val wheelW = w * 0.13f
    val wheelH = len * 0.16f
    val wheel = Color(0xFF0B0F15)
    drawRoundRect(wheel, Offset(l - wheelW * 0.5f, bottom - wheelH * 0.85f), Size(wheelW, wheelH), CornerRadius(wheelW * 0.45f))
    drawRoundRect(wheel, Offset(r - wheelW * 0.5f, bottom - wheelH * 0.85f), Size(wheelW, wheelH), CornerRadius(wheelW * 0.45f))

    val noseHalf = w * 0.30f
    val shoulder = top + len * 0.16f
    bodyPath.rewind()
    bodyPath.moveTo(cx - noseHalf, top)
    bodyPath.lineTo(cx + noseHalf, top)
    bodyPath.quadraticTo(r, top, r, shoulder)
    bodyPath.lineTo(r, bottom - corner)
    bodyPath.quadraticTo(r, bottom, r - corner, bottom)
    bodyPath.lineTo(l + corner, bottom)
    bodyPath.quadraticTo(l, bottom, l, bottom - corner)
    bodyPath.lineTo(l, shoulder)
    bodyPath.quadraticTo(l, top, cx - noseHalf, top)
    bodyPath.close()
    drawPath(bodyPath, model.body)
    drawPath(bodyPath, model.trim, style = Stroke(2.5f))

    val roofL = cx - w * 0.34f
    val roofR = cx + w * 0.34f
    val roofT = top + len * 0.10f
    val roofB = top + len * 0.50f
    drawRoundRect(Color(0xFF10161F), Offset(roofL, roofT), Size(roofR - roofL, roofB - roofT), CornerRadius(w * 0.13f))
    drawRoundRect(
        Color(0xFF33414F),
        Offset(roofL, roofT),
        Size(roofR - roofL, roofB - roofT),
        CornerRadius(w * 0.13f),
        style = Stroke(1.5f),
    )
    drawLine(model.trim.copy(alpha = 0.35f), Offset(cx, roofT + w * 0.05f), Offset(cx, roofB - w * 0.05f), 1.5f)

    val winT = top + len * 0.46f
    val winB = top + len * 0.62f
    val winTHalf = w * 0.28f
    val winBHalf = w * 0.34f
    winPath.rewind()
    winPath.moveTo(cx - winTHalf, winT)
    winPath.lineTo(cx + winTHalf, winT)
    winPath.lineTo(cx + winBHalf, winB)
    winPath.lineTo(cx - winBHalf, winB)
    winPath.close()
    drawPath(winPath, Color(0xFF0C121A))
    drawPath(winPath, model.trim.copy(alpha = 0.7f), style = Stroke(1.5f))

    val trunkY = top + len * 0.74f
    drawLine(model.trim.copy(alpha = 0.5f), Offset(l + w * 0.12f, trunkY), Offset(r - w * 0.12f, trunkY), 1.5f)
    val tailY = top + len * 0.82f
    drawRoundRect(Color(0xFFC0282F), Offset(l + w * 0.10f, tailY), Size(w * 0.24f, len * 0.045f), CornerRadius(3f))
    drawRoundRect(Color(0xFFC0282F), Offset(r - w * 0.10f - w * 0.24f, tailY), Size(w * 0.24f, len * 0.045f), CornerRadius(3f))
    drawLine(Color(0x66C0282F), Offset(l + w * 0.34f, tailY + len * 0.02f), Offset(r - w * 0.34f, tailY + len * 0.02f), 2f)
    drawRoundRect(
        Color(0xFF1A1E24),
        Offset(l + w * 0.06f, bottom - len * 0.06f),
        Size(w * 0.88f, len * 0.055f),
        CornerRadius(w * 0.05f),
    )
}

/**
 * ISO turn-signal indicator: instantiates an infinite blink transition ONLY while [active] is true
 * (zero animation ticks when idle over 8h/day) and defers alpha reads to Draw phase via `graphicsLayer`.
 */
@Composable
private fun TurnIndicator(
    right: Boolean,
    active: Boolean,
    activeColor: Color,
    dimColor: Color,
    description: String,
    modifier: Modifier = Modifier,
) {
    if (!active) {
        Box(
            modifier
                .semantics { contentDescription = description }
                .drawBehind { turnSignalGlyph(right, dimColor) },
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "turn-blink")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.18f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
        label = "turn-alpha",
    )
    Box(
        modifier
            .semantics { contentDescription = description }
            .graphicsLayer { this.alpha = alpha }
            .drawBehind { turnSignalGlyph(right, activeColor) },
    )
}

@Composable
private fun CanSourceBadge(usbCanLive: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalLauncherPalette.current
    val dotColor = if (usbCanLive) palette.green else palette.inkDim.copy(alpha = 0.6f)
    val label = stringResource(if (usbCanLive) R.string.label_can_live else R.string.label_gps_fallback)
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .background(palette.panel.copy(alpha = 0.65f), shape)
            .border(1.dp, dotColor.copy(alpha = 0.45f), shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Box(Modifier.size(8.dp).background(dotColor, CircleShape))
        Text(
            text = label,
            color = if (usbCanLive) palette.ink else palette.inkDim,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

internal fun batteryLevelColor(
    percent: Int?,
    healthyColor: Color,
    amberColor: Color = Color(0xFFF59E0B),
    dangerColor: Color = Home.red,
): Color = when {
    percent == null -> healthyColor.copy(alpha = 0.45f)
    percent <= 20 -> dangerColor
    percent <= 50 -> amberColor
    else -> healthyColor
}

/** Matches VinFast VF3 7-step manual climate dial (`b9` 1..7 in `TMAS_T500_VF3_ODO_v1_5.apk`). */
internal fun vf3ClimateTempLabel(level: Int?): String = when (level) {
    1 -> "Lạnh 3"
    2 -> "Lạnh 2"
    3 -> "Lạnh 1"
    4 -> "Thường"
    5 -> "Nóng 1"
    6 -> "Nóng 2"
    7 -> "Nóng 3"
    else -> ""
}
