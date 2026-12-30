package com.magicpro97.za002launcher.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import com.magicpro97.za002launcher.domain.engine.EngineRect
import com.magicpro97.za002launcher.domain.engine.engineHeaderFits
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.domain.update.UpdateHomeState
import com.magicpro97.za002launcher.domain.update.updateHeaderFits
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.floor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.domain.Home
import com.magicpro97.za002launcher.NowPlaying
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.RightPaneHeaderState
import com.magicpro97.za002launcher.data.Weather
import com.magicpro97.za002launcher.domain.calendarGridMetrics
import com.magicpro97.za002launcher.domain.widgetHeights
import com.magicpro97.za002launcher.resolveRightPaneHeaderState
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Dedicated `64 dp` Column-3 header (`y = 0..64 dp`, aligned horizontally with Column 1's
 * `StatusStrip`). Sits permanently above the symmetric `PaneSlot.RIGHT` window (`y = 64..720 dp`):
 * - When an app occupies `PaneSlot.RIGHT`: displays the `64×64 dp` `⤢`, `×` buttons (`⇄` swap
 *   stays on the right rail). The driving strip lives only in Column 1's `StatusStrip`.
 * - Otherwise: displays quick `Nhạc` / `Lịch` toggles (spatial-stable left anchor) and, when a Left
 *   pane app is open, a 1-tap `⇄ Đưa sang phải` pill.
 *
 * Performance: reads ONLY lightweight pane/widget flags — NEVER `TelemetryState`, `clockFlow`, or
 * `DetectionBus` — so CAN bus ticks, clock ticks, and ADAS frames never recompose this strip.
 */
