package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.CAR_MODELS
import com.magicpro97.za002launcher.domain.CarColor
import com.magicpro97.za002launcher.domain.DEFAULT_PLATE
import com.magicpro97.za002launcher.domain.carModel
import com.magicpro97.za002launcher.domain.clampBubble
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import com.magicpro97.za002launcher.domain.Home
import com.magicpro97.za002launcher.domain.HomeEditEpoch
import com.magicpro97.za002launcher.domain.HomeEditPermit
import com.magicpro97.za002launcher.domain.HomeEditFocus
import android.media.AudioManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick as semanticClick
import androidx.compose.ui.semantics.onLongClick as semanticLongClick
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.withClip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.NowPlaying
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.quickapps.QuickAppsConfig
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.activitycenter.formatUnreadBadge
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.network.AuditState
import com.magicpro97.za002launcher.data.network.NetworkCommandState
import com.magicpro97.za002launcher.data.network.NetworkControlId
import com.magicpro97.za002launcher.data.network.networkHeaderLayout
import com.magicpro97.za002launcher.data.network.HeaderAvailability
import com.magicpro97.za002launcher.data.network.headerAvailability
import kotlin.math.ceil
import com.magicpro97.za002launcher.data.BUBBLE_SIZE_DP
import com.magicpro97.za002launcher.data.Weather
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.detect.FullScreen360OverlayView
import com.magicpro97.za002launcher.detect.SideCamOverlayView
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.isQuickSlotActive
import com.magicpro97.za002launcher.resolveTileLaunchMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import kotlin.math.roundToInt

private const val PER_PAGE = 12
private const val GRID_CELL_H = 148

/** Stable ViewModel-owned optional network header state. */
internal data class NetworkControlBindings(
    val controls: StateFlow<NetworkCommandState>,
    val parked: StateFlow<Boolean>,
    val tap: (NetworkControlId) -> Unit,
    val reportHeader: (HeaderAvailability, NetworkCommandState, Boolean) -> Unit,
)

/** One lifecycle boundary for the ViewModel's shared network/HOME park observer.
 * MainActivity mounts this binding only; the two consumers keep separate admission state. */
internal data class HomeForegroundBindings(
    val network: NetworkControlBindings,
    val editState: StateFlow<HomeEditEpoch?>,
    val currentEdit: () -> HomeEditEpoch?,
    val start: () -> Unit,
    val stop: () -> Unit,
)

