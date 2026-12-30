package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.view.ViewTreeObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.engine.PedalPreflight
import com.magicpro97.za002launcher.domain.engine.EngineStyle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * v2 settings. The present ROM has no qualified real source or non-preemptive audio route;
 * only the approved unavailable cards are rendered, never a dummy play/enable button.
 */
@Composable
internal fun EngineSoundDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val owner = remember(context) { context.appEntryPoints().engineControlsOwner() }
    val scope = rememberCoroutineScope()
    val observed by owner.processObservation.collectAsStateWithLifecycle()
    val parked by remember(owner) {
        owner.drivingSamples.map { owner.parked() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = owner.parked())
    val reversing by owner.reverseChanges.collectAsStateWithLifecycle(initialValue = false)
    LaunchedEffect(parked, reversing) {
        if (!parked || reversing || !owner.parked()) onDismiss()
    }
    if (!parked || reversing || !owner.parked()) return
    val prefs by owner.confirmedPreferences.collectAsStateWithLifecycle()
    LaunchedEffect(owner) { owner.loadPreferences() }
    val proof by owner.proof.collectAsStateWithLifecycle()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // LocalView now belongs to the modal window, not the Activity behind it.
        val positive = proof.source != null && proof.route != null
        val qualified = if (positive) {
            val flow = remember(owner) { owner.driveVisibility() }
            val available by flow.collectAsStateWithLifecycle(initialValue = false, minActiveState = Lifecycle.State.RESUMED)
            available
        } else false
        val foreground = if (positive) rememberEngineForeground(qualified && prefs != null) else null
        val liveAvailable = qualified && foreground?.visible == true && prefs != null && owner.canToggleDrive()
        val driveReason = if (liveAvailable) stringResource(if (proof.source?.kind == com.magicpro97.za002launcher.domain.engine.InputKind.PEDAL) R.string.engine_source_pedal else R.string.engine_source_load) else stringResource(when (observed?.pedal) {
            PedalPreflight.NOT_AAOS -> R.string.engine_reason_not_aaos
            PedalPreflight.PERMISSION_ABSENT, PedalPreflight.PERMISSION_NOT_GRANTED -> R.string.engine_reason_no_pedal_access
            PedalPreflight.PROPERTY_NOT_VERIFIED -> R.string.engine_reason_property_unknown
            else -> R.string.engine_reason_source_unknown
        })
        val previewReason = stringResource(if (!owner.parkedReady()) R.string.engine_reason_ready_unknown else R.string.engine_reason_route_unknown)
        EngineSettingsPanel(
            driveAvailable = liveAvailable, driveEnabled = prefs?.driveEnabled == true,
            driveReason = driveReason, previewAvailable = false, previewReason = previewReason,
            style = EngineStyle.SPORT, gain = 20, playing = false, onDismiss = onDismiss,
            onToggleDrive = {
                if (foreground != null) {
                    val tap = owner.captureDriveTap(foreground::epoch)
                    if (tap != null) scope.launch { owner.toggleDrive(tap, foreground::epoch) }
                }
            },
        )
    }
}

/** Renderable state matrix for Compose fixtures; unavailable controls do not exist in semantics. */
@Composable
internal fun EngineSettingsPanel(
    driveAvailable: Boolean, driveEnabled: Boolean, driveReason: String,
    previewAvailable: Boolean, previewReason: String, style: EngineStyle, gain: Int, playing: Boolean,
    onDismiss: () -> Unit, onToggleDrive: () -> Unit = {}, onStyle: (EngineStyle) -> Unit = {},
    onGain: (Int) -> Unit = {}, onPreview: () -> Unit = {},
) {
    val p = LocalLauncherPalette.current
    Surface(Modifier.width(1140.dp).heightIn(max = 684.dp), shape = RoundedCornerShape(24.dp),
            color = p.background, contentColor = p.ink) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically) {
                    EngineSpeaker(Modifier.size(64.dp), p.ink, false)
                    Text(stringResource(R.string.engine_sound_heading), Modifier.weight(1f).padding(start = 16.dp),
                        fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    EngineAction(stringResource(R.string.action_close), p.track, p.ink, Modifier.size(126.dp, 72.dp), onDismiss)
                }
                HorizontalDivider(color = p.seam)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.engine_simulated), color = p.inkDim, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.update_park_only), color = p.inkDim, fontSize = 20.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(Modifier.weight(1f).heightIn(min = 380.dp), shape = RoundedCornerShape(20.dp), color = p.panel) {
                        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Text(stringResource(R.string.engine_drive_heading), color = p.ink, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            if (!driveAvailable) {
                                Text(stringResource(R.string.engine_unavailable_caps), color = p.amber, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                Text(driveReason, color = p.inkDim, fontSize = 24.sp)
                                Spacer(Modifier.height(38.dp))
                                Text(stringResource(R.string.engine_no_drive_audio), color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            } else {
                                Text(stringResource(if (driveEnabled) R.string.engine_on_caps else R.string.engine_off_caps),
                                    color = p.ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                                Text(driveReason, color = p.ink, fontSize = 24.sp)
                                EngineAction(stringResource(if (driveEnabled) R.string.engine_off else R.string.engine_on), p.actionFill, p.onAccent,
                                    Modifier.fillMaxWidth().height(76.dp), onToggleDrive)
                            }
                        }
                    }
                    Surface(Modifier.weight(1f).heightIn(min = 380.dp), shape = RoundedCornerShape(20.dp), color = p.panel) {
                        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(stringResource(R.string.engine_preview_heading), color = p.ink, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            if (!previewAvailable) {
                                Text(stringResource(R.string.engine_unavailable_caps), color = p.amber, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                Text(previewReason, color = p.inkDim, fontSize = 24.sp)
                                Spacer(Modifier.height(38.dp))
                                Text(stringResource(R.string.engine_no_audio), color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            } else {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    for (preset in EngineStyle.entries) {
                                        val label = stringResource(if (preset == EngineStyle.SPORT) R.string.engine_sport else R.string.engine_deep)
                                        val chosen = preset == style
                                        EngineAction(if (chosen) "$label ✓" else label, if (chosen) p.actionFill else p.track,
                                            if (chosen) p.onAccent else p.ink,
                                            Modifier.weight(1f).height(68.dp).semantics { selected = chosen }) { onStyle(preset) }
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(stringResource(R.string.engine_gain), color = p.ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                    Text("$gain%", color = p.ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    for (step in 20..100 step 20) {
                                        val label = stringResource(R.string.engine_gain_step, step)
                                        Box(Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(10.dp))
                                            .background(if (step <= gain) p.actionFill else p.track)
                                            .clickable(role = Role.Button) { onGain(step) }
                                            .semantics { contentDescription = label; selected = step == gain })
                                    }
                                }
                                EngineAction(stringResource(if (playing) R.string.engine_preview_stop else R.string.engine_preview_start),
                                    p.actionFill, p.onAccent, Modifier.fillMaxWidth().height(76.dp), onPreview)
                            }
                        }
                    }
                }
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = p.panel) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.engine_priority_footer), color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.engine_stop_footer), color = p.inkDim, fontSize = 22.sp)
                    }
                }
                Text(stringResource(R.string.engine_preview_footer), color = p.inkDim, fontSize = 20.sp)
            }
        }
}