@Composable
internal fun RightPaneHeaderStrip(
    activePaneSlot: PaneSlot?,
    activePanePackage: String?,
    activePaneLabel: String?,
    showMedia: Boolean,
    showCalendar: Boolean,
    onSwapPane: () -> Unit,
    onExpandPane: () -> Unit,
    onClosePane: () -> Unit,
    onToggleMedia: () -> Unit,
    onToggleCalendar: () -> Unit,
    modifier: Modifier = Modifier,
    updateObscured: Boolean = true,
    engineObscured: Boolean = true,
    engineBubble: EngineRect? = null,
) {
    val palette = LocalLauncherPalette.current
    val fallbackLabel = stringResource(R.string.right_header_active_fallback)
    val headerState = resolveRightPaneHeaderState(
        activeSlot = activePaneSlot,
        activePackage = activePanePackage,
        activeLabel = activePaneLabel,
        showMedia = showMedia,
        showCalendar = showCalendar,
        fallbackLabel = fallbackLabel,
    )

    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val owner = remember(context) { runCatching { context.appEntryPoints().updaterOwner() }.getOrNull() }
    val fallback = remember { kotlinx.coroutines.flow.MutableStateFlow(com.magicpro97.za002launcher.update.UpdaterUi()) }
    val update by (owner?.ui ?: fallback).collectAsStateWithLifecycle()
    val updateMeasure = !updateObscured && update.homeState != UpdateHomeState.HIDDEN
    val engineOwner = remember(context) { runCatching { context.appEntryPoints().engineControlsOwner() }.getOrNull() }
    val emptyProof = remember { kotlinx.coroutines.flow.MutableStateFlow(com.magicpro97.za002launcher.engine.EngineActualProof()) }
    val engineProof by (engineOwner?.proof ?: emptyProof).collectAsStateWithLifecycle()
    // The present production proof is empty; do not start measurement or read preferences then.
    val enginePositive = engineProof.source != null && engineProof.route != null && engineOwner != null
    val engineAvailable = if (enginePositive && engineOwner != null) {
        val flow = remember(engineOwner) { engineOwner.driveVisibility() }
        val available by flow.collectAsStateWithLifecycle(initialValue = false, minActiveState = Lifecycle.State.RESUMED)
        available
    } else false
    val engineCandidate = engineAvailable && !engineObscured && engineOwner?.canToggleDrive() == true
    val emptyEnginePrefs = remember { kotlinx.coroutines.flow.MutableStateFlow<com.magicpro97.za002launcher.domain.engine.EnginePreferences?>(null) }
    val enginePrefs by (engineOwner?.confirmedPreferences ?: emptyEnginePrefs).collectAsStateWithLifecycle()
    LaunchedEffect(engineCandidate) { if (engineCandidate) engineOwner?.loadPreferences() }
    val measure = updateMeasure || engineCandidate
    val density = LocalDensity.current.density
    val configuration = LocalConfiguration.current
    var headerBounds by remember(headerState, density, configuration, measure) { mutableStateOf<Rect?>(null) }
    var leftBounds by remember(headerState, density, configuration, measure) { mutableStateOf<Rect?>(null) }
    var rightBounds by remember(headerState, density, configuration, measure) { mutableStateOf<Rect?>(null) }
    val header = headerBounds
    val leftEdge = if (headerState is RightPaneHeaderState.ActiveRightApp) 1048
        else leftBounds?.let { ceil(it.right / density).toInt() }
    val rightEdge = if (headerState is RightPaneHeaderState.WidgetControls && !headerState.canMoveLeftAppToRight) 1496
        else rightBounds?.let { floor(it.left / density).toInt() }
    val fits = updateMeasure && header != null && floor(header.left / density).toInt() == 1040 &&
        floor(header.top / density).toInt() == 0 && floor(header.height / density).toInt() >= 64 &&
        updateHeaderFits(floor(header.width / density).toInt(), leftEdge, rightEdge, updateObscured)
    val stillFits by rememberUpdatedState(fits)
    val engineFits = engineCandidate && enginePrefs != null && LocalDensity.current.fontScale == 1f &&
        engineHeaderFits(view.width, view.height, density,
            header?.let { EngineRect(it.left / density, it.top / density, it.right / density, it.bottom / density) },
            if (headerState is RightPaneHeaderState.ActiveRightApp) 1048f else leftBounds?.right?.div(density),
            if (headerState is RightPaneHeaderState.WidgetControls && !headerState.canMoveLeftAppToRight) 1496f
                else rightBounds?.left?.div(density), engineObscured, engineBubble)
    val engineScope = rememberCoroutineScope()
    val engineForeground = if (enginePositive) rememberEngineForeground(engineFits) else null
    var enginePending by remember { mutableStateOf(false) }
    val install = if (owner != null && update.status != com.magicpro97.za002launcher.update.UpdaterStatus.UNAVAILABLE)
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { owner.onInstallerReturned() }
        else null
    Box(modifier.then(if (measure) Modifier.onGloballyPositioned { headerBounds = it.boundsInRoot() } else Modifier)) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (headerState) {
            is RightPaneHeaderState.ActiveRightApp -> {
                Spacer(Modifier.weight(1f))
                HeaderActionButton(
                    item = Rail.EXPAND_PANE,
                    bg = palette.green,
                    border = palette.green,
                    tint = inkOn(palette.green),
                    cutout = palette.green,
                    description = stringResource(R.string.cd_right_header_expand),
                    onClick = onExpandPane,
                    modifier = if (measure) Modifier.onGloballyPositioned { rightBounds = it.boundsInRoot() } else Modifier,
                )
                HeaderActionButton(
                    item = Rail.CLOSE_PANE,
                    bg = palette.danger,
                    border = palette.danger,
                    tint = inkOn(palette.danger),
                    cutout = palette.danger,
                    description = stringResource(R.string.cd_right_header_close),
                    onClick = onClosePane,
                )
            }
            is RightPaneHeaderState.WidgetControls -> {
                val mediaLabel = stringResource(R.string.widget_media)
                val calendarLabel = stringResource(R.string.widget_calendar)
                HeaderWidgetTogglePill(
                    label = mediaLabel,
                    checked = headerState.showMedia,
                    description = stringResource(
                        if (headerState.showMedia) R.string.cd_hide_widget else R.string.cd_show_widget,
                        mediaLabel,
                    ),
                    onClick = onToggleMedia,
                )
                HeaderWidgetTogglePill(
                    label = calendarLabel,
                    checked = headerState.showCalendar,
                    description = stringResource(
                        if (headerState.showCalendar) R.string.cd_hide_widget else R.string.cd_show_widget,
                        calendarLabel,
                    ),
                    onClick = onToggleCalendar,
                    modifier = if (measure) Modifier.onGloballyPositioned { leftBounds = it.boundsInRoot() } else Modifier,
                )
                Spacer(Modifier.weight(1f))
                if (headerState.canMoveLeftAppToRight) {
                    val moveShape = RoundedCornerShape(32.dp)
                    val moveDesc = stringResource(R.string.cd_right_header_move_right)
                    Row(
                        (if (measure) Modifier.onGloballyPositioned { rightBounds = it.boundsInRoot() } else Modifier)
                            .height(64.dp)
                            .clip(moveShape)
                            .background(palette.panel.copy(alpha = 0.92f), moveShape)
                            .border(1.dp, palette.accent, moveShape)
                            .clickable(role = Role.Button, onClick = onSwapPane)
                            .semantics { contentDescription = moveDesc }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .drawBehind { glyph(Rail.SWAP_PANE, palette.accent, palette.panel) },
                        )
                        Text(
                            text = stringResource(R.string.right_header_move_right),
                            color = palette.ink,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
        if (engineFits && engineOwner != null && enginePrefs != null && engineForeground?.visible == true && !enginePending) {
            EngineHomeIndicator(enginePrefs?.driveEnabled == true,
                Modifier.offset(x = 178.dp).size(64.dp)) {
                if (!enginePending) {
                    val tap = engineOwner.captureDriveTap(engineForeground::epoch)
                    if (tap != null) {
                        enginePending = true
                        engineScope.launch {
                            try { engineOwner.toggleDrive(tap, engineForeground::epoch) }
                            finally { enginePending = false }
                        }
                    }
                }
            }
        }
        if (fits && owner != null && install != null) {
            val mounted = remember { AtomicBoolean(true) }
            DisposableEffect(Unit) { mounted.set(true); onDispose { mounted.set(false) } }
            UpdateHomeIndicator(update.homeState, update.percent,
                Modifier.offset(x = 250.dp).size(64.dp)) {
                fun foreground() = mounted.get() && stillFits &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && view.isAttachedToWindow && view.hasWindowFocus()
                owner.requestInstall(::foreground) { intent ->
                    if (foreground()) { install.launch(intent); true } else false
                }
            }
        }
    }

}

@Composable
private fun HeaderActionButton(
    item: Rail,
    bg: Color,
    border: Color,
    tint: Color,
    cutout: Color,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    // 64×64 dp fills the 64 dp pane header strip (>= 64 dp touch target).
    Box(
        modifier
            .size(64.dp)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(24.dp).drawBehind { glyph(item, tint, cutout) })
    }
}

@Composable
private fun HeaderWidgetTogglePill(
    label: String,
    checked: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val shape = RoundedCornerShape(32.dp)
    val bg = if (checked) palette.actionFill else palette.panel.copy(alpha = 0.78f)
    val border = if (checked) palette.actionFill else palette.ink.copy(alpha = 0.16f)
    val ink = if (checked) palette.onAccent else palette.inkDim
    Box(
        modifier
            .height(64.dp)
            .widthIn(min = 64.dp)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, border, shape)
            .clickable(role = Role.Switch, onClick = onClick)
            .semantics {
                contentDescription = description
                selected = checked
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
internal fun WidgetColumn(
    clockFlow: StateFlow<ClockNow>,
    weather: Weather?,
    mediaNow: NowPlaying,
    showMedia: Boolean,
    showCalendar: Boolean,
    actions: HomeActions,
    modifier: Modifier = Modifier,
) {
    val heights = widgetHeights(showMedia, showCalendar)
    Column(modifier) {
        ClockCard(
            clockFlow = clockFlow,
            weather = weather,
            onOpenTimeSettings = actions.onOpenTimeSettings,
            modifier = Modifier.fillMaxWidth().height(heights.clock.dp).pane("card-time"),
        )
        if (showMedia) {
            MediaCard(
                now = mediaNow,
                onMedia = actions.onMedia,
                onGrant = actions.onGrantMedia,
                modifier = Modifier.fillMaxWidth().height(heights.media.dp).pane("card-media"),
            )
        }
        if (showCalendar) {
            CalendarCard(
                clockFlow = clockFlow,
                onOpenCalendar = actions.onOpenCalendar,
                modifier = Modifier.fillMaxWidth().height(heights.calendar.dp).pane("card-calendar"),
            )
        }
    }
}

@Composable
private fun ClockCard(
    clockFlow: StateFlow<ClockNow>,
    weather: Weather?,
    onOpenTimeSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val now by clockFlow.collectAsStateWithLifecycle()
    Box(modifier) {
        // Scope Date Settings click strictly to the clock digits (>= 48 dp touch target).
        Text(
            now.time,
            color = palette.ink,
            fontSize = 36.sp,
            lineHeight = 42.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .at(28, 6, 176, 48)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onOpenTimeSettings),
        )
        Text(
            weather?.city ?: "",
            color = palette.ink,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.at(28, 56, 240, 26),
        )
        Text(
            weather?.sky ?: "",
            color = palette.ink,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.at(28, 86, 132, 26),
        )
        Box(Modifier.at(164, 83, 32, 32).drawBehind { sunCloudGlyph(palette.sun, palette.glyph) })

        Text(
            weather?.note ?: "",
            color = palette.inkDim,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.at(28, 118, 246, 22),
        )

        Metric(14, palette.danger, weather?.temp) { thermoGlyph(it) }
        Metric(58, palette.info, weather?.humidity) { dropGlyph(it) }
        Metric(102, palette.inkDim, weather?.wind) { windGlyph(it) }
    }
}

@Composable
private fun Metric(y: Int, tint: Color, value: String?, draw: DrawScope.(Color) -> Unit) {
    val palette = LocalLauncherPalette.current
    Box(Modifier.at(292, y, 158, 30)) {
        Box(Modifier.at(0, 2, 26, 26).drawBehind { draw(tint) })
        Text(
            value ?: "",
            color = palette.inkDim,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.at(34, 2, 120, 26),
        )
    }
}

@Composable
private fun MediaCard(
    now: NowPlaying,
    onMedia: (Int) -> Unit,
    onGrant: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val grantPrompt = stringResource(R.string.media_grant_prompt)
    val grantDesc = stringResource(R.string.cd_open_media_grant)
    val prevDesc = stringResource(R.string.cd_media_prev)
    val playPauseDesc = stringResource(R.string.cd_media_play_pause)
    val nextDesc = stringResource(R.string.cd_media_next)
    Box(modifier) {
        if (now.needsGrant) {
            Box(
                Modifier
                    .at(26, 14, 240, 48)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.panel.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                    .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClick = onGrant)
                    .semantics { contentDescription = grantDesc }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    grantPrompt,
                    color = palette.accent,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        } else {
            Text(
                now.app ?: "",
                color = palette.ink,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.at(26, 8, 412, 30),
            )
            Text(
                now.title ?: "",
                color = palette.inkDim,
                fontSize = 17.sp,
                lineHeight = 24.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.at(26, 42, 412, 26),
            )
        }
        // 56×56 / 60×60 dp automotive touch targets with TalkBack labels & circular ripple.
        MediaButton(
            modifier = Modifier.at(34, 84, 56, 56),
            description = prevDesc,
            iconSizeDp = 28,
            onMedia = onMedia,
            key = KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        ) { prevGlyph(palette.ink) }
        MediaButton(
            modifier = Modifier.at(202, 82, 60, 60),
            description = playPauseDesc,
            iconSizeDp = 34,
            onMedia = onMedia,
            key = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        ) { if (now.playing) pauseGlyph(palette.ink) else playGlyph(palette.ink) }
        MediaButton(
            modifier = Modifier.at(374, 84, 56, 56),
            description = nextDesc,
            iconSizeDp = 28,
            onMedia = onMedia,
            key = KeyEvent.KEYCODE_MEDIA_NEXT,
        ) { nextGlyph(palette.ink) }
    }
}

@Composable
private fun MediaButton(
    modifier: Modifier,
    description: String,
    iconSizeDp: Int,
    onMedia: (Int) -> Unit,
    key: Int,
    draw: DrawScope.() -> Unit,
) {
    Box(
        modifier
            .clip(CircleShape)
            .clickable(role = Role.Button) { onMedia(key) }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(iconSizeDp.dp).drawBehind { draw() })
    }
}

@Composable
private fun CalendarCard(
    clockFlow: StateFlow<ClockNow>,
    onOpenCalendar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    // Collect only month changes (once per day, never on minute ticks) and read precomputed lunar labels.
    val monthFlow = remember(clockFlow) { clockFlow.map { it.month }.distinctUntilChanged() }
    val initialMonth = remember { monthCard(LocalDate.now()) }
    val month by monthFlow.collectAsStateWithLifecycle(initialValue = initialMonth)
    var monthOffset by remember { mutableIntStateOf(0) }
    val shown = remember(month.today, monthOffset) {
        if (monthOffset == 0) month else monthCard(month.today.plusMonths(monthOffset.toLong()), month.today)
    }
    val prevDesc = stringResource(R.string.cd_prev_month)
    val nextDesc = stringResource(R.string.cd_next_month)
    val rows = ((shown.cells.size + 6) / 7).coerceAtLeast(1)
    val metrics = remember(rows) { calendarGridMetrics(rows) }

    Box(modifier) {
        Box(
            Modifier
                .at(64, 6, Home.COL - 128, metrics.headerHeight)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onOpenCalendar),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                shown.title,
                color = palette.ink,
                fontSize = 24.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
        Box(
            Modifier
                .at(8, 6, 48, 48)
                .clip(CircleShape)
                .clickable(role = Role.Button) { monthOffset-- }
                .semantics { contentDescription = prevDesc },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(26.dp).drawBehind { chevron(false, palette.glyph) })
        }
        Box(
            Modifier
                .at(408, 6, 48, 48)
                .clip(CircleShape)
                .clickable(role = Role.Button) { monthOffset++ }
                .semantics { contentDescription = nextDesc },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(26.dp).drawBehind { chevron(true, palette.glyph) })
        }

        Home.CAL_HEADER.forEachIndexed { index, label ->
            Text(
                label,
                color = palette.inkDim,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.at(18 + index * 61, metrics.weekdayTop, 61, 24),
            )
        }

        val todayIndex = shown.cells.indexOf(shown.today)
        if (todayIndex >= 0) {
            val colX = 18 + (todayIndex % 7) * 61
            val boxX = colX + (61 - metrics.boxSize) / 2
            val boxY = metrics.gridTop + (todayIndex / 7) * metrics.rowPitch
            Box(
                Modifier
                    .at(boxX, boxY, metrics.boxSize, metrics.boxSize)
                    .background(palette.calendarHighlight, RoundedCornerShape(8.dp))
                    .border(1.5.dp, palette.accent.copy(alpha = 0.7f), RoundedCornerShape(8.dp)),
            )
        }

        shown.cells.forEachIndexed { index, date ->
            if (date == null) return@forEachIndexed
            val colX = 18 + (index % 7) * 61
            val cellY = metrics.gridTop + (index / 7) * metrics.rowPitch
            val today = index == todayIndex
            Text(
                "${date.dayOfMonth}",
                color = palette.ink,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = if (today) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.at(colX, cellY + 2, 61, 22),
            )
            Text(
                shown.lunarLabels.getOrElse(index) { "" },
                color = if (today) palette.ink else palette.inkDim,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.at(colX, cellY + metrics.lunarOffsetY, 61, metrics.lunarHeight),
            )
        }
    }
}