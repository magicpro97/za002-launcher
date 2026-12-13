package com.magicpro97.za002launcher.ui

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.Home
import com.magicpro97.za002launcher.LocalLauncherPalette
import com.magicpro97.za002launcher.NowPlaying
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.data.Weather
import com.magicpro97.za002launcher.lunarLabel
import com.magicpro97.za002launcher.widgetHeights
import kotlinx.coroutines.flow.StateFlow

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
    val mediaLabel = stringResource(R.string.widget_media)
    val calendarLabel = stringResource(R.string.widget_calendar)
    Box(modifier) {
        Column(Modifier.fillMaxSize()) {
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
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WidgetChip(mediaLabel, showMedia, actions.onToggleMedia)
            WidgetChip(calendarLabel, showCalendar, actions.onToggleCalendar)
        }
    }
}

@Composable
private fun WidgetChip(label: String, on: Boolean, onToggle: () -> Unit) {
    val palette = LocalLauncherPalette.current
    val tint = if (on) palette.ink else palette.inkDim
    val desc = if (on) {
        stringResource(R.string.cd_hide_widget, label)
    } else {
        stringResource(R.string.cd_show_widget, label)
    }
    Row(
        Modifier.height(24.dp)
            .background(if (on) palette.panel else Color.Transparent, RoundedCornerShape(7.dp))
            .border(1.dp, if (on) palette.panel else Color(0x556F7686), RoundedCornerShape(7.dp))
            .clickable(onClick = onToggle)
            .semantics { contentDescription = desc }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(8.dp)) {
            if (on) drawCircle(tint) else drawCircle(tint, style = Stroke(1.5f))
        }
        Spacer(Modifier.width(6.dp))
        Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
    Box(modifier.clickable(onClick = onOpenTimeSettings)) {
        Text(
            now.time, color = palette.ink, fontSize = 40.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, modifier = Modifier.at(37, 14, 200, 40),
        )
        Text(
            weather?.city ?: "", color = palette.ink, fontSize = 20.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.at(34, 74, 120, 26),
        )
        Text(
            weather?.sky ?: "", color = palette.ink, fontSize = 20.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.at(34, 118, 120, 30),
        )
        Canvas(Modifier.at(160, 112, 36, 37)) { sunCloudGlyph(palette.sun, palette.glyph) }

        Text(
            weather?.note ?: "", color = palette.inkDim, fontSize = 14.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.at(34, 150, 150, 20),
        )

        Metric(28, Home.red, weather?.temp) { thermoGlyph(it) }
        Metric(85, Home.humidity, weather?.humidity) { dropGlyph(it) }
        Metric(135, palette.inkDim, weather?.wind) { windGlyph(it) }
    }
}

@Composable
private fun Metric(y: Int, tint: Color, value: String?, draw: DrawScope.(Color) -> Unit) {
    val palette = LocalLauncherPalette.current
    Box(Modifier.at(294, y - 6, 150, 30)) {
        Canvas(Modifier.at(0, 0, 26, 26)) { draw(tint) }
        Text(
            value ?: "", color = palette.inkDim, fontSize = 18.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.at(34, 3, 110, 24),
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
    Box(modifier) {
        Text(
            now.app ?: "", color = palette.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.at(26, 20, 340, 28),
        )
        Text(
            now.title ?: "", color = palette.inkDim, fontSize = 18.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.at(26, 58, 400, 24),
        )
        if (now.needsGrant) {
            Text(
                grantPrompt, color = palette.ink, fontSize = 13.sp,
                maxLines = 1, modifier = Modifier.at(26, 86, 240, 18)
                    .clickable(onClick = onGrant)
                    .semantics { contentDescription = grantDesc },
            )
        }
        MediaButton(Modifier.at(46, 108, 29, 29), onMedia, KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            prevGlyph(palette.ink)
        }
        MediaButton(Modifier.at(217, 104, 36, 44), onMedia, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (now.playing) pauseGlyph(palette.ink) else playGlyph(palette.ink)
        }
        MediaButton(Modifier.at(387, 108, 29, 29), onMedia, KeyEvent.KEYCODE_MEDIA_NEXT) {
            nextGlyph(palette.ink)
        }
    }
}

@Composable
private fun MediaButton(
    modifier: Modifier,
    onMedia: (Int) -> Unit,
    key: Int,
    draw: DrawScope.() -> Unit,
) {
    Box(modifier.clickable { onMedia(key) }) {
        Canvas(Modifier.fillMaxSize()) { draw() }
    }
}

@Composable
private fun CalendarCard(
    clockFlow: StateFlow<ClockNow>,
    onOpenCalendar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val now by clockFlow.collectAsStateWithLifecycle()
    val month = now.month
    var monthOffset by remember { mutableIntStateOf(0) }
    val shown = remember(month.today, monthOffset) {
        if (monthOffset == 0) month else monthCard(month.today.plusMonths(monthOffset.toLong()), month.today)
    }
    val prevDesc = stringResource(R.string.cd_prev_month)
    val nextDesc = stringResource(R.string.cd_next_month)
    Box(modifier) {
        Text(
            shown.title, color = palette.ink, fontSize = 30.sp, maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.at(64, 20, Home.COL - 128, 36).clickable(onClick = onOpenCalendar),
        )
        CarIcon(
            Modifier.at(15, 10, 36, 42)
                .clickable { monthOffset-- }
                .semantics { contentDescription = prevDesc },
        ) { chevron(false, palette.glyph) }
        CarIcon(
            Modifier.at(412, 10, 36, 42)
                .clickable { monthOffset++ }
                .semantics { contentDescription = nextDesc },
        ) { chevron(true, palette.glyph) }

        Home.CAL_HEADER.forEachIndexed { index, label ->
            Text(
                label, color = palette.inkDim, fontSize = 20.sp, maxLines = 1, textAlign = TextAlign.Center,
                modifier = Modifier.at(18 + index * 61, 73, 61, 24),
            )
        }

        val todayIndex = shown.cells.indexOf(shown.today)
        if (todayIndex >= 0) {
            Box(
                Modifier.at(18 + (todayIndex % 7) * 61, 103 + (todayIndex / 7) * 48, 52, 52)
                    .background(Color(0x332E7BD6), RoundedCornerShape(8.dp))
                    .border(1.dp, palette.panel, RoundedCornerShape(8.dp)),
            )
        }

        shown.cells.forEachIndexed { index, date ->
            if (date == null) return@forEachIndexed
            val cellX = 18 + (index % 7) * 61
            val cellY = 103 + (index / 7) * 48
            val today = index == todayIndex
            Text(
                "${date.dayOfMonth}",
                color = palette.ink,
                fontSize = 17.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.at(cellX + 7, cellY + 7, 40, 22),
            )
            Text(
                date.lunarLabel(),
                color = if (today) palette.ink else palette.inkDim,
                fontSize = 11.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.at(cellX + 7, cellY + 28, 40, 16),
            )
        }
    }
}
