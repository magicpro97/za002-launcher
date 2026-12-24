package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.detect.gl.*
import com.magicpro97.za002launcher.di.appEntryPoints
import kotlin.math.roundToInt

@Composable
internal fun BodyLineEditor(actions: HomeActions, onClose: () -> Unit) {
    val bridge = LocalContext.current.appEntryPoints().cameraPreviewBridge()
    val config by bridge.quadConfigFlow.collectAsStateWithLifecycle()
    val frame by bridge.cameraSizeFlow.collectAsStateWithLifecycle()
    var angle by remember { mutableStateOf(CameraViewAngle.REAR) }
    val saved = config.bodyLines[angle]
    var draft by remember(angle, saved) { mutableStateOf(saved ?: BodyLine.samples.getValue(angle)) }
    val palette = LocalLauncherPalette.current
    DisposableEffect(Unit) {
        actions.onBodyPreview(true)
        onDispose { actions.onBodyPreview(false) }
    }

    Dialog(onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = palette.background, contentColor = palette.ink) {
            Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                val aspect = config.previewMapping(angle).uprightAspect(frame.first, frame.second)
                Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black), contentAlignment = Alignment.Center) {
                    Box(Modifier.aspectRatio(aspect)) {
                        CameraGlTextureView(
                            GlTargetId.SETTINGS_QUAD,
                            GlRenderSpec(GlLayoutMode.SINGLE, config.feedMode, config.cameraMap, angle,
                                useRearBiasForSingle = false),
                            Modifier.matchParentSize(),
                        )
                        Canvas(Modifier.fillMaxSize().pointerInput(angle, aspect) {
                            var selected = -1
                            detectDragGestures(
                                onDragStart = { pos ->
                                    val nearest = draft.points.indices.minBy { i ->
                                        (pos - Offset(size.width * BodyLine.x(i), size.height * draft.points[i] / 100f)).getDistance()
                                    }
                                    val dot = Offset(size.width * BodyLine.x(nearest), size.height * draft.points[nearest] / 100f)
                                    selected = if ((pos - dot).getDistance() <= 36.dp.toPx()) nearest else -1
                                },
                            ) { change, _ ->
                                if (selected < 0) return@detectDragGestures
                                change.consume()
                                val y = (100f * change.position.y / size.height).roundToInt().coerceIn(0, 100)
                                draft = BodyLine(draft.points.toMutableList().apply { set(selected, y) })
                            }
                        }) {
                            val dots = draft.points.mapIndexed { i, y -> Offset(size.width * BodyLine.x(i), size.height * y / 100) }
                            val line = Path().apply {
                                moveTo(0f, dots.first().y)
                                dots.forEach { lineTo(it.x, it.y) }
                                lineTo(size.width, dots.last().y)
                            }
                            val gold = Color(0xffffd54f)
                            drawPath(line, gold, style = Stroke(3.dp.toPx()))
                            line.lineTo(size.width, size.height)
                            line.lineTo(0f, size.height)
                            line.close()
                            drawPath(line, Color.Black.copy(alpha = .5f))
                            dots.forEach {
                                drawCircle(Color.Black, 11.dp.toPx(), it)
                                drawCircle(gold, 8.dp.toPx(), it)
                            }
                        }
                    }
                }
                Column(Modifier.width(316.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.body_line), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClose) { Text(stringResource(R.string.action_close)) }
                    }
                    BodyLine.samples.keys.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { camera ->
                                FilterChip(camera == angle, { angle = camera }, {
                                    Text(stringResource(cameraAngleLabel(camera)))
                                }, Modifier.weight(1f).height(52.dp))
                            }
                        }
                    }
                    Text(stringResource(if (saved == null) R.string.body_line_sample else R.string.body_line_saved))
                    Text(stringResource(R.string.body_line_hint), color = palette.inkDim)
                    Text(stringResource(R.string.body_line_warning), color = palette.danger)
                    Spacer(Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton({ actions.onSetBodyLine(angle, null) }, Modifier.weight(1f).height(56.dp), enabled = saved != null) {
                            Text(stringResource(R.string.body_line_off))
                        }
                        Button({ actions.onSetBodyLine(angle, draft) }, Modifier.weight(1f).height(56.dp)) {
                            Text(stringResource(R.string.action_save))
                        }
                    }
                }
            }
        }
    }
}