@Composable
internal fun HomeScreen(
    state: HomeUiState,
    telemetryFlow: StateFlow<TelemetryState>,
    clockFlow: StateFlow<ClockNow>,
    activityCenterFlow: StateFlow<ActivityCenterUiState>,
    actions: HomeActions,
    activityActions: ActivityCenterActions,
    bindings: HomeForegroundBindings? = null,
) {
    if (bindings != null) LifecycleResumeEffect(bindings) {
        bindings.start()
        onPauseOrDispose { bindings.stop() }
    }
    val network = bindings?.network
    val currentEdit: () -> HomeEditEpoch? = bindings?.currentEdit ?: { null }
    val palette = LocalLauncherPalette.current
    val parked = state.drivingState == com.magicpro97.za002launcher.domain.DrivingState.PARKED
    var editingPlate by rememberSaveable(parked) { mutableStateOf(false) }
    var showLauncherSettings by rememberSaveable { mutableStateOf(false) }
    val editEpoch = bindings?.editState?.collectAsStateWithLifecycle()?.value
    val homeWindow = rememberEngineForeground(true)
    val focusTicket = if (homeWindow.visible) homeWindow.epoch() else null
    val gestureEpoch = editEpoch.takeIf { focusTicket != null }
    var quickPick by remember { mutableStateOf<Pair<QuickLaunchSlot, HomeEditPermit>?>(null) }
    val observedPick = quickPick
    val activePick = observedPick?.takeIf { it.second.visible(editEpoch) }
    LaunchedEffect(editEpoch, observedPick) {
        if (observedPick != null && activePick == null && quickPick === observedPick) {
            observedPick.second.cancel()
            quickPick = null
        }
    }
    fun openQuickPick(slot: QuickLaunchSlot) {
        val epoch = gestureEpoch ?: return
        if (focusTicket == null || homeWindow.epoch() != focusTicket || currentEdit() != epoch || activePick != null) return
        quickPick = slot to HomeEditPermit(epoch)
    }
    var bubbleDragging by remember { mutableStateOf(false) }
    val activityCenter by activityCenterFlow.collectAsStateWithLifecycle()
    val tilesByPackage = remember(state.tiles) { state.tiles.associateBy { it.packageName } }
    val extraFullscreenPkgs = remember(state.quickApps) { state.quickApps.extraFullscreenPackages() }

    val showTopWidgetSeam = state.showMedia || state.showCalendar
    val showMidWidgetSeam = state.showMedia && state.showCalendar

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.background)
            .drawBehind {
                // Single draw pass for all layout seams (theme-aware DAY/NIGHT contrast).
                val seam = palette.seam
                val w1 = 1.dp.toPx()
                val hFull = Home.H.dp.toPx()
                val headerSeamY = (Home.STATUS - 1).dp.toPx()
                drawRect(seam, Offset(95.dp.toPx(), 0f), Size(w1, hFull))
                drawRect(seam, Offset(559.dp.toPx(), 0f), Size(w1, hFull))
                drawRect(seam, Offset(1039.dp.toPx(), 0f), Size(w1, hFull))
                drawRect(seam, Offset(1503.dp.toPx(), 0f), Size(w1, hFull))
                // Symmetric 64 dp header seams for Column 1 (StatusStrip) and Column 3 (RightPaneHeaderStrip).
                drawRect(seam, Offset(96.dp.toPx(), headerSeamY), Size(Home.GRID.dp.toPx(), w1))
                drawRect(seam, Offset(1040.dp.toPx(), headerSeamY), Size(Home.COL.dp.toPx(), w1))
                if (showTopWidgetSeam) {
                    val topWidgetSeamY = (Home.STATUS + Home.CARD_A - 1).dp.toPx()
                    drawRect(seam, Offset(1040.dp.toPx(), topWidgetSeamY), Size(Home.COL.dp.toPx(), w1))
                }
                if (showMidWidgetSeam) {
                    val midWidgetSeamY = (Home.STATUS + Home.CARD_A + Home.CARD_B - 1).dp.toPx()
                    drawRect(seam, Offset(1040.dp.toPx(), midWidgetSeamY), Size(Home.COL.dp.toPx(), w1))
                }
            },
    ) {
        Row(Modifier.fillMaxSize()) {
            LeftRail(
                activePanePackage = state.activePanePackage,
                quickApps = state.quickApps,
                tilesByPackage = tilesByPackage,
                settingsOpen = showLauncherSettings,
                onRail = { item ->
                    if (item == Rail.LAUNCHER_SETTINGS) {
                        showLauncherSettings = true
                    } else {
                        actions.onRail(item)
                    }
                },
                onLongPressSlot = ::openQuickPick,
                editEpoch = gestureEpoch, focusEpoch = focusTicket ?: 0L,
                modifier = Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-left"),
            )
            GridPane(
                clockFlow = clockFlow,
                tiles = state.tiles,
                isDefaultHome = state.isDefaultHome,
                targetPane = state.targetPane,
                extraFullscreenPackages = extraFullscreenPkgs,
                unreadNotifications = activityCenter.unreadCount,
                isScreenRecording = activityCenter.screenTools.isRecording,
                onOpenActivityCenter = activityActions.onOpen,
                networkControls = network?.controls,
                networkParked = network?.parked,
                onNetworkControl = network?.tap ?: {},
                reportNetworkHeader = network?.reportHeader,
                onSelectPane = actions.onSelectPane,
                onRequestDefaultHome = actions.onRequestDefaultHome,
                onTile = actions.onTile,
                modifier = Modifier.width(Home.GRID.dp).fillMaxHeight().pane("grid"),
            )
            CarStatusPane(
                state = state,
                telemetryFlow = telemetryFlow,
                actions = actions,
                onEditPlate = { if (parked) editingPlate = true },
                modifier = Modifier.width(Home.CAR.dp).fillMaxHeight().pane("car-status"),
            )
            // Always keep RightPaneHeaderStrip (y=0..64 dp) + WidgetColumn (y=64..720 dp) rendered
            // in Column 3 (mirroring StatusStrip + GridPane in Column 1): a floating app in
            // PaneSlot.RIGHT draws cleanly from y=64..720 dp underneath the header, and when that
            // app hides/closes (e.g. during Cam 360 turns), widgets appear immediately with zero
            // blank/white hole and zero slicing at y=64 dp.
            Column(Modifier.width(Home.COL.dp).fillMaxHeight()) {
                RightPaneHeaderStrip(
                    activePaneSlot = state.activePaneSlot,
                    activePanePackage = state.activePanePackage,
                    activePaneLabel = state.activePaneLabel,
                    showMedia = state.showMedia,
                    showCalendar = state.showCalendar,
                    onSwapPane = actions.onSwapPane,
                    onExpandPane = actions.onExpandPane,
                    onClosePane = actions.onClosePane,
                    onToggleMedia = actions.onToggleMedia,
                    onToggleCalendar = actions.onToggleCalendar,
                    engineObscured = !parked || editingPlate || showLauncherSettings || activePick != null ||
                        activityCenter.open || activityCenter.screenTools.isRecording ||
                        state.fallbackSideOverlay != SideCamOverlay.NONE || state.fallbackFull360Open ||
                        (state.showBubble && (bubbleDragging || !state.bubbleX.isFinite() || !state.bubbleY.isFinite() ||
                            (state.bubbleX < 1290 && state.bubbleX + BUBBLE_SIZE_DP > 1210 &&
                                state.bubbleY < 72 && state.bubbleY + BUBBLE_SIZE_DP > 0))),
                    engineBubble = if (state.showBubble) com.magicpro97.za002launcher.domain.engine.EngineRect(
                        state.bubbleX, state.bubbleY, state.bubbleX + BUBBLE_SIZE_DP, state.bubbleY + BUBBLE_SIZE_DP) else null,
                    updateObscured = !parked || editingPlate || showLauncherSettings || activePick != null ||
                        activityCenter.open || activityCenter.screenTools.isRecording ||
                        state.fallbackSideOverlay != SideCamOverlay.NONE || state.fallbackFull360Open ||
                        (state.showBubble && (bubbleDragging || !state.bubbleX.isFinite() || !state.bubbleY.isFinite() ||
                            (state.bubbleX < 1362 && state.bubbleX + BUBBLE_SIZE_DP > 1282 &&
                                state.bubbleY < 72 && state.bubbleY + BUBBLE_SIZE_DP > 0))),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Home.STATUS.dp)
                        .pane("right-header"),
                )
                WidgetColumn(
                    clockFlow = clockFlow,
                    weather = state.weather,
                    mediaNow = state.mediaNow,
                    showMedia = state.showMedia,
                    showCalendar = state.showCalendar,
                    actions = actions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Home.COLUMN_H.dp)
                        .pane("widgets"),
                )
            }
            RightRail(
                activePaneSlot = state.activePaneSlot,
                activePanePackage = state.activePanePackage,
                quickApps = state.quickApps,
                tilesByPackage = tilesByPackage,
                onRail = actions.onRail,
                onLongPressRadio = { openQuickPick(QuickLaunchSlot.RADIO) },
                editEpoch = gestureEpoch, focusEpoch = focusTicket ?: 0L,
                onVolume = actions.onVolume,
                modifier = Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-right"),
            )
        }

        if (state.showBubble) {
            Car360Bubble(
                x = state.bubbleX,
                y = state.bubbleY,
                editEpoch = gestureEpoch, focusEpoch = focusTicket ?: 0L,
                captureFocus = { focusTicket?.let { HomeEditFocus(it, homeWindow::epoch) } },
                currentEdit = { currentEdit().takeIf { focusTicket != null && homeWindow.epoch() == focusTicket } },
                onMove = actions.onBubbleMove,
                onTap = actions.onOpen360,
                onDragState = { bubbleDragging = it },
            )
        }
        if (activityCenter.screenTools.isRecording) {
            // Anchored at top of Column 2 (x = 560..1040, y = 8 dp): always uncovered by both Left & Right panes.
            FloatingRecordingStopPill(
                elapsedText = activityCenter.screenTools.formattedElapsed,
                onStop = activityActions.onStopScreenRecord,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp),
            )
        }
        if (activityCenter.open) {
            ActivityCenterSheet(
                stateFlow = activityCenterFlow,
                actions = activityActions,
            )
        }
        if (showLauncherSettings) {
            LauncherSettingsDialog(
                state = state,
                telemetryFlow = telemetryFlow,
                actions = actions,
                onEditPlate = { if (parked) editingPlate = true },
                onDismiss = { showLauncherSettings = false },
                editEpoch = editEpoch, currentEdit = currentEdit,
            )
        }
        if (parked && editingPlate) {
            PlateDialog(
                initial = state.plate,
                onDismiss = { editingPlate = false },
                onConfirm = { text -> actions.onPlate(text); editingPlate = false },
            )
        }
        if (activePick != null) {
            val (slot, permit) = activePick
            DisposableEffect(permit) { onDispose { permit.cancel() } }
            QuickAppPickerDialog(
                slot = slot,
                currentCustomPkg = state.quickApps.customPackageFor(slot),
                tiles = state.tiles,
                authorized = { permit.active(currentEdit()) },
                onSelectPackage = { pkg, focus ->
                    if (quickPick?.second === permit && permit.active(currentEdit())) {
                        actions.onSetQuickSlotPackage(permit, focus, slot, pkg) {
                            if (quickPick?.second === permit) quickPick = null
                        }
                    }
                },
                onDismiss = { permit.cancel(); if (quickPick?.second === permit) quickPick = null },
            )
        }
        // In-activity Compose fallbacks when SYSTEM_ALERT_WINDOW overlay permission is not granted.
        if (state.fallbackSideOverlay != SideCamOverlay.NONE && !state.fallbackFull360Open) {
            SideCamComposeFallback(
                state = state,
                telemetryFlow = telemetryFlow,
                onDismiss = actions.onDismissFallbackSideCam,
                onExpand360 = actions.onOpenCamera360,
            )
        }
        if (state.fallbackFull360Open) {
            FullScreen360ComposeFallback(
                state = state,
                actions = actions,
                telemetryFlow = telemetryFlow,
                isNight = isSystemInDarkTheme(),
                onSelectAngle = actions.onSelectFull360Angle,
                onClose = actions.onCloseFull360,
                onHome = actions.onCloseFull360,
                onOpenStock360 = actions.onOpenStock360,
            )
        }
    }
}

