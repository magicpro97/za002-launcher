package com.magicpro97.za002launcher

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One launcher activity with its icon already decoded. */
private class AppEntry(val component: ComponentName, val label: String, val icon: Drawable)

/** One month of the calendar card: title, the cells (nulls lead in) and today. */
private class MonthCard(val title: String, val cells: List<LocalDate?>, val today: LocalDate)

/** Everything the home redraws once a second. */
private class Now(val time: String, val status: String, val month: MonthCard)

/** The fixed rail entries; SOUND..CHROME sit on the left, RADIO..VOLUME on the right. */
private enum class Rail(val label: String) {
    SOUND("Âm thanh"), SETTINGS("Cài đặt"), GRID("Ứng dụng"), MAP("Bản đồ"),
    YOUTUBE("YouTube"), CHROME("Chrome"),
    RADIO("Radio"), VOLUME_UP("Tăng âm lượng"), VOLUME_DOWN("Giảm âm lượng"),
}

/**
 * Home geometry, read pixel by pixel off docs/reference/target-home-1600x720.png - the owner's
 * screenshot of the real unit. The panel runs at density 160, so 1 px in that PNG is 1 dp here.
 *
 * Five panes, left to right: 96 rail, 464 app grid, 480 car status, 464 widgets, 96 rail, with a
 * 1 px seam between them; the widget column splits 179 / 179 / 360 the same way.
 */
private object Home {
    const val RAIL = 96
    const val GRID = 464
    const val CAR = 480
    const val COL = 464

    /** Status strip above the light app card, inside the grid pane. */
    const val STATUS = 60
    const val CARD_INSET = 4
    const val CARD_W = 456

    const val ICON = 65
    const val CELL_W = 109
    const val CELL_H = 156

    /** Widget cards down the right column: time+weather, media, calendar. */
    const val CARD_A = 179
    const val CARD_B = 179
    const val CARD_C = 360

    /** Rail icon centres, measured from the screenshot. */
    val LEFT_RAIL_Y = intArrayOf(76, 182, 297, 411, 526, 641)
    val RIGHT_RAIL_Y = intArrayOf(126, 285)

    val navy = Color(0xFF19233A)
    val seam = Color(0xFF101D2F)
    val paper = Color(0xFFE5E4E0)
    val ink = Color(0xFF707070)
    val fg = Color(0xFFE6E8EC)
    val dim = Color(0xFF9AA1AF)
    val green = Color(0xFF23B351)
    val red = Color(0xFFC0282F)
    val blue = Color(0xFF2A6D9C)
    val pill = Color(0xFF3E4759)

    val VI_WEEKDAY = listOf("Thứ 2", "Thứ 3", "Thứ 4", "Thứ 5", "Thứ 6", "Thứ 7", "Chủ nhật")
    val CAL_HEADER = listOf("CN", "T2", "T3", "T4", "T5", "T6", "T7")
}

/**
 * Home screen for the TMAS ZA002 unit (1600x720, density 160), Compose only.
 *
 * Geometry comes from the owner's own screenshot of the running unit, behaviour from the stock
 * car cards in assets/carhome/CAR_HOME_V5.jar (BaseCarStatusCard, BaseWeatherCard, BaseTimeCard,
 * BaseMediaCard, BaseDockCard). The sa205 theme layouts are NOT a source here: they do not
 * describe this screen.
 */
class MainActivity : AppCompatActivity() {

