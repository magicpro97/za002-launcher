package com.magicpro97.za002launcher.ui

import android.media.AudioManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.CAR_MODELS
import com.magicpro97.za002launcher.CarColor
import com.magicpro97.za002launcher.ClimateState
import com.magicpro97.za002launcher.DEFAULT_PLATE
import com.magicpro97.za002launcher.Home
import com.magicpro97.za002launcher.LocalLauncherPalette
import com.magicpro97.za002launcher.NowPlaying
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.Za002Theme
import com.magicpro97.za002launcher.carDrawable
import com.magicpro97.za002launcher.carModel
import com.magicpro97.za002launcher.clampBubble
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.BUBBLE_SIZE_DP
import com.magicpro97.za002launcher.data.Weather
import com.magicpro97.za002launcher.inkOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import kotlin.math.roundToInt

private const val PER_PAGE = 16

@Composable
internal fun HomeScreen(
    state: HomeUiState,
    clockFlow: StateFlow<ClockNow>,
    actions: HomeActions,
) {
    val palette = LocalLauncherPalette.current
    var editingPlate by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(palette.background)) {
        Row(Modifier.fillMaxSize()) {
            LeftRail(actions.onRail, Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-left"))
            GridPane(
                clockFlow = clockFlow,
                weather = state.weather,
                tiles = state.tiles,
                onTile = actions.onTile,
                modifier = Modifier.width(Home.GRID.dp).fillMaxHeight().pane("grid"),
            )
            CarStatusPane(
                state = state,
                actions = actions,
                onEditPlate = { editingPlate = true },
                modifier = Modifier.width(Home.CAR.dp).fillMaxHeight().pane("car-status"),
            )
            if (state.columnTaken) {
                Spacer(Modifier.width(Home.COL.dp).fillMaxHeight().pane("widgets"))
            } else {
                WidgetColumn(
                    clockFlow = clockFlow,
                    weather = state.weather,
                    mediaNow = state.mediaNow,
                    showMedia = state.showMedia,
                    showCalendar = state.showCalendar,
                    actions = actions,
                    modifier = Modifier.width(Home.COL.dp).fillMaxHeight().pane("widgets"),
                )
            }
            RightRail(
                onRail = actions.onRail,
                onVolume = actions.onVolume,
                modifier = Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-right"),
            )
        }
        Seam(95, 0, 1, 720)
        Seam(559, 0, 1, 720)
        Seam(1039, 0, 1, 720)
        Seam(1503, 0, 1, 720)
        if (!state.columnTaken && (state.showMedia || state.showCalendar)) Seam(1040, 179, 464, 1)
        if (!state.columnTaken && state.showMedia && state.showCalendar) Seam(1040, 359, 464, 1)
        Seam(96, 59, 464, 1)

        if (state.showBubble) {
            Car360Bubble(
                x = state.bubbleX,
                y = state.bubbleY,
                onMove = actions.onBubbleMove,
                onTap = actions.onOpen360,
            )
        }
        if (editingPlate) {
            PlateDialog(
                initial = state.plate,
                onDismiss = { editingPlate = false },
                onConfirm = { text -> actions.onPlate(text); editingPlate = false },
            )
        }
    }
}

@Composable
private fun Seam(x: Int, y: Int, w: Int, h: Int) {
    Box(Modifier.at(x, y, w, h).background(Home.seam))
}

@Composable
private fun LeftRail(onRail: (Rail) -> Unit, modifier: Modifier = Modifier) {
    val items = remember {
        listOf(Rail.SOUND, Rail.SETTINGS, Rail.GRID, Rail.MAP, Rail.YOUTUBE, Rail.CHROME)
    }
    Box(modifier) {
        items.forEachIndexed { index, item ->
            RailButton(
                item = item,
                active = item == Rail.GRID,
                modifier = Modifier.at(26, Home.LEFT_RAIL_Y[index] - 22, 44, 44),
                onClick = { onRail(item) },
            )
        }
    }
}

