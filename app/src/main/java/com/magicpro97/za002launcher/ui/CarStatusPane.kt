package com.magicpro97.za002launcher.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.magicpro97.za002launcher.SpeedHold
import com.magicpro97.za002launcher.detect.BLOB_FAR_SCALE
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.Frame
import com.magicpro97.za002launcher.detect.LANE_TOP_TAPER
import com.magicpro97.za002launcher.detect.LaneLevel
import com.magicpro97.za002launcher.detect.MAP_FRAME_W
import com.magicpro97.za002launcher.detect.MIN_BLOB_PX
import com.magicpro97.za002launcher.detect.MapBlob
import com.magicpro97.za002launcher.detect.MapPanel
import com.magicpro97.za002launcher.detect.ObjectClass
import com.magicpro97.za002launcher.detect.OverlayRenderer
import com.magicpro97.za002launcher.detect.WarnLevel
import com.magicpro97.za002launcher.detect.legalSafeM
import com.magicpro97.za002launcher.detect.mapBlob
import com.magicpro97.za002launcher.detect.mapLane
import com.magicpro97.za002launcher.gpsSpeed
import com.magicpro97.za002launcher.p127Drawable
import com.magicpro97.za002launcher.sanitizePlate
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val CAR_PHOTO_SCALE = 0.5f
private const val CAR_BOX_H = 380f
private const val MAP_LEFT = 80f
private const val MAP_TOP = 100f
private const val MAP_W = 320f
private const val MAP_H = 190f
private const val EGO_BOTTOM = 366f
private const val EGO_LIFT_DP = -12

private var distancePaint: android.graphics.Paint? = null

private fun paintForDistance(): android.graphics.Paint =
    distancePaint ?: android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = android.graphics.Paint.Align.LEFT
    }.also { distancePaint = it }