    private var apps by mutableStateOf<List<AppEntry>>(emptyList())

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            apps = installedApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        apps = installedApps()
        ContextCompat.registerReceiver(
            this, packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        setContent {
            val now by produceState(now(), this) {
                while (true) {
                    value = this@MainActivity.now()
                    delay(1000)
                }
            }
            Screen(
                now = now,
                apps = apps,
                onRail = ::rail,
                onLaunch = ::launch,
                onMedia = ::mediaKey,
                onVolume = ::volume,
            )
        }
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ the five panes

    @Composable
    private fun Screen(
        now: Now,
        apps: List<AppEntry>,
        onRail: (Rail) -> Unit,
        onLaunch: (ComponentName) -> Unit,
        onMedia: (Int) -> Unit,
        onVolume: (Int) -> Unit,
    ) {
        Box(Modifier.fillMaxSize().background(Home.navy)) {
            Row(Modifier.fillMaxSize()) {
                LeftRail(onRail, Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-left"))
                GridPane(now, apps, onLaunch, Modifier.width(Home.GRID.dp).fillMaxHeight().pane("grid"))
                CarStatus(modifier = Modifier.width(Home.CAR.dp).fillMaxHeight().pane("car-status"))
                WidgetColumn(now, onMedia, Modifier.width(Home.COL.dp).fillMaxHeight().pane("widgets"))
                RightRail(onRail, onVolume, Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-right"))
            }
            // The screenshot separates the panes with a single dark pixel, over the navy.
            Seam(95, 0, 1, 720)
            Seam(559, 0, 1, 720)
            Seam(1039, 0, 1, 720)
            Seam(1503, 0, 1, 720)
            Seam(1040, 179, 464, 1)
            Seam(1040, 359, 464, 1)
        }
    }

    /** Names a pane for `uiautomator dump`, so the measured bounds can be checked against the spec. */
    private fun Modifier.pane(name: String) = semantics { contentDescription = "pane:$name" }

    @Composable
    private fun Seam(x: Int, y: Int, w: Int, h: Int) {
        Box(Modifier.at(x, y, w, h).background(Home.seam))
    }

    // ------------------------------------------------------------------ rails

    @Composable
    private fun LeftRail(onRail: (Rail) -> Unit, modifier: Modifier) {
        val items = listOf(
            Rail.SOUND, Rail.SETTINGS, Rail.GRID, Rail.MAP, Rail.YOUTUBE, Rail.CHROME,
        )
        Box(modifier) {
            items.forEachIndexed { index, item ->
                // The app grid is the active tab in the screenshot: it is drawn in full white.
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
    private fun RightRail(onRail: (Rail) -> Unit, onVolume: (Int) -> Unit, modifier: Modifier) {
        Box(modifier) {
            RailButton(
                Rail.RADIO, false, Modifier.at(26, Home.RIGHT_RAIL_Y[0] - 22, 44, 44),
                onClick = { onRail(Rail.RADIO) },
            )
            RailButton(
                Rail.GRID, true, Modifier.at(26, Home.RIGHT_RAIL_Y[1] - 22, 44, 43),
                onClick = { onRail(Rail.GRID) },
            )
            // One 66x200 pill holds both volume steps, as in the screenshot.
            Column(
                Modifier.at(14, 418, 66, 200).background(Home.pill, RoundedCornerShape(33.dp)),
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
        val tint = if (active) Color.White else Home.dim
        Box(modifier.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) { glyph(item, tint) }
        }
    }

    // ------------------------------------------------------------------ app grid pane

    @Composable
    private fun GridPane(
        now: Now,
        apps: List<AppEntry>,
        onLaunch: (ComponentName) -> Unit,
        modifier: Modifier,
    ) {
        Box(modifier) {
            StatusStrip(now, Modifier.at(0, 0, Home.GRID, Home.STATUS))
            val state = rememberLazyGridState()
            val pages = ((apps.size + PER_PAGE - 1) / PER_PAGE).coerceAtLeast(1)
            val page by remember(apps) { derivedStateOf { state.firstVisibleItemIndex / PER_PAGE } }

            Box(
                Modifier.at(Home.CARD_INSET, Home.STATUS, Home.CARD_W, 660)
                    .background(Home.paper)
            ) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, top = 37.dp),
                ) {
                    items(apps, key = { it.component.flattenToString() }) { entry ->
                        AppCell(entry, onLaunch)
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).offset(y = (-16).dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(pages) { index ->
                        val active = index == page
                        Box(
                            Modifier.size(if (active) 20.dp else 4.dp, 4.dp).background(
                                if (active) Color.White else Color(0x66FFFFFF),
                                RoundedCornerShape(2.dp),
                            )
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun AppCell(entry: AppEntry, onLaunch: (ComponentName) -> Unit) {
        Column(
            Modifier.width(Home.CELL_W.dp).height(Home.CELL_H.dp)
                .clickable { onLaunch(entry.component) },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val bitmap = remember(entry) { entry.icon.toBitmap().asImageBitmap() }
            Image(bitmap, entry.label, Modifier.size(Home.ICON.dp))
            Text(
                entry.label, color = Home.ink, fontSize = 14.sp, lineHeight = 15.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().offset(y = 3.dp),
            )
        }
    }

    /**
     * The strip above the light card: weekday+date, outside temperature, clock, signal, wifi.
     * The temperature is the weather card's data, so it shows the same "--" as that card.
     */
    @Composable
    private fun StatusStrip(now: Now, modifier: Modifier) {
        Box(modifier) {
            Text(
                now.status, color = Home.dim, fontSize = 16.sp, maxLines = 1,
                modifier = Modifier.at(6, 20, 84, 20),
            )
            Text("-- °C", color = Home.dim, fontSize = 16.sp, maxLines = 1, modifier = Modifier.at(89, 20, 70, 20))
            Text(now.time, color = Home.fg, fontSize = 16.sp, maxLines = 1, modifier = Modifier.at(213, 20, 70, 20))
            Canvas(Modifier.at(377, 18, 24, 20)) { signalGlyph(Home.dim) }
            Canvas(Modifier.at(423, 17, 24, 22)) { wifiGlyph(Home.dim) }
        }
    }

    // ------------------------------------------------------------------ car status pane

    /**
     * Speed, gear, range and the car scene. BaseCarStatusCard fills these from CarStatus and
     * McuManager, which a normal app cannot reach.
     *
     * ponytail: speed is the base class's own no-fix fallback "0" (a live value needs
     * ACCESS_FINE_LOCATION and a runtime prompt); gear, range, charge, AC and the three red
     * telltales are MCU/CAN values with no public API, so this pane shows the screenshot's
     * constants until the app runs with the vendor McuManager on its classpath.
     */
    @Composable
    private fun CarStatus(modifier: Modifier) {
        Box(modifier) {
            Canvas(Modifier.fillMaxSize()) { carScene() }

            CarIcon(Modifier.at(6, 17, 44, 40)) { parkingGlyph(Home.red) }
            CarIcon(Modifier.at(56, 17, 40, 40)) { doorGlyph(Home.red) }
            CarIcon(Modifier.at(107, 17, 33, 40)) { seatbeltGlyph(Home.red) }

            Row(
                Modifier.at(320, 15, 74, 44).background(Home.blue, RoundedCornerShape(22.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(40.dp)) { fanGlyph(Color.White) }
                Text("2", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            CarIcon(Modifier.at(413, 15, 44, 44)) { snowGlyph(Color(0xFFD6D8DC)) }

            Text(
                "0", color = Color.White, fontSize = 96.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                textAlign = TextAlign.Center, modifier = Modifier.at(0, 67, Home.CAR, 90),
            )
            Text(
                "Km/h", color = Home.fg, fontSize = 26.sp, maxLines = 1, textAlign = TextAlign.Center,
                modifier = Modifier.at(0, 166, Home.CAR, 32),
            )
            Text(
                "P", color = Home.green, fontSize = 50.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                textAlign = TextAlign.Center, modifier = Modifier.at(0, 200, Home.CAR, 52),
            )
            Row(Modifier.at(298, 222, 172, 22), verticalAlignment = Alignment.CenterVertically) {
                Text("171 Km", color = Home.fg, fontSize = 18.sp, maxLines = 1)
                Spacer(Modifier.width(10.dp))
                Text("88%", color = Home.fg, fontSize = 18.sp, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                Canvas(Modifier.size(44.dp, 22.dp)) { batteryGlyph() }
            }

            CarIcon(Modifier.at(27, 455, 44, 40)) { chevron(false, Color(0xFF39445A)) }
            CarIcon(Modifier.at(408, 455, 44, 40)) { chevron(true, Color(0xFF39445A)) }
            CarIcon(Modifier.at(297, 418, 84, 84)) {
                ring(0.44f, 3f, Color(0xFF7C828C))
                arc(0.30f, 200f, 130f, 4f, Color(0xFF7C828C))
            }
            Text(
                "360", color = Color.White, fontSize = 16.sp, maxLines = 1, textAlign = TextAlign.Center,
                modifier = Modifier.at(297, 452, 84, 20),
            )
            Box(
                Modifier.at(188, 477, 104, 30).background(Home.green, RoundedCornerShape(15.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("READY", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                "TMAS", color = Color(0xFFEDEFF2), fontSize = 22.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.at(0, 648, Home.CAR, 28),
            )
        }
    }

    // ------------------------------------------------------------------ right widget column

    @Composable
    private fun WidgetColumn(now: Now, onMedia: (Int) -> Unit, modifier: Modifier) {
        Column(modifier) {
            ClockCard(now, Modifier.fillMaxWidth().height(Home.CARD_A.dp).pane("card-time"))
            MediaCard(onMedia, Modifier.fillMaxWidth().height(Home.CARD_B.dp).pane("card-media"))
            CalendarCard(now.month, Modifier.fillMaxWidth().height(Home.CARD_C.dp).pane("card-calendar"))
        }
    }

    /**
     * BaseTimeCard's real clock (tap opens the date/time settings) laid out like BaseWeatherCard.
     *
     * ponytail: the weather values arrive as the vendor's com.hcn.common.WeatherInfo Parcelable on
     * com.hcn.autoweather.action.weather.INFO_UPDATE; we do not ship that class, so city,
     * temperature, humidity, wind and condition stay "--" instead of inventing numbers.
     */
    @Composable
    private fun ClockCard(now: Now, modifier: Modifier) {
        Box(modifier.clickable { openTimeSettings() }) {
            Text(
                now.time, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, modifier = Modifier.at(37, 14, 200, 40),
            )
            Text("--", color = Home.fg, fontSize = 22.sp, maxLines = 1, modifier = Modifier.at(34, 74, 120, 26))
            Text("--", color = Home.fg, fontSize = 22.sp, maxLines = 1, modifier = Modifier.at(35, 123, 100, 26))
            Canvas(Modifier.at(90, 116, 36, 37)) { sunCloudGlyph() }

            Metric(28, Home.red) { thermoGlyph(it) }
            Metric(85, Color(0xFF3C81B0)) { dropGlyph(it) }
            Metric(135, Home.dim) { windGlyph(it) }
        }
    }

    @Composable
    private fun Metric(y: Int, tint: Color, draw: DrawScope.(Color) -> Unit) {
        Box(Modifier.at(298, y - 6, 90, 30)) {
            Canvas(Modifier.at(0, 0, 26, 26)) { draw(tint) }
            Text("--", color = Home.dim, fontSize = 20.sp, maxLines = 1, modifier = Modifier.at(41, 3, 49, 24))
        }
    }

    /**
     * BaseMediaCard's controls as the screenshot draws them: the title is the card's own "Music"
     * label, and the three buttons dispatch media keys through AudioManager like BaseMediaCard
     * does, so the vendor player reacts without us reading its session.
     */
    @Composable
    private fun MediaCard(onMedia: (Int) -> Unit, modifier: Modifier) {
        Box(modifier) {
            Text(
                "Music", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, modifier = Modifier.at(26, 20, 200, 28),
            )
            MediaButton(Modifier.at(46, 108, 29, 29), onMedia, KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                prevGlyph(Color.White)
            }
            MediaButton(Modifier.at(217, 104, 36, 44), onMedia, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                playGlyph(Color.White)
            }
            MediaButton(Modifier.at(387, 108, 29, 29), onMedia, KeyEvent.KEYCODE_MEDIA_NEXT) {
                nextGlyph(Color.White)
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

    /**
     * The month grid; today is the selected cell. Tapping the title goes to the calendar app,
     * like BaseTimeCard's date/week text.
     *
     * ponytail: the stock card also prints the lunar day under each solar day; that needs a lunar
     * calendar the JDK does not carry, so only the solar day is drawn.
     */
    @Composable
    private fun CalendarCard(month: MonthCard, modifier: Modifier) {
        Box(modifier) {
            CarIcon(Modifier.at(27, 18, 12, 26)) { chevron(false, Color(0xFF8D929D)) }
            CarIcon(Modifier.at(424, 18, 12, 26)) { chevron(true, Color(0xFF8D929D)) }
            Text(
                month.title, color = Color.White, fontSize = 30.sp, maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.at(0, 20, Home.COL, 36).clickable { openCalendar() },
            )

            Home.CAL_HEADER.forEachIndexed { index, label ->
                Text(
                    label, color = Home.dim, fontSize = 20.sp, maxLines = 1, textAlign = TextAlign.Center,
                    modifier = Modifier.at(18 + index * 61, 73, 61, 24),
                )
            }

            val todayIndex = month.cells.indexOf(month.today)
            if (todayIndex >= 0) {
                Box(
                    Modifier.at(18 + (todayIndex % 7) * 61, 103 + (todayIndex / 7) * 48, 52, 52)
                        .background(Color(0x332E7BD6), RoundedCornerShape(8.dp))
                        .border(1.dp, Home.pill, RoundedCornerShape(8.dp))
                )
            }

            month.cells.forEachIndexed { index, date ->
                if (date == null) return@forEachIndexed
                val cellX = 18 + (index % 7) * 61
                val cellY = 103 + (index / 7) * 48
                val today = index == todayIndex
                Text(
                    "${date.dayOfMonth}",
                    color = if (today) Color.White else Home.fg,
                    fontSize = 17.sp,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.at(cellX + 7, cellY + 9, 40, 22),
                )
            }
        }
    }

    private fun Modifier.at(x: Int, y: Int, w: Int, h: Int) =
        this.offset(x.dp, y.dp).size(w.dp, h.dp)

    // ------------------------------------------------------------------ behaviour

    private fun now(): Now {
        val at = LocalDateTime.now()
        val hour24 = android.text.format.DateFormat.is24HourFormat(this)
        val time = at.format(DateTimeFormatter.ofPattern(if (hour24) "HH:mm" else "hh:mm", Locale.US))
        val status = "${Home.VI_WEEKDAY[at.dayOfWeek.value - 1]}, ${at.dayOfMonth}/${at.monthValue}"
        return Now(time, status, monthCard(LocalDate.now()))
    }

    /** Sunday-first grid, like the screenshot's CN..T7 header. */
    private fun monthCard(day: LocalDate): MonthCard {
        val ym = YearMonth.from(day)
        val lead = ym.atDay(1).dayOfWeek.value % 7
        val cells = List(lead) { null } + (1..ym.lengthOfMonth()).map { ym.atDay(it) }
        return MonthCard("Tháng ${ym.monthValue}, ${ym.year}", cells, day)
    }

    private fun rail(item: Rail) {
        when (item) {
            Rail.SOUND -> openPackage("com.hcn.autoeq", "hiệu ứng âm thanh")
            Rail.SETTINGS -> try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e: ActivityNotFoundException) {
                toast("Không mở được cài đặt")
            }
            Rail.GRID -> apps = installedApps()
            Rail.MAP -> startNavigation()
            Rail.YOUTUBE -> openPackage("com.google.android.youtube", "YouTube")
            Rail.CHROME -> openPackage("com.android.chrome", "Chrome")
            Rail.RADIO -> openPackage("com.hcn.autoradio", "Radio")
            Rail.VOLUME_UP, Rail.VOLUME_DOWN -> Unit
        }
    }

    private fun volume(direction: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun mediaKey(code: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** Utils.startNavigation: prefer the Amap auto, then any map app. */
    private fun startNavigation() {
        for (pkg in listOf("com.autonavi.amapauto", "com.google.android.apps.maps")) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
            val info = packageManager.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo
            if (info != null) {
                launch(ComponentName(info.packageName, info.name))
                return
            }
        }
        toast("Không mở được ứng dụng bản đồ")
    }

    /** Utils.startTimeSetting: android.settings.DATE_SETTINGS. */
    private fun openTimeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            toast("Không mở được cài đặt ngày giờ")
        }
    }

    /** Utils.startCalendar: the calendar app, falling back to the date/time settings. */
    private fun openCalendar() {
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR))
        } catch (e: ActivityNotFoundException) {
            openTimeSettings()
        }
    }

    private fun openPackage(pkg: String, label: String) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val info = packageManager.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo
        if (info == null) {
            toast("Chưa cài $label")
            return
        }
        launch(ComponentName(info.packageName, info.name))
    }

    private fun launch(component: ComponentName) {
        try {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
            )
        } catch (e: ActivityNotFoundException) {
            toast("Không mở được ${component.packageName}")
        } catch (e: SecurityException) {
            toast("Không có quyền mở ${component.packageName}")
        }
    }

    /** Compose Preview of the rebuilt screen at the unit's own resolution. */
    @Preview(name = "ZA002 home 1600x720", widthDp = 1600, heightDp = 720, showBackground = true)
    @Composable
    private fun ScreenPreview() {
        Screen(
            now = Now("19:10", "Thứ 2, 7/12", monthCard(LocalDate.of(2026, 12, 7))),
            apps = emptyList(),
            onRail = {},
            onLaunch = {},
            onMedia = {},
            onVolume = {},
        )
    }

    private companion object {
        /** 4 columns x 4 rows: the screenshot's grid. */
        const val PER_PAGE = 16
    }
}

// ---------------------------------------------------------------------- drawing

/**
 * Every glyph on this screen is drawn, not shipped: the reference art belongs to the stock
 * launcher and this app has no drawables. Coordinates are fractions of the glyph box, so the same
 * code fits each measured size.
 */
private fun DrawScope.glyph(item: Rail, tint: Color) {
    val s = size.minDimension
    fun bar(x: Float, y: Float, w: Float, h: Float, c: Color = tint) =
        drawRoundRect(c, Offset(x * s, y * s), Size(w * s, h * s), CornerRadius(w * s / 2))

    when (item) {
        Rail.SOUND -> {
            bar(0.18f, 0.42f, 0.10f, 0.22f)
            bar(0.36f, 0.24f, 0.10f, 0.40f)
            bar(0.54f, 0.32f, 0.10f, 0.24f)
            bar(0.72f, 0.18f, 0.10f, 0.46f)
        }
        Rail.SETTINGS -> {
            ring(0.28f, s * 0.11f, tint)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                drawLine(
                    tint,
                    Offset(s / 2 + (Math.cos(a) * 0.34 * s).toFloat(), s / 2 + (Math.sin(a) * 0.34 * s).toFloat()),
                    Offset(s / 2 + (Math.cos(a) * 0.44 * s).toFloat(), s / 2 + (Math.sin(a) * 0.44 * s).toFloat()),
                    s * 0.10f,
                )
            }
        }
        Rail.GRID -> {
            bar(0.16f, 0.16f, 0.30f, 0.30f)
            bar(0.54f, 0.16f, 0.30f, 0.30f)
            bar(0.16f, 0.54f, 0.30f, 0.30f)
            bar(0.54f, 0.54f, 0.30f, 0.30f)
        }
        Rail.MAP -> {
            drawRoundRect(
                Color(0xFF2E6F52), Offset(0.10f * s, 0.14f * s), Size(0.80f * s, 0.72f * s),
                CornerRadius(0.10f * s),
            )
            drawPath(
                Path().apply {
                    moveTo(0.20f * s, 0.72f * s)
                    lineTo(0.42f * s, 0.34f * s)
                    lineTo(0.62f * s, 0.72f * s)
                    close()
                },
                Color(0xFF9FD3AE),
            )
            drawCircle(Color(0xFFF2C94C), 0.05f * s, Offset(0.68f * s, 0.30f * s))
        }
        Rail.YOUTUBE -> {
            drawRoundRect(
                Color(0xFFD93B2B), Offset(0.06f * s, 0.24f * s), Size(0.88f * s, 0.52f * s),
                CornerRadius(0.16f * s),
            )
            drawPath(
                Path().apply {
                    moveTo(0.42f * s, 0.38f * s)
                    lineTo(0.64f * s, 0.50f * s)
                    lineTo(0.42f * s, 0.62f * s)
                    close()
                },
                Color.White,
            )
        }
        Rail.CHROME -> {
            // Chrome's three wedges plus the blue hub; the arcs are the logo's own colours.
            val wedges = listOf(Color(0xFFE04A3F), Color(0xFFF2C94C), Color(0xFF3FA84E))
            val r = 0.40f * s
            wedges.forEachIndexed { i, color ->
                drawArc(
                    color, -90f + i * 120f, 120f, false,
                    topLeft = Offset(s / 2 - r, s / 2 - r), size = Size(r * 2, r * 2),
                    style = Stroke(s * 0.20f),
                )
            }
            drawCircle(Color(0xFF2F6FD0), 0.17f * s, Offset(s / 2, s / 2))
        }
        Rail.RADIO -> {
            ring(0.34f, s * 0.10f, tint)
            drawCircle(tint, 0.10f * s, Offset(s / 2, s / 2))
            drawLine(tint, Offset(0.18f * s, 0.82f * s), Offset(0.82f * s, 0.18f * s), s * 0.08f)
        }
        Rail.VOLUME_UP, Rail.VOLUME_DOWN -> {
            drawPath(
                Path().apply {
                    moveTo(0.16f * s, 0.36f * s)
                    lineTo(0.34f * s, 0.36f * s)
                    lineTo(0.54f * s, 0.16f * s)
                    lineTo(0.54f * s, 0.84f * s)
                    lineTo(0.34f * s, 0.64f * s)
                    lineTo(0.16f * s, 0.64f * s)
                    close()
                },
                tint,
            )
            drawLine(tint, Offset(0.64f * s, 0.5f * s), Offset(0.86f * s, 0.5f * s), s * 0.10f)
            if (item == Rail.VOLUME_UP) {
                drawLine(tint, Offset(0.75f * s, 0.39f * s), Offset(0.75f * s, 0.61f * s), s * 0.10f)
            }
        }
    }
}

private fun DrawScope.ring(radius: Float, stroke: Float, color: Color) =
    drawCircle(
        color, radius * size.minDimension,
        Offset(size.width / 2, size.height / 2), style = Stroke(stroke),
    )

private fun DrawScope.arc(radius: Float, start: Float, sweep: Float, stroke: Float, color: Color) {
    val r = radius * size.minDimension
    drawArc(
        color, start, sweep, false,
        topLeft = Offset(size.width / 2 - r, size.height / 2 - r), size = Size(r * 2, r * 2),
        style = Stroke(stroke),
    )
}

private fun DrawScope.chevron(right: Boolean, color: Color) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        if (right) {
            moveTo(w * 0.30f, h * 0.15f); lineTo(w * 0.72f, h * 0.5f); lineTo(w * 0.30f, h * 0.85f)
        } else {
            moveTo(w * 0.70f, h * 0.15f); lineTo(w * 0.28f, h * 0.5f); lineTo(w * 0.70f, h * 0.85f)
        }
    }
    drawPath(path, color, style = Stroke(w * 0.18f))
}

private fun DrawScope.signalGlyph(color: Color) {
    val w = size.width
    val h = size.height
    for (i in 0 until 4) {
        val bw = w * 0.16f
        val bh = h * (0.35f + i * 0.22f)
        drawRoundRect(
            if (i < 2) color else color.copy(alpha = 0.35f),
            Offset(i * w * 0.27f, h - bh), Size(bw, bh), CornerRadius(bw / 2),
        )
    }
}

private fun DrawScope.wifiGlyph(color: Color) {
    val r = size.width * 0.46f
    for (i in 0 until 3) {
        val k = 1f - i * 0.28f
        drawArc(
            color, 200f, 140f, false,
            topLeft = Offset(size.width / 2 - r * k, size.height - r * 1.6f * k),
            size = Size(r * 2 * k, r * 2 * k),
            style = Stroke(size.minDimension * 0.10f),
        )
    }
    drawCircle(color, size.minDimension * 0.08f, Offset(size.width / 2, size.height * 0.88f))
}

private fun DrawScope.parkingGlyph(color: Color) {
    ring(0.46f, size.minDimension * 0.09f, color)
    drawRoundRect(
        color, Offset(size.width * 0.40f, size.height * 0.26f),
        Size(size.width * 0.10f, size.height * 0.48f), CornerRadius(2f),
    )
    arc(0.20f, 250f, 220f, size.minDimension * 0.09f, color)
    drawRoundRect(
        color, Offset(size.width * 0.44f, size.height * 0.26f),
        Size(size.width * 0.20f, size.height * 0.10f), CornerRadius(2f),
    )
    drawRoundRect(
        color, Offset(size.width * 0.44f, size.height * 0.45f),
        Size(size.width * 0.20f, size.height * 0.10f), CornerRadius(2f),
    )
}

private fun DrawScope.doorGlyph(color: Color) {
    drawRoundRect(
        color, Offset(size.width * 0.14f, size.height * 0.30f),
        Size(size.width * 0.72f, size.height * 0.42f), CornerRadius(4f),
    )
    drawRoundRect(
        Home.navy, Offset(size.width * 0.22f, size.height * 0.36f),
        Size(size.width * 0.22f, size.height * 0.16f), CornerRadius(2f),
    )
    drawRoundRect(
        Home.navy, Offset(size.width * 0.52f, size.height * 0.36f),
        Size(size.width * 0.22f, size.height * 0.16f), CornerRadius(2f),
    )
    drawLine(
        color, Offset(size.width * 0.14f, size.height * 0.34f),
        Offset(size.width * 0.02f, size.height * 0.14f), size.minDimension * 0.09f,
    )
}

private fun DrawScope.seatbeltGlyph(color: Color) {
    drawCircle(color, size.minDimension * 0.14f, Offset(size.width * 0.50f, size.height * 0.20f))
    drawRoundRect(
        color, Offset(size.width * 0.34f, size.height * 0.38f),
        Size(size.width * 0.34f, size.height * 0.42f), CornerRadius(6f),
    )
    drawLine(
        color, Offset(size.width * 0.34f, size.height * 0.40f),
        Offset(size.width * 0.72f, size.height * 0.82f), size.minDimension * 0.10f,
    )
}

private fun DrawScope.fanGlyph(color: Color) {
    val cx = size.width * 0.44f
    val cy = size.height * 0.5f
    val s = size.minDimension
    drawCircle(color, s * 0.10f, Offset(cx, cy))
    for (i in 0 until 3) {
        val a = Math.toRadians(-90.0 + i * 120.0)
        drawCircle(
            color, s * 0.13f,
            Offset(cx + (Math.cos(a) * 0.24 * s).toFloat(), cy + (Math.sin(a) * 0.24 * s).toFloat()),
        )
    }
}

private fun DrawScope.snowGlyph(color: Color) {
    val cx = size.width / 2
    val cy = size.height / 2
    val r = size.minDimension * 0.40f
    drawCircle(color, size.minDimension * 0.46f, Offset(cx, cy), style = Stroke(size.minDimension * 0.06f))
    for (i in 0 until 3) {
        val a = Math.toRadians(i * 60.0)
        drawLine(
            color,
            Offset(cx - (Math.cos(a) * r).toFloat(), cy - (Math.sin(a) * r).toFloat()),
            Offset(cx + (Math.cos(a) * r).toFloat(), cy + (Math.sin(a) * r).toFloat()),
            size.minDimension * 0.08f,
        )
    }
}

private fun DrawScope.batteryGlyph() {
    drawRoundRect(
        Color(0xFFB9BEC6), Offset(0f, size.height * 0.10f), Size(size.width * 0.88f, size.height * 0.80f),
        CornerRadius(3f), style = Stroke(size.height * 0.08f),
    )
    drawRoundRect(
        Home.green, Offset(size.width * 0.05f, size.height * 0.20f), Size(size.width * 0.60f, size.height * 0.60f),
        CornerRadius(2f),
    )
    drawRoundRect(
        Color(0xFFB9BEC6), Offset(size.width * 0.90f, size.height * 0.38f),
        Size(size.width * 0.10f, size.height * 0.24f), CornerRadius(2f),
    )
}

private fun DrawScope.thermoGlyph(color: Color) {
    drawRoundRect(
        color, Offset(size.width * 0.42f, size.height * 0.06f),
        Size(size.width * 0.16f, size.height * 0.62f), CornerRadius(6f),
    )
    drawCircle(color, size.minDimension * 0.17f, Offset(size.width * 0.50f, size.height * 0.80f))
}

private fun DrawScope.dropGlyph(color: Color) {
    drawCircle(color, size.minDimension * 0.26f, Offset(size.width * 0.5f, size.height * 0.66f))
    drawPath(
        Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.62f)
            lineTo(size.width * 0.50f, size.height * 0.10f)
            lineTo(size.width * 0.76f, size.height * 0.62f)
            close()
        },
        color,
    )
}

private fun DrawScope.windGlyph(color: Color) {
    for (i in 0 until 3) {
        val y = size.height * (0.28f + i * 0.22f)
        val x = size.width * (0.50f + i * 0.10f)
        drawLine(
            color, Offset(size.width * 0.10f, y), Offset(x + size.width * 0.12f, y), size.height * 0.10f,
        )
        drawArc(
            color, 270f, 180f, false,
            topLeft = Offset(x, y - size.height * 0.14f),
            size = Size(size.height * 0.28f, size.height * 0.28f),
            style = Stroke(size.height * 0.10f),
        )
    }
}

private fun DrawScope.sunCloudGlyph() {
    drawCircle(Color(0xFFF2C94C), size.minDimension * 0.26f, Offset(size.width * 0.34f, size.height * 0.34f))
    drawRoundRect(
        Color(0xFFD8DCE3), Offset(size.width * 0.18f, size.height * 0.52f),
        Size(size.width * 0.72f, size.height * 0.34f), CornerRadius(size.height * 0.17f),
    )
}

private fun DrawScope.prevGlyph(color: Color) {
    drawRoundRect(
        color, Offset(0f, size.height * 0.10f), Size(size.width * 0.12f, size.height * 0.80f), CornerRadius(2f),
    )
    drawPath(
        Path().apply {
            moveTo(size.width * 0.92f, size.height * 0.10f)
            lineTo(size.width * 0.20f, size.height * 0.50f)
            lineTo(size.width * 0.92f, size.height * 0.90f)
            close()
        },
        color,
    )
}

private fun DrawScope.playGlyph(color: Color) {
    drawPath(
        Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.08f)
            lineTo(size.width * 0.86f, size.height * 0.50f)
            lineTo(size.width * 0.24f, size.height * 0.92f)
            close()
        },
        color,
    )
}

private fun DrawScope.nextGlyph(color: Color) {
    drawRoundRect(
        color, Offset(size.width * 0.88f, size.height * 0.10f),
        Size(size.width * 0.12f, size.height * 0.80f), CornerRadius(2f),
    )
    drawPath(
        Path().apply {
            moveTo(size.width * 0.08f, size.height * 0.10f)
            lineTo(size.width * 0.80f, size.height * 0.50f)
            lineTo(size.width * 0.08f, size.height * 0.90f)
            close()
        },
        color,
    )
}

/**
 * The car pane art: hills, the road and the car seen from behind, in the screenshot's blues.
 * Absolute pixels are safe here because the panel is fixed at density 160, so 1 px = 1 dp.
 */
private fun DrawScope.carScene() {
    val road = Color(0xFF122A4C)
    val hill = Color(0xFF16325C)
    val line = Color(0xFF2E6FA8)

    drawPath(
        Path().apply {
            moveTo(0f, 300f); lineTo(150f, 312f); lineTo(240f, 352f); lineTo(0f, 372f); close()
        },
        hill,
    )
    drawPath(
        Path().apply {
            moveTo(480f, 296f); lineTo(330f, 322f); lineTo(250f, 356f); lineTo(480f, 380f); close()
        },
        hill.copy(alpha = 0.7f),
    )
    drawPath(
        Path().apply {
            moveTo(150f, 720f); lineTo(196f, 470f); lineTo(284f, 470f); lineTo(330f, 720f); close()
        },
        road,
    )
    drawLine(line, Offset(196f, 470f), Offset(150f, 720f), 3f)
    drawLine(line, Offset(284f, 470f), Offset(330f, 720f), 3f)

    // Rear view: shadow, wheels, body, rear window, tail lights, bumper.
    drawOval(Color(0x88000000), Offset(132f, 655f), Size(216f, 26f))
    drawRoundRect(Color(0xFF2B2F36), Offset(158f, 636f), Size(56f, 28f), CornerRadius(10f))
    drawRoundRect(Color(0xFF2B2F36), Offset(266f, 636f), Size(56f, 28f), CornerRadius(10f))
    drawRoundRect(Color(0xFF7D838C), Offset(190f, 512f), Size(100f, 70f), CornerRadius(14f))
    drawRoundRect(Color(0xFF2B3A4E), Offset(200f, 522f), Size(80f, 44f), CornerRadius(8f))
    drawRoundRect(Color(0xFF9CA2AA), Offset(152f, 552f), Size(176f, 106f), CornerRadius(22f))
    drawRoundRect(Color(0xFFC0282F), Offset(160f, 586f), Size(44f, 16f), CornerRadius(6f))
    drawRoundRect(Color(0xFFC0282F), Offset(276f, 586f), Size(44f, 16f), CornerRadius(6f))
    drawRoundRect(Color(0xFF6E747C), Offset(168f, 618f), Size(144f, 22f), CornerRadius(8f))
}

/** Any drawn glyph in its own box; a plain Box+Canvas without touch handling. */
@Composable
private fun CarIcon(modifier: Modifier, draw: DrawScope.() -> Unit) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { draw() }
    }
}

// ---------------------------------------------------------------------- data

/** Every launchable activity except our own, sorted the way a Vietnamese user expects. */
private fun Context.installedApps(): List<AppEntry> {
    val pm = packageManager
    val collator = java.text.Collator.getInstance(Locale("vi", "VN"))
        .apply { strength = java.text.Collator.PRIMARY }
    return pm.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
    ).asSequence()
        .filter { it.activityInfo.packageName != packageName }
        .map {
            val info = it.activityInfo
            AppEntry(
                ComponentName(info.packageName, info.name),
                it.loadLabel(pm).toString().ifBlank { info.packageName },
                it.loadIcon(pm),
            )
        }
        .sortedWith(compareBy(collator) { it.label })
        .toList()
}