@Composable
private fun EngineAction(text: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(bg)
        .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = fg, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun EngineSpeaker(modifier: Modifier, color: Color, slash: Boolean) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val body = Path().apply {
            moveTo(w*0.12f,h*0.39f); lineTo(w*0.30f,h*0.39f); lineTo(w*0.52f,h*0.18f)
            lineTo(w*0.52f,h*0.82f); lineTo(w*0.30f,h*0.61f); lineTo(w*0.12f,h*0.61f); close()
        }
        drawPath(body,color)
        if (slash) drawLine(color, Offset(w*0.61f,h*0.25f),Offset(w*0.89f,h*0.77f),w*0.09f)
        else {
            drawArc(color,-75f,150f,false,Offset(w*0.37f,h*0.21f),Size(w*0.43f,h*0.58f),style=Stroke(w*0.055f))
            drawArc(color,-75f,150f,false,Offset(w*0.36f,h*0.10f),Size(w*0.65f,h*0.80f),style=Stroke(w*0.055f))
        }
    }
}

@Composable
internal fun EngineHomeIndicator(enabled: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    val p = LocalLauncherPalette.current
    val desc = stringResource(R.string.engine_home_description)
    val state = stringResource(if (enabled) R.string.engine_on else R.string.engine_off)
    val tint = if (enabled) p.onAccent else p.ink
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(if (enabled) p.actionFill else p.panel)
        .border(1.dp,p.seam,RoundedCornerShape(14.dp))
        .toggleable(value = enabled, role = Role.Switch, onValueChange = { onToggle() })
        .semantics { contentDescription = desc; stateDescription = state },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        EngineSpeaker(Modifier.size(32.dp), tint, !enabled)
        Text(stringResource(if (enabled) R.string.engine_on_caps else R.string.engine_off_caps),
            color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}


/** Every loss changes the epoch immediately; recovered focus cannot resurrect a queued tap.
 * Only the main window callback writes Compose state; IO reads the atomic epoch. */
internal class EngineForeground {
    private val generation = AtomicLong(0)
    var visible by mutableStateOf(false)
        private set
    fun epoch(): Long? = generation.get().takeIf { it and 1L == 1L }
    fun update(allowed: Boolean) {
        val old = generation.get()
        if ((old and 1L == 1L) != allowed) generation.set(old + 1)
        visible = allowed
    }
}

@Composable
internal fun rememberEngineForeground(eligible: Boolean): EngineForeground {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    val allowed = remember(view, lifecycle) { EngineForeground() }
    val latestEligible by rememberUpdatedState(eligible)
    fun refresh() {
        allowed.update(latestEligible && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            view.isAttachedToWindow && view.hasWindowFocus())
    }
    SideEffect { refresh() }
    DisposableEffect(view, lifecycle) {
        val life = LifecycleEventObserver { _, _ -> refresh() }
        val tree = view.viewTreeObserver
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { refresh() }
        val attachment = object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) = refresh()
            override fun onViewDetachedFromWindow(v: android.view.View) = allowed.update(false)
        }
        lifecycle.addObserver(life)
        tree.addOnWindowFocusChangeListener(focus)
        view.addOnAttachStateChangeListener(attachment)
        refresh()
        onDispose {
            allowed.update(false)
            lifecycle.removeObserver(life)
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(focus)
            view.removeOnAttachStateChangeListener(attachment)
        }
    }
    return allowed
}