private fun quickSlotForRail(item: Rail): QuickLaunchSlot? = when (item) {
    Rail.VOICE -> QuickLaunchSlot.VOICE
    Rail.MAP -> QuickLaunchSlot.NAV
    Rail.YOUTUBE -> QuickLaunchSlot.MEDIA1
    Rail.CHROME -> QuickLaunchSlot.BROWSER
    Rail.SOUND -> QuickLaunchSlot.AUDIO
    Rail.RADIO -> QuickLaunchSlot.RADIO
    else -> null
}

@Composable
private fun LeftRail(
    activePanePackage: String?,
    quickApps: QuickAppsConfig,
    tilesByPackage: Map<String, AppEntry>,
    settingsOpen: Boolean,
    onRail: (Rail) -> Unit,
    onLongPressSlot: (QuickLaunchSlot) -> Unit,
    editEpoch: HomeEditEpoch?,
    focusEpoch: Long,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    // Owner-specified left rail: Launcher Settings (not app grid) + Voice Assistant + quick car apps.
    val items = remember {
        listOf(Rail.LAUNCHER_SETTINGS, Rail.VOICE, Rail.MAP, Rail.YOUTUBE, Rail.CHROME, Rail.SOUND)
    }
    Box(modifier) {
        items.forEachIndexed { index, item ->
            val slot = quickSlotForRail(item)
            val active = when {
                item == Rail.LAUNCHER_SETTINGS -> settingsOpen
                slot != null -> isQuickSlotActive(slot, activePanePackage, quickApps)
                else -> false
            }
            val customEntry = slot?.let { quickApps.customPackageFor(it) }?.let { tilesByPackage[it] }
            // Wide 68×64 dp automotive hit target (eliminates dead edge space on 96 dp rail).
            RailButton(
                item = item,
                active = active,
                customIcon = customEntry?.iconBitmap?.let { remember(it) { it.asImageBitmap() } },
                customLabel = customEntry?.label,
                highlightBg = if (active) palette.actionFill else Color.Transparent,
                modifier = Modifier.at(14, Home.LEFT_RAIL_Y[index] - 32, 68, 64),
                onClick = { onRail(item) },
                onLongClick = slot?.let { s -> { onLongPressSlot(s) } },
                editEpoch = editEpoch, focusEpoch = focusEpoch,
            )
        }
    }
}