@Composable
private fun RightRail(
    onRail: (Rail) -> Unit,
    onVolume: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    Box(modifier) {
        RailButton(
            Rail.RADIO, false, Modifier.at(26, Home.RIGHT_RAIL_Y[0] - 22, 44, 44),
            onClick = { onRail(Rail.RADIO) },
        )
        RailButton(
            Rail.GRID, true, Modifier.at(26, Home.RIGHT_RAIL_Y[1] - 22, 44, 43),
            onClick = { onRail(Rail.GRID) },
        )
        Column(
            Modifier.at(14, 418, 66, 200).background(palette.panel, RoundedCornerShape(33.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            RailButton(
                Rail.VOLUME_UP, false, Modifier.size(48.dp),
                onClick = { onVolume(AudioManager.ADJUST_RAISE) },
            )
            Spacer(Modifier.height(56.dp))
            RailButton(
                Rail.VOLUME_DOWN, false, Modifier.size(48.dp),
                onClick = { onVolume(AudioManager.ADJUST_LOWER) },
            )
        }
    }
}

@Composable
private fun RailButton(item: Rail, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val palette = LocalLauncherPalette.current
    val tint = if (active) palette.ink else palette.inkDim
    Box(modifier.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { glyph(item, tint) }
    }
}

@Composable
private fun GridPane(
    clockFlow: StateFlow<ClockNow>,
    weather: Weather?,
    tiles: List<AppEntry>,
    onTile: (AppEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    Box(modifier) {
        StatusStrip(clockFlow, weather, Modifier.at(0, 0, Home.GRID, Home.STATUS))
        val pageCount = ((tiles.size + PER_PAGE - 1) / PER_PAGE).coerceAtLeast(1)
        val pager = rememberPagerState(pageCount = { pageCount })
        val card = palette.appCard

        Box(
            Modifier.at(Home.CARD_INSET, Home.STATUS, Home.CARD_W, 660).background(card),
        ) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { index ->
                AppPage(tiles.drop(index * PER_PAGE).take(PER_PAGE), card, onTile)
            }
            Row(
                Modifier.align(Alignment.BottomCenter).offset(y = (-16).dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repeat(pageCount) { index ->
                    val active = index == pager.currentPage
                    Box(
                        Modifier.size(if (active) 20.dp else 4.dp, 4.dp).background(
                            if (active) inkOn(card) else inkOn(card).copy(alpha = 0.5f),
                            RoundedCornerShape(2.dp),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppPage(
    pageTiles: List<AppEntry>,
    card: Color,
    onTile: (AppEntry) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(start = 14.dp, top = Home.PAGE_TOP.dp)) {
        pageTiles.chunked(Home.COLS).forEach { row ->
            Row { row.forEach { entry -> AppCell(entry, card, onTile) } }
        }
    }
}

@Composable
private fun AppCell(
    entry: AppEntry,
    card: Color,
    onTile: (AppEntry) -> Unit,
) {
    Column(
        Modifier.width(Home.CELL_W.dp).height(Home.CELL_H.dp).clickable { onTile(entry) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bitmap = remember(entry) {
            entry.icon?.let { runCatching { it.toBitmap().asImageBitmap() }.getOrNull() }
        }
        if (bitmap != null) {
            Image(bitmap, entry.label, Modifier.size(Home.ICON.dp))
        } else {
            Box(Modifier.size(Home.ICON.dp)) {
                Canvas(Modifier.fillMaxSize()) { musicTileGlyph() }
            }
        }
        Text(
            entry.label, color = inkOn(card), fontSize = 14.sp, lineHeight = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.width(Home.CELL_W.dp).offset(y = 3.dp),
        )
    }
}

@Composable
private fun StatusStrip(
    clockFlow: StateFlow<ClockNow>,
    weather: Weather?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val now by clockFlow.collectAsStateWithLifecycle()
    Box(modifier) {
        Text(
            now.status, color = palette.inkDim, fontSize = 16.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.at(6, 20, 104, 20),
        )
        Text(
            weather?.temp ?: "", color = palette.inkDim, fontSize = 16.sp, maxLines = 1,
            modifier = Modifier.at(114, 20, 68, 20),
        )
        Text(now.time, color = palette.ink, fontSize = 16.sp, maxLines = 1, modifier = Modifier.at(213, 20, 70, 20))
        Canvas(Modifier.at(377, 18, 24, 20)) { signalGlyph(palette.inkDim) }
        Canvas(Modifier.at(423, 17, 24, 22)) { wifiGlyph(palette.inkDim) }
    }
}

@Composable
private fun Car360Bubble(x: Float, y: Float, onMove: (Float, Float) -> Unit, onTap: () -> Unit) {
    val palette = LocalLauncherPalette.current
    val size = BUBBLE_SIZE_DP.toFloat()
    val density = LocalDensity.current.density
    var pos by remember(x, y) { mutableStateOf(Offset(x, y)) }
    val label = stringResource(R.string.chip_360)
    Box(
        Modifier
            .offset { IntOffset((pos.x * density).roundToInt(), (pos.y * density).roundToInt()) }
            .size(BUBBLE_SIZE_DP.dp)
            .background(palette.panel.copy(alpha = 0.90f), CircleShape)
            .border(1.5.dp, Color(0xFF7FB2E5), CircleShape)
            .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
            .pointerInput(density) {
                detectDragGestures(
                    onDragEnd = { onMove(pos.x, pos.y) },
                ) { change, drag ->
                    change.consume()
                    val (nx, ny) = clampBubble(pos.x + drag.x / density, pos.y + drag.y / density, size)
                    pos = Offset(nx, ny)
                }
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Preview(name = "ZA002 home 1600x720", widthDp = 1600, heightDp = 720, showBackground = true)
@Composable
private fun ScreenPreview() {
    val clock = remember {
        MutableStateFlow(ClockNow("19:10", "Thứ 2, 7/12", monthCard(LocalDate.of(2026, 12, 7))))
    }
    Za002Theme(darkTheme = true) {
        HomeScreen(
            state = HomeUiState(
                weather = Weather("Đà Nẵng", "Có mây", "27°C", "93,0%", "4,7 km/h"),
                climate = ClimateState(),
                battery = 88,
                canSpeed = 0,
                gear = "P",
                mediaNow = NowPlaying(app = "YouTube Music", title = "Bài hát mẫu", playing = true),
                address = "Đường Bạch Đằng, Hải Châu, Đà Nẵng",
                speedLimit = 50,
                carModel = CAR_MODELS.first(),
                carColor = CarColor.YELLOW,
                modelPhoto = carModel("vf3").photo?.let { carDrawable(CarColor.YELLOW) },
                plate = DEFAULT_PLATE,
            ),
            clockFlow = clock,
            actions = HomeActions(
                onRail = {},
                onTile = {},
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
                onBubbleMove = { _, _ -> },
                onOpen360 = {},
                onImportModel = {},
                onDeleteModel = {},
                decodeModelFile = { null },
            ),
        )
    }
}