private fun headingDeg(vx: Float, vy: Float): Float {
    val speed = hypot(vx, vy)
    if (speed < OverlayRenderer.ARROW_MIN_PX_PER_S) return 0f
    return Math.toDegrees(atan2(vx.toDouble(), -vy.toDouble())).toFloat()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CarStatusPane(
    state: HomeUiState,
    actions: HomeActions,
    onEditPlate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val context = LocalContext.current
    val located = state.hasFineLocation
    val hasCan = state.canSpeed != null
    val gps by produceState<Int?>(null, located, hasCan) {
        if (!located || hasCan) {
            value = null
            return@produceState
        }
        context.gpsSpeed().collect { value = it }
    }
    val speedHold = remember { SpeedHold() }
    var speedClock by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.canSpeed, gps) {
        speedHold.sample(state.canSpeed, gps, SystemClock.elapsedRealtime())
        speedClock = SystemClock.elapsedRealtime()
    }
    val speed = speedHold.display(speedClock)
    LaunchedEffect(speed) {
        if (speed == null) return@LaunchedEffect
        while (true) {
            delay(500)
            speedClock = SystemClock.elapsedRealtime()
            if (speedHold.display(speedClock) == null) break
        }
    }
    var showModelDialog by remember { mutableStateOf(false) }
    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) actions.onImportModel(uri)
    }
    val limitDesc = state.speedLimit?.let { stringResource(R.string.cd_speed_limit_sign, it) }
    val signRow = listOfNotNull(
        state.speedLimit?.let { CarSign(p127Drawable(it), it, limitDesc.orEmpty()) },
    ) + state.signs

    Box(modifier) {
        val parkingInk = if (state.parkingOn == true) Home.red else palette.inkDim.copy(alpha = 0.45f)
        IconChip(40, 36, modifier = Modifier.at(8, 17, 40, 40)) { parkingGlyph(parkingInk) }
        IconChip(40, 36, modifier = Modifier.at(58, 17, 40, 40)) { doorGlyph(palette.inkDim.copy(alpha = 0.45f)) }
        IconChip(40, 36, modifier = Modifier.at(108, 17, 40, 40)) { seatbeltGlyph(palette.inkDim.copy(alpha = 0.45f)) }

        Row(
            Modifier.at(140, 15, 176, 44).clickable(onClick = actions.onRefreshAir),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            Text(state.climate.leftTemp?.let { "L $it" } ?: "", color = palette.ink, fontSize = 15.sp, maxLines = 1)
            Text(state.climate.rightTemp?.let { "R $it" } ?: "", color = palette.ink, fontSize = 15.sp, maxLines = 1)
            Text(
                stringResource(R.string.label_ac),
                color = if (state.climate.acOn == true) palette.green else palette.inkDim,
                fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
        }
        Box(Modifier.at(320, 15, 74, 44).background(Home.blue, RoundedCornerShape(22.dp))) {
            Row(
                Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconChip(24, 24) { fanGlyph(palette.onAccent) }
                Text(
                    state.climate.fanLevel?.toString() ?: "",
                    color = palette.onAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.width(20.dp),
                )
            }
        }
        CarIcon(Modifier.at(413, 15, 44, 44)) { snowGlyph(palette.glyph) }

        Text(
            speed?.toString() ?: "", color = palette.ink, fontSize = 96.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center,
            modifier = Modifier.at(0, 67, Home.CAR, 90)
                .clickable(enabled = !located && state.canSpeed == null, onClick = actions.onRequestLocation),
        )
        Text(
            stringResource(R.string.unit_kmh), color = palette.ink, fontSize = 26.sp, maxLines = 1,
            textAlign = TextAlign.Center, modifier = Modifier.at(0, 166, Home.CAR, 32),
        )
        Text(
            state.climate.airFlow?.let { stringResource(R.string.label_fan_flow, it) } ?: "",
            color = palette.inkDim, fontSize = 16.sp, maxLines = 1, textAlign = TextAlign.End,
            modifier = Modifier.at(330, 172, 140, 22),
        )
        Text(
            state.gear ?: "", color = palette.green, fontSize = 50.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.at(0, 200, Home.CAR, 52),
        )
        Row(Modifier.at(298, 222, 172, 22), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(44.dp))
            Spacer(Modifier.width(10.dp))
            Text(state.battery?.let { "$it%" } ?: "", color = palette.ink, fontSize = 18.sp, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            IconChip(44, 44, chipH = 22, iconH = 22) { batteryGlyph(palette.glyph, palette.green) }
        }

        CarScreen(
            label = state.importedModel?.name ?: state.carModel.label,
            photo = state.modelPhoto,
            importedFile = state.importedFile,
            vector = state.carModel,
            plate = state.plate,
            plateInk = palette.ink,
            speed = speed,
            signs = signRow,
            decodeModelFile = actions.decodeModelFile,
            onEditPlate = onEditPlate,
            modifier = Modifier.at(0, 255, Home.CAR, 380),
        )

        Row(
            Modifier.at(0, 640, Home.CAR, 24),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarChip(
                label = stringResource(R.string.chip_import_model),
                on = state.importedModel != null,
                description = stringResource(R.string.cd_import_model),
                onClick = { showModelDialog = true },
            )
            CarChip(
                label = stringResource(R.string.chip_360),
                on = state.showBubble,
                description = if (state.showBubble) {
                    stringResource(R.string.cd_hide_360)
                } else {
                    stringResource(R.string.cd_show_360)
                },
                onClick = actions.onToggleBubble,
            )
            CarChip(
                label = stringResource(R.string.chip_adas),
                on = state.adasActive,
                description = if (state.adasActive) {
                    stringResource(R.string.cd_adas_on)
                } else {
                    stringResource(R.string.cd_adas_off)
                },
                onClick = actions.onToggleAdas,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CarColor.entries.forEach { candidate ->
                    ColorDot(candidate, on = candidate == state.carColor) { actions.onColor(candidate.id) }
                }
            }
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
            state.address ?: "", color = palette.inkDim, fontSize = 16.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.at(0, 668, Home.CAR, 24),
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
                                fontSize = 16.sp, maxLines = 1,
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
private fun CarChip(label: String, on: Boolean, description: String, onClick: () -> Unit) {
    val palette = LocalLauncherPalette.current
    val tint = if (on) palette.ink else palette.inkDim
    Box(
        Modifier.height(24.dp)
            .background(if (on) palette.panel else Color.Transparent, RoundedCornerShape(7.dp))
            .border(1.dp, if (on) palette.panel else Color(0x556F7686), RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ColorDot(color: CarColor, on: Boolean, onClick: () -> Unit) {
    val palette = LocalLauncherPalette.current
    val desc = stringResource(R.string.cd_car_color, color.label)
    Box(
        Modifier.size(14.dp)
            .background(color.swatch, CircleShape)
            .border(if (on) 2.dp else 1.dp, if (on) palette.ink else Color(0x556F7686), CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = desc },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CarScreen(
    label: String,
    photo: Int?,
    importedFile: File?,
    vector: CarModel,
    plate: String,
    plateInk: Color,
    speed: Int?,
    signs: List<CarSign>,
    decodeModelFile: suspend (File) -> Bitmap?,
    onEditPlate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val importedBitmap by produceState<ImageBitmap?>(null, importedFile) {
        val file = importedFile
        value = if (file == null) null else decodeModelFile(file)?.asImageBitmap()
    }
    val carDesc = stringResource(R.string.cd_car_image, label)
    val plateDesc = stringResource(R.string.cd_car_plate)
    Box(modifier) {
        DetectMapCanvas(speed = speed, modifier = Modifier.fillMaxSize())
        val bitmap = importedBitmap
        when {
            bitmap != null -> Image(
                bitmap,
                contentDescription = carDesc,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(CAR_PHOTO_SCALE * OVERLAY_SCALE)
                    .align(Alignment.BottomCenter).offset(0.dp, EGO_LIFT_DP.dp),
            )
            photo != null -> Image(
                painterResource(photo),
                contentDescription = carDesc,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(CAR_PHOTO_SCALE * OVERLAY_SCALE)
                    .align(Alignment.BottomCenter).offset(0.dp, EGO_LIFT_DP.dp),
            )
            else -> {
                val len = vector.length * CAR_PHOTO_SCALE * OVERLAY_SCALE
                Canvas(Modifier.fillMaxSize()) {
                    val sx = size.width / CAR_BOX_W
                    val sy = size.height / CAR_BOX_H
                    withTransform({ scale(sx, sy, pivot = Offset.Zero) }) {
                        drawCar(vector, cx = CAR_BOX_W / 2f, top = EGO_BOTTOM - len, bottom = EGO_BOTTOM)
                    }
                }
            }
        }
        Text(
            plate, color = plateInk, fontSize = 38.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, textAlign = TextAlign.Center,
            modifier = Modifier.offset(0.dp, 0.dp).size(Home.CAR.dp, 44.dp)
                .combinedClickable(onClick = {}, onLongClick = onEditPlate)
                .semantics { contentDescription = plateDesc },
        )
        SignRow(signs, Modifier.offset(0.dp, 44.dp).size(Home.CAR.dp, 52.dp))
    }
}

/**
 * Isolated composable that subscribes to [DetectionBus.frames] so high-frequency ADAS frames
 * only redraw this Canvas instead of recomposing the car photo, plate, or status pane.
 * Scales [MapPanel] from logical dp units (480x380) to actual Canvas pixels for any display density.
 */
@Composable
private fun DetectMapCanvas(speed: Int?, modifier: Modifier = Modifier) {
    val detect by DetectionBus.frames.collectAsStateWithLifecycle()
    val rangeM = detect?.rangeM ?: legalSafeM((speed ?: 0).toFloat())
    Canvas(modifier) {
        val sx = size.width / CAR_BOX_W
        val sy = size.height / CAR_BOX_H
        val panel = MapPanel(MAP_LEFT * sx, MAP_TOP * sy, MAP_W * sx, MAP_H * sy, rangeM)
        detectMap(detect, panel, scale = sy)
    }
}

@Composable
private fun SignRow(signs: List<CarSign>, modifier: Modifier = Modifier) {
    if (signs.isEmpty()) return
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        signs.forEach { sign ->
            val side = if (sign.kmh != null) 52.dp else 38.dp
            Box(Modifier.size(side), contentAlignment = Alignment.Center) {
                val art = sign.art
                if (art != null) {
                    Image(
                        painterResource(art), contentDescription = sign.label,
                        contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f
                        drawCircle(Color.White, r)
                        drawCircle(Color(0xFFD32F2F), r * 0.86f, style = Stroke(r * 0.28f))
                    }
                    Text(
                        sign.kmh?.toString() ?: "", color = Color.Black,
                        fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

private fun DrawScope.detectMap(frame: Frame?, panel: MapPanel, scale: Float) {
    val frameW = frame?.bitmap?.width?.toFloat() ?: MAP_FRAME_W
    val lane = frame?.lane?.let { mapLane(it, panel, frameW) }
    if (lane != null) {
        val ink = Color(OverlayRenderer.colorFor(lane.level))
        val band = (0.6f * panel.pxPerM).coerceAtLeast(3f * scale)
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
            for ((bottomX, topX) in listOf(lane.leftBottom to lane.leftTop, lane.rightBottom to lane.rightTop)) {
                val x0 = bottomX + (topX - bottomX) * t0
                val x1 = bottomX + (topX - bottomX) * t1
                val quad = Path().apply {
                    moveTo(x0 - half0, y0)
                    lineTo(x1 - half1, y1)
                    lineTo(x1 + half1, y1)
                    lineTo(x0 + half0, y0)
                    close()
                }
                drawPath(quad, tone)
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
                ink, Offset(panel.left, panel.top), Size(panel.w, panel.h),
                CornerRadius(10f * scale), style = Stroke(2f * scale),
            )
        }
    }
    for (t in frame?.tracks.orEmpty()) {
        val blob = mapBlob(t.warning, panel, frameW) ?: continue
        val near = ((blob.cy - panel.top) / panel.h).coerceIn(0f, 1f)
        val speed = hypot(t.vxPxPerS, t.vyPxPerS)
        drawBlob(blob, near, headingDeg(t.vxPxPerS, t.vyPxPerS), speed, t.hold, scale)
    }
}

private fun DrawScope.drawBlob(
    b: MapBlob,
    near: Float,
    headingDeg: Float,
    speedPxPerS: Float,
    hold: Float,
    densityScale: Float,
) {
    val ink = Color(OverlayRenderer.colorFor(b.level))
    val a = hold.coerceIn(0f, 1f)
    val scale = BLOB_FAR_SCALE + (1f - BLOB_FAR_SCALE) * near
    val minPx = (MIN_BLOB_PX / 2f) * densityScale
    val w = (b.w * scale).coerceAtLeast(minPx)
    val h = (b.h * scale).coerceAtLeast(minPx)
    val body = ink.copy(alpha = (OverlayRenderer.BODY_ALPHA / 255f * 0.7f * a).coerceIn(0f, 1f))
    val edge = ink.copy(alpha = a)
    val edgeW = (if (b.level == WarnLevel.RED) 2.5f else 1.5f) * densityScale
    val topLeft = Offset(b.cx - w / 2f, b.cy - h / 2f)
    withTransform({ rotate(headingDeg, Offset(b.cx, b.cy)) }) {
        when (b.objectClass) {
            ObjectClass.PEDESTRIAN -> {
                drawOval(body, Offset(b.cx - w, b.cy - h * 0.25f), Size(w * 2f, h * 0.8f))
                drawOval(edge, Offset(b.cx - w, b.cy - h * 0.25f), Size(w * 2f, h * 0.8f), style = Stroke(edgeW))
                drawCircle(edge, w / 2f, Offset(b.cx, b.cy))
            }
            ObjectClass.MOTORCYCLE -> {
                drawOval(body, topLeft, Size(w, h), style = Fill)
                drawCircle(edge, w * 0.34f, Offset(b.cx, b.cy - h * 0.32f), style = Stroke(edgeW))
                drawCircle(edge, w * 0.34f, Offset(b.cx, b.cy + h * 0.32f), style = Stroke(edgeW))
            }
            ObjectClass.CAR -> {
                drawRoundRect(body, topLeft, Size(w, h), CornerRadius(w * 0.3f))
                drawRect(
                    ink.copy(alpha = (0.45f * a).coerceIn(0f, 1f)),
                    Offset(topLeft.x + w * 0.14f, topLeft.y + h * 0.3f),
                    Size(w * 0.72f, h * 0.34f),
                )
                drawRoundRect(edge, topLeft, Size(w, h), CornerRadius(w * 0.3f), style = Stroke(edgeW))
            }
            ObjectClass.TRUCK -> {
                drawRoundRect(body, topLeft, Size(w, h), CornerRadius(w * 0.15f))
                drawRect(
                    ink.copy(alpha = (0.45f * a).coerceIn(0f, 1f)),
                    Offset(b.cx - w * 0.36f, topLeft.y + h * 0.06f),
                    Size(w * 0.72f, h * 0.2f),
                )
                drawRoundRect(edge, topLeft, Size(w, h), CornerRadius(w * 0.15f), style = Stroke(edgeW))
            }
        }
        if (b.danger) {
            drawCircle(edge, maxOf(w, h) / 2f + 5f * densityScale, Offset(b.cx, b.cy), style = Stroke(2.5f * densityScale))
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
        val paint = paintForDistance()
        paint.color = android.graphics.Color.argb(
            (255 * a).toInt().coerceIn(0, 255),
            (ink.red * 255).toInt().coerceIn(0, 255),
            (ink.green * 255).toInt().coerceIn(0, 255),
            (ink.blue * 255).toInt().coerceIn(0, 255),
        )
        paint.textSize = 11f * densityScale
        drawContext.canvas.nativeCanvas.drawText(
            "~${d.roundToInt()}m", b.cx + w / 2f + 2f * densityScale, b.cy - h / 2f - densityScale, paint,
        )
    }
}

private fun DrawScope.drawCar(model: CarModel, cx: Float, top: Float, bottom: Float) {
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
    val body = Path().apply {
        moveTo(cx - noseHalf, top)
        lineTo(cx + noseHalf, top)
        quadraticTo(r, top, r, shoulder)
        lineTo(r, bottom - corner)
        quadraticTo(r, bottom, r - corner, bottom)
        lineTo(l + corner, bottom)
        quadraticTo(l, bottom, l, bottom - corner)
        lineTo(l, shoulder)
        quadraticTo(l, top, cx - noseHalf, top)
        close()
    }
    drawPath(body, model.body)
    drawPath(body, model.trim, style = Stroke(2.5f))

    val roofL = cx - w * 0.34f
    val roofR = cx + w * 0.34f
    val roofT = top + len * 0.10f
    val roofB = top + len * 0.50f
    drawRoundRect(Color(0xFF10161F), Offset(roofL, roofT), Size(roofR - roofL, roofB - roofT), CornerRadius(w * 0.13f))
    drawRoundRect(
        Color(0xFF33414F), Offset(roofL, roofT), Size(roofR - roofL, roofB - roofT),
        CornerRadius(w * 0.13f), style = Stroke(1.5f),
    )
    drawLine(model.trim.copy(alpha = 0.35f), Offset(cx, roofT + w * 0.05f), Offset(cx, roofB - w * 0.05f), 1.5f)

    val winT = top + len * 0.46f
    val winB = top + len * 0.62f
    val winTHalf = w * 0.28f
    val winBHalf = w * 0.34f
    val win = Path().apply {
        moveTo(cx - winTHalf, winT)
        lineTo(cx + winTHalf, winT)
        lineTo(cx + winBHalf, winB)
        lineTo(cx - winBHalf, winB)
        close()
    }
    drawPath(win, Color(0xFF0C121A))
    drawPath(win, model.trim.copy(alpha = 0.7f), style = Stroke(1.5f))

    val trunkY = top + len * 0.74f
    drawLine(model.trim.copy(alpha = 0.5f), Offset(l + w * 0.12f, trunkY), Offset(r - w * 0.12f, trunkY), 1.5f)
    val tailY = top + len * 0.82f
    drawRoundRect(Color(0xFFC0282F), Offset(l + w * 0.10f, tailY), Size(w * 0.24f, len * 0.045f), CornerRadius(3f))
    drawRoundRect(Color(0xFFC0282F), Offset(r - w * 0.10f - w * 0.24f, tailY), Size(w * 0.24f, len * 0.045f), CornerRadius(3f))
    drawLine(Color(0x66C0282F), Offset(l + w * 0.34f, tailY + len * 0.02f), Offset(r - w * 0.34f, tailY + len * 0.02f), 2f)
    drawRoundRect(
        Color(0xFF1A1E24), Offset(l + w * 0.06f, bottom - len * 0.06f),
        Size(w * 0.88f, len * 0.055f), CornerRadius(w * 0.05f),
    )
}