@Composable
private fun RightRail(
    activePaneSlot: PaneSlot?,
    activePanePackage: String?,
    quickApps: QuickAppsConfig,
    tilesByPackage: Map<String, AppEntry>,
    onRail: (Rail) -> Unit,
    onLongPressRadio: () -> Unit,
    editEpoch: HomeEditEpoch?,
    focusEpoch: Long,
    onVolume: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val hasPane = activePaneSlot != null
    val btnH = Home.RIGHT_RAIL_BTN_H
    val btnHalf = btnH / 2
    Box(modifier) {
        RailButton(
            item = Rail.GRID,
            active = !hasPane,
            highlightBg = if (!hasPane) palette.actionFill else Color.Transparent,
            modifier = Modifier.at(14, Home.RIGHT_RAIL_Y[0] - btnHalf, 68, btnH),
            onClick = { onRail(Rail.GRID) },
        )
        Box(Modifier.at(14, Home.RIGHT_RAIL_Y[1] - btnHalf, 68, btnH)) {
            RailButton(
                item = Rail.SWAP_PANE,
                active = hasPane,
                highlightBg = if (hasPane) palette.actionFill else Color.Transparent,
                modifier = Modifier.fillMaxSize(),
                onClick = { onRail(Rail.SWAP_PANE) },
            )
            if (activePaneSlot != null) {
                Text(
                    text = if (activePaneSlot == PaneSlot.LEFT) "L" else "R",
                    color = palette.onAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 6.dp)
                        .background(palette.thumbnailBackdrop, CircleShape)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        // 1-tap Expand active floating pane to full screen (⤢) for comfortable IME / keyboard typing.
        RailButton(
            item = Rail.EXPAND_PANE,
            active = hasPane,
            enabled = hasPane,
            highlightBg = if (hasPane) palette.green else Color.Transparent,
            modifier = Modifier.at(14, Home.RIGHT_RAIL_Y[2] - btnHalf, 68, btnH),
            onClick = { onRail(Rail.EXPAND_PANE) },
        )
        RailButton(
            item = Rail.CLOSE_PANE,
            active = hasPane,
            enabled = hasPane,
            highlightBg = if (hasPane) palette.danger else Color.Transparent,
            modifier = Modifier.at(14, Home.RIGHT_RAIL_Y[3] - btnHalf, 68, btnH),
            onClick = { onRail(Rail.CLOSE_PANE) },
        )
        val radioActive = isQuickSlotActive(QuickLaunchSlot.RADIO, activePanePackage, quickApps)
        val customRadioEntry = quickApps.customPackageFor(QuickLaunchSlot.RADIO)?.let { tilesByPackage[it] }
        RailButton(
            item = Rail.RADIO,
            active = radioActive,
            customIcon = customRadioEntry?.iconBitmap?.let { remember(it) { it.asImageBitmap() } },
            customLabel = customRadioEntry?.label,
            highlightBg = if (radioActive) palette.actionFill else Color.Transparent,
            modifier = Modifier.at(14, Home.RIGHT_RAIL_Y[4] - btnHalf, 68, btnH),
            onClick = { onRail(Rail.RADIO) },
            onLongClick = onLongPressRadio,
            editEpoch = editEpoch, focusEpoch = focusEpoch,
        )
        // Contiguous full-half Volume rocker (66×99 dp per half, y = 414..614 dp, clear above 360 bubble).
        Column(
            Modifier
                .at(14, Home.RIGHT_RAIL_VOL_TOP, 66, Home.RIGHT_RAIL_VOL_H)
                .clip(RoundedCornerShape(33.dp))
                .background(palette.panel, RoundedCornerShape(33.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable(role = Role.Button) { onVolume(AudioManager.ADJUST_RAISE) }
                    .semantics { contentDescription = Rail.VOLUME_UP.label },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(34.dp).drawBehind { glyph(Rail.VOLUME_UP, palette.inkDim, palette.panel) })
            }
            Box(Modifier.width(34.dp).height(1.dp).background(palette.seam))
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable(role = Role.Button) { onVolume(AudioManager.ADJUST_LOWER) }
                    .semantics { contentDescription = Rail.VOLUME_DOWN.label },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(34.dp).drawBehind { glyph(Rail.VOLUME_DOWN, palette.inkDim, palette.panel) })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RailButton(
    item: Rail,
    active: Boolean,
    modifier: Modifier,
    enabled: Boolean = true,
    customIcon: ImageBitmap? = null,
    customLabel: String? = null,
    highlightBg: Color = Color.Transparent,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    editEpoch: HomeEditEpoch? = null,
    focusEpoch: Long = 0L,
) {
    val palette = LocalLauncherPalette.current
    val tint = if (active) {
        when (highlightBg) {
            Color.Transparent -> palette.ink
            palette.actionFill -> palette.onAccent
            palette.danger -> palette.onDanger
            else -> inkOn(highlightBg)
        }
    } else {
        palette.inkDim
    }
    val cutout = if (highlightBg != Color.Transparent) highlightBg else palette.cutout
    val shape = RoundedCornerShape(18.dp)
    val accent = if (active && highlightBg != Color.Transparent) inkOn(highlightBg) else palette.info
    val desc = customLabel ?: item.label
    val interactionModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
            onLongClick = { if (editEpoch != null) onLongClick() },
        )
    } else {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    key(if (onLongClick != null) editEpoch else null, if (onLongClick != null) focusEpoch else 0L) {
        Box(
            modifier
                .alpha(if (enabled) 1f else 0.28f)
                .clip(shape)
                .background(highlightBg, shape)
                .then(if (onLongClick != null) Modifier.clearAndSetSemantics {
                    contentDescription = desc
                    role = Role.Button
                    semanticClick { onClick(); true }
                    if (editEpoch != null) semanticLongClick { onLongClick(); true }
                } else Modifier)
                .then(interactionModifier)
                .then(if (onLongClick == null) Modifier.semantics { contentDescription = desc } else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (customIcon != null) {
                Image(
                    bitmap = customIcon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Box(Modifier.size(36.dp).drawBehind { glyph(item, tint, cutout, accent) })
            }
        }
    }
}

@Composable
private fun GridPane(
    clockFlow: StateFlow<ClockNow>,
    tiles: List<AppEntry>,
    isDefaultHome: Boolean,
    targetPane: PaneLaunchMode,
    extraFullscreenPackages: Set<String>,
    unreadNotifications: Int,
    isScreenRecording: Boolean,
    onOpenActivityCenter: () -> Unit,
    networkControls: StateFlow<NetworkCommandState>?,
    networkParked: StateFlow<Boolean>?,
    onNetworkControl: (NetworkControlId) -> Unit,
    reportNetworkHeader: ((HeaderAvailability, NetworkCommandState, Boolean) -> Unit)?,
    onSelectPane: (PaneLaunchMode) -> Unit,
    onRequestDefaultHome: () -> Unit,
    onTile: (AppEntry, PaneLaunchMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    Box(modifier) {
        StatusStrip(
            clockFlow = clockFlow,
            unreadNotifications = unreadNotifications,
            isScreenRecording = isScreenRecording,
            onOpenActivityCenter = onOpenActivityCenter,
            networkControls = networkControls,
            networkParked = networkParked,
            onNetworkControl = onNetworkControl,
            reportNetworkHeader = reportNetworkHeader,
            modifier = Modifier.at(0, 0, Home.GRID, Home.STATUS),
        )
        val pages = remember(tiles) { tiles.chunked(PER_PAGE) }
        val pageCount = pages.size.coerceAtLeast(1)
        val pager = rememberPagerState(pageCount = { pageCount })
        val card = palette.appCard
        val cardInk = palette.onCard

        Column(
            Modifier
                .at(Home.CARD_INSET, Home.STATUS, Home.CARD_W, Home.PANE_H)
                .background(card),
        ) {
            if (isDefaultHome) {
                // Material 3 segmented pane selector (true 48 dp automotive hit target): lets the driver
                // pick Column 1 (left) or Column 3 (right) with 1 tap; long-press opens opposite.
                PaneTargetSegmentedBar(
                    selected = targetPane,
                    onSelect = onSelectPane,
                    ink = cardInk,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            } else {
                DefaultHomeBanner(
                    onClick = onRequestDefaultHome,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { index ->
                    AppPage(
                        pageTiles = pages.getOrElse(index) { emptyList() },
                        cardInk = cardInk,
                        targetPane = targetPane,
                        extraFullscreenPackages = extraFullscreenPackages,
                        onTile = onTile,
                    )
                }
                PagerDots(
                    pager = pager,
                    pageCount = pageCount,
                    cardInk = cardInk,
                    modifier = Modifier.align(Alignment.BottomCenter).offset(y = (-14).dp),
                )
            }
        }
    }
}

@Composable
private fun PagerDots(
    pager: PagerState,
    pageCount: Int,
    cardInk: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val current = pager.currentPage
        repeat(pageCount) { index ->
            val active = index == current
            Box(
                Modifier.size(if (active) 20.dp else 4.dp, 4.dp).background(
                    if (active) cardInk else cardInk.copy(alpha = 0.45f),
                    RoundedCornerShape(2.dp),
                ),
            )
        }
    }
}

@Composable
private fun DefaultHomeBanner(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    val palette = LocalLauncherPalette.current
    val desc = stringResource(R.string.cd_set_default_home)
    Box(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(palette.actionFill, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.banner_set_default_home),
            color = palette.onAccent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PaneTargetSegmentedBar(
    selected: PaneLaunchMode,
    onSelect: (PaneLaunchMode) -> Unit,
    ink: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val shape = RoundedCornerShape(24.dp)
    val track = palette.track
    val activeFill = palette.actionFill
    val inactiveInk = if (palette.isNight) palette.inkDim else ink.copy(alpha = 0.85f)
    val leftDesc = stringResource(R.string.cd_pane_left)
    val rightDesc = stringResource(R.string.cd_pane_right)
    val fullDesc = stringResource(R.string.cd_pane_fullscreen)

    Row(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(track, shape)
            .border(1.dp, ink.copy(alpha = 0.16f), shape),
    ) {
        PaneSegmentItem(
            label = stringResource(R.string.pane_left),
            description = leftDesc,
            isSelected = selected == PaneLaunchMode.LEFT,
            activeFill = activeFill,
            inactiveInk = inactiveInk,
            onClick = { onSelect(PaneLaunchMode.LEFT) },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        PaneSegmentItem(
            label = stringResource(R.string.pane_right),
            description = rightDesc,
            isSelected = selected == PaneLaunchMode.RIGHT,
            activeFill = activeFill,
            inactiveInk = inactiveInk,
            onClick = { onSelect(PaneLaunchMode.RIGHT) },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        PaneSegmentItem(
            label = stringResource(R.string.pane_fullscreen),
            description = fullDesc,
            isSelected = selected == PaneLaunchMode.FULLSCREEN,
            activeFill = activeFill,
            inactiveInk = inactiveInk,
            onClick = { onSelect(PaneLaunchMode.FULLSCREEN) },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun PaneSegmentItem(
    label: String,
    description: String,
    isSelected: Boolean,
    activeFill: Color,
    inactiveInk: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillShape = RoundedCornerShape(21.dp)
    Box(
        modifier
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                contentDescription = description
                selected = isSelected
            }
            .padding(3.dp)
            .clip(pillShape)
            .background(if (isSelected) activeFill else Color.Transparent, pillShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (isSelected) LocalLauncherPalette.current.onAccent else inactiveInk,
            fontSize = 14.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun AppPage(
    pageTiles: List<AppEntry>,
    cardInk: Color,
    targetPane: PaneLaunchMode,
    extraFullscreenPackages: Set<String>,
    onTile: (AppEntry, PaneLaunchMode) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(start = 10.dp, top = 8.dp)) {
        pageTiles.chunked(Home.COLS).forEach { row ->
            Row {
                row.forEach { entry ->
                    AppCell(
                        entry = entry,
                        ink = cardInk,
                        onTap = {
                            onTile(
                                entry,
                                resolveTileLaunchMode(
                                    packageName = entry.packageName,
                                    selectedMode = targetPane,
                                    isLongPress = false,
                                    extraFullscreenPackages = extraFullscreenPackages,
                                ),
                            )
                        },
                        onLongTap = {
                            onTile(
                                entry,
                                resolveTileLaunchMode(
                                    packageName = entry.packageName,
                                    selectedMode = targetPane,
                                    isLongPress = true,
                                    extraFullscreenPackages = extraFullscreenPackages,
                                ),
                            )
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppCell(
    entry: AppEntry,
    ink: Color,
    onTap: () -> Unit,
    onLongTap: () -> Unit,
) {
    val cellShape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .width(Home.CELL_W.dp)
            .height(GRID_CELL_H.dp)
            .clip(cellShape)
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongTap,
            )
            .padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bitmap = entry.iconBitmap?.let { remember(it) { it.asImageBitmap() } } ?: entry.icon?.let { icon ->
            key(icon) {
                produceState<ImageBitmap?>(null, icon) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { icon.toBitmap().asImageBitmap() }.getOrNull()
                    }
                }.value
            }
        }
        if (bitmap != null) {
            Image(bitmap, entry.label, Modifier.size(Home.ICON.dp))
        } else {
            Box(Modifier.size(Home.ICON.dp).drawBehind { musicTileGlyph() })
        }
        Text(
            entry.label, color = ink, fontSize = 14.sp, lineHeight = 16.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.width((Home.CELL_W - 6).dp).padding(top = 6.dp),
        )
    }
}

@Composable
private fun StatusStrip(
    clockFlow: StateFlow<ClockNow>,
    unreadNotifications: Int,
    isScreenRecording: Boolean,
    onOpenActivityCenter: () -> Unit,
    networkControls: StateFlow<NetworkCommandState>?,
    networkParked: StateFlow<Boolean>?,
    onNetworkControl: (NetworkControlId) -> Unit,
    reportNetworkHeader: ((HeaderAvailability, NetworkCommandState, Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val now by clockFlow.collectAsStateWithLifecycle()
    val badgeText = unreadNotifications.formatUnreadBadge()
    val triggerDesc = stringResource(R.string.cd_open_activity_center)
    val controls = networkControls?.collectAsStateWithLifecycle()?.value ?: NetworkCommandState()
    val parked = networkParked?.collectAsStateWithLifecycle()?.value == true
    val wifiAvailable = controls.wifi == AuditState.ON || controls.wifi == AuditState.OFF
    val mobileAvailable = controls.mobile == AuditState.ON || controls.mobile == AuditState.OFF
    var reserved by rememberSaveable { mutableStateOf(false) }
    val layout = if (reserved || wifiAvailable || mobileAvailable) {
        val measurer = rememberTextMeasurer()
        val textStyle = LocalTextStyle.current
        val density = LocalDensity.current
        val badgeStyle = textStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold)
        val timeStyle = textStyle.copy(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
        val dateStyle = textStyle.copy(fontSize = 14.sp, lineHeight = 18.sp)
        val envelope = remember(measurer, badgeStyle, timeStyle, dateStyle, density) {
            fun width(text: String, style: androidx.compose.ui.text.TextStyle) =
                ceil(measurer.measure(text, style).size.width / density.density).toInt()
            val badges = (1..99).map { it.toString() } + listOf("REC", "99+")
            val badgeWidth = badges.maxOf { width(it, badgeStyle) }
            val badgeHeight = badges.maxOf { measurer.measure(it, badgeStyle).size.height }
            val widestTimeDigit = ('0'..'9').maxBy { width(it.toString(), timeStyle) }
            val widestDateDigit = ('0'..'9').maxBy { width(it.toString(), dateStyle) }
            val dateNumbers = "$widestDateDigit$widestDateDigit/$widestDateDigit$widestDateDigit"
            val timeNumbers = "$widestTimeDigit$widestTimeDigit:$widestTimeDigit$widestTimeDigit"
            val clockWidth = maxOf(width(timeNumbers, timeStyle),
                Home.VI_WEEKDAY.maxOf { width("$it, $dateNumbers", dateStyle) })
            Triple(64 + badgeWidth, clockWidth, ceil(badgeHeight / density.density).toInt() + 4)
        }
        val actualClock = remember(measurer, timeStyle, dateStyle, now.time, now.status, density) {
            val time = measurer.measure(now.time, timeStyle).size
            val date = measurer.measure(now.status, dateStyle).size
            ceil(maxOf(time.width, date.width) / density.density).toInt() to
                ceil((time.height + date.height) / density.density).toInt()
        }
        if (envelope.third > Home.STATUS || actualClock.second > Home.STATUS) null else
            networkHeaderLayout(Home.GRID, envelope.first, maxOf(envelope.second, actualClock.first),
                wifiAvailable, mobileAvailable, parked, reserved)
    } else null
    val availability = headerAvailability(wifiAvailable || mobileAvailable, parked, reserved, layout != null)
    // Only categorical committed transitions; no additional measurement, polling or visible UI.
    val evidence = remember(availability, controls.wifi, controls.mobile, controls.pending != null, parked) {
        Triple(availability, controls, parked)
    }
    val lastEvidence = remember { arrayOfNulls<Triple<HeaderAvailability, NetworkCommandState, Boolean>>(1) }
    SideEffect {
        if (lastEvidence[0] != evidence) {
            lastEvidence[0] = evidence
            reportNetworkHeader?.invoke(evidence.first, evidence.second, evidence.third)
        }
        reserved = layout != null
    }

    val recPulseAlpha = if (isScreenRecording) {
        val pulse = rememberInfiniteTransition(label = "status-rec-pulse")
        pulse.animateFloat(
            initialValue = 1f,
            targetValue = 0.3f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "status-rec-alpha",
        ).value
    } else {
        1f
    }

    Row(
        modifier.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                now.time,
                color = palette.ink,
                fontSize = 24.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                now.status,
                color = palette.inkDim,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (layout == null) {
            Box(Modifier.size(20.dp, 18.dp).drawBehind { signalGlyph(palette.inkDim) })
            Box(Modifier.size(20.dp, 18.dp).drawBehind { wifiGlyph(palette.inkDim) })
        } else {
            NetworkControlIcon(NetworkControlId.WIFI, controls.wifi, parked && controls.pending == null, onNetworkControl)
            NetworkControlIcon(NetworkControlId.MOBILE, controls.mobile, parked && controls.pending == null, onNetworkControl)
            // Reserved airplane slot: no documented authorized OEM writer.
            Spacer(Modifier.size(64.dp))
        }

        // 64 dp automotive Activity Center trigger pill filling the 64 dp strip (>= 64×64 dp).
        val pillShape = RoundedCornerShape(32.dp)
        val pillBg = when {
            isScreenRecording -> palette.danger.copy(alpha = 0.22f)
            badgeText != null -> palette.accent.copy(alpha = 0.20f)
            else -> palette.panel.copy(alpha = 0.85f)
        }
        val pillBorder = when {
            isScreenRecording -> palette.danger
            badgeText != null -> palette.accent
            else -> palette.ink.copy(alpha = 0.14f)
        }
        Row(
            Modifier
                .height(64.dp)
                .then(if (layout == null) Modifier.widthIn(min = 64.dp) else Modifier.width(layout.bellWidth.dp))
                .clip(pillShape)
                .background(pillBg, pillShape)
                .border(1.dp, pillBorder, pillShape)
                .clickable(role = Role.Button, onClick = onOpenActivityCenter)
                .semantics { contentDescription = triggerDesc }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(22.dp).drawBehind { bellGlyph(palette.ink) })
            if (isScreenRecording) {
                Box(
                    Modifier
                        .alpha(recPulseAlpha)
                        .background(palette.danger, RoundedCornerShape(8.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "REC",
                        color = palette.onDanger,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            } else if (badgeText != null) {
                Box(
                    Modifier
                        .background(palette.danger, RoundedCornerShape(10.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = palette.onDanger,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Fixed slot with absent unsupported semantics, confirmed state and explicit lock. */
@Composable
private fun NetworkControlIcon(
    id: NetworkControlId,
    actual: AuditState,
    enabled: Boolean,
    onTap: (NetworkControlId) -> Unit,
) {
    if (actual != AuditState.ON && actual != AuditState.OFF) {
        Spacer(Modifier.size(64.dp))
        return
    }
    val palette = LocalLauncherPalette.current
    val on = actual == AuditState.ON
    val label = stringResource(if (id == NetworkControlId.WIFI) R.string.network_wifi else R.string.network_mobile)
    val status = stringResource(if (!enabled) R.string.network_locked else if (on) R.string.network_on else R.string.network_off)
    val shape = RoundedCornerShape(12.dp)
    val ink = if (on && enabled) palette.onAccent else palette.ink
    Box(Modifier.size(64.dp).clip(shape)
        .background(if (on && enabled) palette.accent else palette.panel)
        .border(1.dp, palette.seam, shape)
        .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = { onTap(id) })
        .semantics { contentDescription = label; stateDescription = status },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(34.dp).drawBehind {
                if (id == NetworkControlId.WIFI) wifiGlyph(ink)
                else {
                    // Data preference icon, never current signal-strength telemetry.
                    for (i in 0..3) {
                        val h = size.height * (.35f + .2f * i)
                        drawRoundRect(ink, Offset(size.width * .26f * i, size.height - h),
                            Size(size.width * .16f, h), androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
                    }
                }
                if (!on) drawLine(ink, Offset(2.dp.toPx(), 2.dp.toPx()),
                    Offset(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), 3.dp.toPx())
            })
            if (id == NetworkControlId.MOBILE) Text("4G", color = ink, fontSize = 10.sp,
                modifier = Modifier.clearAndSetSemantics {})
        }
        if (!enabled) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(16.dp).drawBehind {
            drawRoundRect(palette.panel, cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            val w = size.width
            val h = size.height
            drawArc(ink, 180f, 180f, false, Offset(w * .27f, h * .12f),
                Size(w * .46f, h * .62f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            drawRoundRect(ink, Offset(w * .2f, h * .48f), Size(w * .6f, h * .42f),
                androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        })
    }
}

@Composable
internal fun Car360Bubble(
    x: Float, y: Float, editEpoch: HomeEditEpoch?, focusEpoch: Long, captureFocus: () -> HomeEditFocus?,
    currentEdit: () -> HomeEditEpoch?,
    onMove: (HomeEditPermit, HomeEditFocus, Float, Float) -> Unit, onTap: () -> Unit,
    onDragState: (Boolean) -> Unit = {},
) {
    val palette = LocalLauncherPalette.current
    val size = BUBBLE_SIZE_DP.toFloat()
    val density = LocalDensity.current.density
    var pos by remember(x, y) { mutableStateOf(Offset(x, y)) }
    var dragging by remember { mutableStateOf(false) }
    val latestMove by rememberUpdatedState(onMove)
    val latestTap by rememberUpdatedState(onTap)
    val latestDragState by rememberUpdatedState(onDragState)
    val latestEdit by rememberUpdatedState(currentEdit)
    val latestCaptureFocus by rememberUpdatedState(captureFocus)
    val label = stringResource(R.string.chip_360)
    Box(
        Modifier
            .offset { IntOffset((pos.x * density).roundToInt(), (pos.y * density).roundToInt()) }
            .size(BUBBLE_SIZE_DP.dp)
            .graphicsLayer {
                val s = if (dragging) 1.08f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(palette.panel.copy(alpha = 0.94f), CircleShape)
            .border(if (dragging) 2.5.dp else 2.dp, palette.accent, CircleShape)
            .pointerInput(density, editEpoch, focusEpoch, x, y) {
                // Single recognizer: movement, including a forbidden drag, never becomes a tap.
                // Epoch changes cancel the complete pointer session; finally restores saved position.
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun inside(pos: Offset) = pos.x >= 0 && pos.y >= 0 && pos.x < this@pointerInput.size.width && pos.y < this@pointerInput.size.height
                    // Match tap detector's ownership: only a down inside this target can
                    // initiate, consume the down, and cancel a sub-slop release outside.
                    if (!inside(down.position)) return@awaitEachGesture
                    down.consume()
                    val focus = latestCaptureFocus()
                    val permit = editEpoch?.takeIf { latestEdit() == it && focus?.valid() == true }?.let(::HomeEditPermit)
                    var moved = false
                    var deltaTotal = Offset.Zero
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (event.changes.any { it.id != down.id && it.pressed } || change.isConsumed) break
                            val delta = change.positionChange()
                            deltaTotal += delta
                            if (!moved && deltaTotal.getDistance() > viewConfiguration.touchSlop) moved = true
                            if (!moved && !inside(change.position)) break
                            if (moved) {
                                change.consume()
                                if (permit?.active(latestEdit()) == true && focus?.valid() == true) {
                                    if (!dragging) { dragging = true; latestDragState(true) }
                                    val (nx, ny) = clampBubble(pos.x + delta.x / density, pos.y + delta.y / density, size)
                                    pos = Offset(nx, ny)
                                } else {
                                    permit?.cancel()
                                    pos = Offset(x, y)
                                    if (dragging) { dragging = false; latestDragState(false) }
                                }
                            }
                            if (!change.pressed) {
                                if (!moved && inside(change.position)) {
                                    change.consume()
                                    latestTap()
                                } else if (dragging && permit?.active(latestEdit()) == true && focus?.valid() == true) {
                                    latestMove(permit, focus, pos.x, pos.y)
                                }
                                break
                            }
                            if (!moved) {
                                // A parent/peer may consume after Main. Match the original
                                // tap cancellation on the Final pass before seeing another event.
                                val finalEvent = awaitPointerEvent(PointerEventPass.Final)
                                if (finalEvent.changes.any { it.isConsumed }) break
                            }
                        }
                    } finally {
                        permit?.cancelUnsubmitted()
                        pos = Offset(x, y)
                        if (dragging) { dragging = false; latestDragState(false) }
                    }
                }
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun SideCamComposeFallback(
    state: HomeUiState,
    telemetryFlow: StateFlow<TelemetryState>,
    onDismiss: () -> Unit,
    onExpand360: (CameraViewAngle) -> Unit,
) {
    val detect by LocalContext.current.appEntryPoints().detectionBus().frames.collectAsStateWithLifecycle()
    val config by LocalContext.current.appEntryPoints().cameraPreviewBridge().quadConfigFlow.collectAsStateWithLifecycle()
    val systemNight = isSystemInDarkTheme()
    val homeNight = LocalLauncherPalette.current.isNight
    AndroidView(
        factory = { ctx ->
            SideCamOverlayView(ctx, state.fallbackSideOverlay, systemNight, onDismiss, onExpand360, telemetry = telemetryFlow)
        },
        update = { view ->
            config // The view reads the camera map from the bridge when it draws.
            view.applyTheme(systemNight)
            view.setHomeNight(homeNight)
            view.setSide(state.fallbackSideOverlay)
            view.updateState(state)
            view.updateDetection(detect)
        },
        onRelease = { view -> view.clearBuffers() },
        modifier = Modifier.at(0, 0, Home.RAIL + Home.GRID + Home.CAR, Home.H),
    )
}

@Composable
private fun FullScreen360ComposeFallback(
    state: HomeUiState,
    actions: HomeActions,
    telemetryFlow: StateFlow<TelemetryState>,
    isNight: Boolean,
    onSelectAngle: (CameraViewAngle) -> Unit,
    onClose: () -> Unit,
    onHome: () -> Unit,
    onOpenStock360: () -> Unit,
) {
    val detectionBus = LocalContext.current.appEntryPoints().detectionBus()
    val detect by detectionBus.frames.collectAsStateWithLifecycle()
    val detectGate = LocalContext.current.appEntryPoints().detectGate()
    val cameraSource by detectGate.sourceFlow.collectAsStateWithLifecycle()
    val cameraPreviewBridge = LocalContext.current.appEntryPoints().cameraPreviewBridge()
    val quadConfig by cameraPreviewBridge.quadConfigFlow.collectAsStateWithLifecycle()
    AndroidView(
        factory = { ctx ->
            FullScreen360OverlayView(
                context = ctx,
                initialAngle = state.fallbackFull360Angle,
                onCalibrateTile = { angle, warp -> actions.onUpdateQuadTileCalibration(angle) { warp } },
                onSwapTiles = actions.onSwapCameraSlots,
                onRotateCamera = { angle, delta ->
                    if (delta < 0) actions.onCycleQuadAngleRotationCCW(angle) else actions.onCycleQuadAngleRotation(angle)
                },
                onToggleFlipX = actions.onToggleCameraFlipX,
                onToggleFlipY = actions.onToggleCameraFlipY,
                onRearTrim = actions.onRearTrim,
                isNight = isNight,
                onSelectAngle = onSelectAngle,
                onClose = onClose,
                onTouched = actions.onTouchFull360,
                onOpenStock360 = onOpenStock360,
                telemetry = telemetryFlow,
                onHome = onHome,
            )
        },
        update = { view ->
            view.applyTheme(isNight)
            view.setActiveAngle(state.fallbackFull360Angle)
            view.updateCameraMap(quadConfig.cameraMap)
            view.updateDrivingState(state.drivingState)
            view.updateRearTrim(state.rearTrim)
            view.updateCarColor(state.carColor)
            view.updateCalibration(state.quadTileCalibrations, state.quadTileInsets)
            view.updateDetection(detect)
            view.updateCameraSource(cameraSource)
            view.setSpeedLimit(state.speedLimit)
        },
        onRelease = { view -> view.clearBuffers() },
        modifier = Modifier.fillMaxSize(),
    )
}

@Preview(name = "ZA002 home 1600x720", widthDp = 1600, heightDp = 720, showBackground = true)
@Composable
private fun ScreenPreview() {
    val clock = remember {
        MutableStateFlow(ClockNow("19:10", "Thứ 2, 7/12", monthCard(LocalDate.of(2026, 12, 7)), 19))
    }
    val telemetry = remember {
        MutableStateFlow(
            TelemetryState(
                climate = ClimateState(),
                battery = 88,
                canSpeed = 0,
                displaySpeed = 0,
                gear = "P",
            ),
        )
    }
    val activityCenter = remember { MutableStateFlow(ActivityCenterUiState()) }
    Za002Theme(darkTheme = true) {
        HomeScreen(
            state = HomeUiState(
                weather = Weather("Đà Nẵng", "Có mây", "27°C", "93,0%", "4,7 km/h"),
                mediaNow = NowPlaying(app = "YouTube Music", title = "Bài hát mẫu", playing = true),
                address = "Đường Bạch Đằng, Hải Châu, Đà Nẵng",
                speedLimit = 50,
                carModel = CAR_MODELS.first(),
                carColor = CarColor.YELLOW,
                modelPhoto = carModel("vf3").photo?.let { carDrawable(CarColor.YELLOW) },
                plate = DEFAULT_PLATE,
            ),
            telemetryFlow = telemetry,
            clockFlow = clock,
            activityCenterFlow = activityCenter,
            actions = HomeActions(
                onRail = {},
                onTile = { _, _ -> },
                onSelectPane = {},
                onRequestDefaultHome = {},
                onOpenSystemSettings = {},
                onSwapPane = {},
                onExpandPane = {},
                onClosePane = {},
                onMedia = {},
                onVolume = {},
                onGrantMedia = {},
                onOpenTimeSettings = {},
                onOpenCalendar = {},
                onRefreshAir = {},
                onRequestLocation = {},
                onToggleMedia = {},
                onToggleCalendar = {},
                onModel = {},
                onColor = {},
                onPlate = {},
                onToggleBubble = {},
                onToggleAdas = {},
                onSetAdasViewMode = {},
                onToggleAdasAudio = {},
                onSetAdasCameraFeedMode = {},
                onSetQuadAngleQuadrant = { _, _ -> },
                onCycleQuadAngleRotation = {},
                onCycleQuadAngleRotationCCW = {},
                onResetQuadCameraOrder = {},
                onSetAdasCameraAngle = {},
                onToggleAdasSurround = {},
                onReconnectUsbCan = {},
                onRetryCamera = {},
                onBubbleMove = { _, _, _, _ -> },
                onOpen360 = {},
                onImportModel = {},
                onDeleteModel = {},
                decodeModelFile = { null },
            ),
            activityActions = ActivityCenterActions(
                onOpen = {},
                onDismiss = {},
                onQuickScreenshot = {},
                onBugSnapshot = {},
                onToggleScreenRecord = {},
                onStopScreenRecord = {},
                onToggleAutoClear = {},
                onClearAllNotifications = {},
                onDismissNotification = {},
                onClickNotification = {},
                onGrantNotificationAccess = {},
                onToggleTpmsScan = {},
                onToggleTpmsMonitoring = {},
                onRequestTpmsPermission = {},
                onSelectTpmsUnit = {},
                onBindTpmsSensor = { _, _ -> },
                onUnbindTpmsWheel = {},
                onSwapTpmsWheels = { _, _ -> },
                loadAppIcon = { null },
            ),
        )
    }
}
