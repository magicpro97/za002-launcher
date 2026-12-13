package com.magicpro97.za002launcher

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.ScreenCaptureService
import com.magicpro97.za002launcher.detect.launcherWindowLine
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.magicpro97.za002launcher.detect.BLOB_FAR_SCALE
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.Frame
import com.magicpro97.za002launcher.detect.LANE_TOP_TAPER
import com.magicpro97.za002launcher.detect.LaneLevel
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.MIN_BLOB_PX
import com.magicpro97.za002launcher.detect.MapBlob
import com.magicpro97.za002launcher.detect.MapPanel
import com.magicpro97.za002launcher.detect.ObjectClass
import com.magicpro97.za002launcher.detect.OverlayRenderer
import com.magicpro97.za002launcher.detect.WarnLevel
import com.magicpro97.za002launcher.detect.legalSafeM
import com.magicpro97.za002launcher.detect.mapBlob
import com.magicpro97.za002launcher.detect.mapLane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * One grid tile: a package, the component that launches it (null when it is only pinned, not
 * installed) and its icon when we have one.
 */
private class AppEntry(
    val packageName: String,
    val label: String,
    val component: ComponentName?,
    val icon: Drawable?,
)

/** The last Open-Meteo reading, already formatted the way the weather card prints it. */
private class Weather(
    val city: String,
    val sky: String,
    val temp: String,
    val humidity: String,
    val wind: String,
    /** Age of a cached reading ("15 phút trước"); null on a reading fetched now. */
    val note: String? = null,
)

/**
 * What one fetch left the card with: the reading, a cache age, and whether the ROM denies this uid
 * a socket at all. `offline` is the only case where the card says so instead of just keeping cache.
 */
private class WeatherFetch(
    val weather: Weather?,
    val offline: Boolean = false,
    val restart: Boolean = false,
)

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
internal object Home {
    const val RAIL = 96
    const val GRID = 464
    const val CAR = 480
    const val COL = 464

    /** The full panel height; the pane runs edge to edge, y = 0..[H]. */
    const val H = 720

    /** Panel width. Right of the car pane sits the widget column, which one app can take whole. */
    const val W = 1600

    /** Status strip above the light app card, inside the grid pane. */
    const val STATUS = 60
    const val CARD_INSET = 4
    const val CARD_W = 456

    const val ICON = 65
    const val CELL_W = 109
    const val CELL_H = 156

    /** The app list is pages of 4 x 4 cells: 4*109 + 14 left inset = 450 < 456 card width, and
     *  34 top + 4*156 = 658 < 660 card height, so no page cuts an icon or a label. */
    const val COLS = 4
    const val PAGE_TOP = 34

    /** Widget cards down the right column: time+weather, media, calendar. */
    const val CARD_A = 179
    const val CARD_B = 179
    const val CARD_C = 360

    /** The drawn card column: the three cards stacked, which is 2 px short of [H] by design. */
    const val COLUMN_H = CARD_A + CARD_B + CARD_C

    /** Rail icon centres, measured from the screenshot. */
    val LEFT_RAIL_Y = intArrayOf(76, 182, 297, 411, 526, 641)
    val RIGHT_RAIL_Y = intArrayOf(126, 285)

    val navy = Color(0xFF19233A)
    val seam = Color(0xFF101D2F)

    val fg = Color(0xFFE6E8EC)
    val dim = Color(0xFF9AA1AF)
    val green = Color(0xFF23B351)

    /** Telltales and the thermometer on [navy]: 3.9:1, AA for graphics (0xC0282F was 2.7:1). */
    val red = Color(0xFFE04A4F)
    val blue = Color(0xFF2A6D9C)
    val pill = Color(0xFF3E4759)

    /** Glyph-only tints, on [navy]: snowflake, calendar chevron, humidity drop, battery outline. */
    val snow = Color(0xFFD6D8DC)
    val chevron = Color(0xFF8D929D)
    val humidity = Color(0xFF3C81B0)
    val battery = Color(0xFFB9BEC6)

    /** The plate under the car, 22sp bold on [navy]. */
    val plateText = Color(0xFFEDEFF2)

    val VI_WEEKDAY = listOf("Thứ 2", "Thứ 3", "Thứ 4", "Thứ 5", "Thứ 6", "Thứ 7", "Chủ nhật")
    val CAL_HEADER = listOf("CN", "T2", "T3", "T4", "T5", "T6", "T7")
}

/**
 * The launcher's palette for the active theme: the pane surface and the app-list card that sits on
 * it, from one source so the list cannot drift from the rest of the launcher the way the old ivicar
 * launcher did by following the system theme by itself.
 *
 * Which theme is active comes from the platform's `launcher_night` resource qualifier
 * (values / values-night), not from MaterialTheme and not by reading Configuration.uiMode.
 */
internal class LauncherPalette(
    /** The launcher surface behind the rails, the car pane and the widget cards. */
    val background: Color,
    /** The app-list card that sits on [background]. */
    val appCard: Color,
    /** Text and glyphs drawn on [background] (speed, clock, plate). */
    val ink: Color,
    /** Secondary text on [background] (labels, units, hints). */
    val inkDim: Color,
    /** The live accent: gear letter, selected chip, A/C on. AA on [background]. */
    val green: Color,
    /** Chip and bubble fills on [background]; [ink] reads on this. */
    val panel: Color,
    /** Glyph ink on [background]: snowflake, calendar chevrons, battery outline, cloud. */
    val glyph: Color,
    /** The weather sun disc, 3:1 on [background]. Dark amber by day, the old yellow by night. */
    val sun: Color,
) {
    /** Ink for the app card, picked by its luminance instead of guessed per theme. */
    val onCard: Color = inkOn(appCard)

    /** Ink for a fixed accent fill (the blue climate pill), which both themes keep. */
    val onAccent: Color = Color.White
}

internal fun launcherPalette(night: Boolean): LauncherPalette = if (night) NIGHT else DAY

/**
 * Light: a real light surface with dark ink, not the navy chrome with one white card on top. Every
 * chrome colour is a field here, so nothing is left white-on-white by a hardcoded literal.
 */
private val DAY = LauncherPalette(
    background = Color(0xFFEDF1F7),
    appCard = Color.White,
    ink = inkOn(Color(0xFFEDF1F7)),
    inkDim = Color(0xFF4A5568),
    green = Color(0xFF11702F),
    panel = Color(0xFFD9E1EC),
    glyph = Color(0xFF4A5568),
    sun = Color(0xFFB45309),
)

/** Dark: the previous navy chrome, unchanged. */
private val NIGHT = LauncherPalette(
    background = Home.navy,
    appCard = Home.navy,
    ink = Home.fg,
    inkDim = Home.dim,
    green = Home.green,
    panel = Home.pill,
    glyph = Home.snow,
    sun = Color(0xFFF2C94C),
)

/**
 * Home screen for the TMAS ZA002 unit (1600x720, density 160), Compose only.
 *
 * Geometry comes from the owner's own screenshot of the running unit, behaviour from the stock
 * car cards in assets/carhome/CAR_HOME_V5.jar (BaseCarStatusCard, BaseWeatherCard, BaseTimeCard,
 * BaseMediaCard, BaseDockCard). The sa205 theme layouts are NOT a source here: they do not
 * describe this screen.
 */
class MainActivity : AppCompatActivity() {

    private var tiles by mutableStateOf<List<AppEntry>>(emptyList())

    /** Which optional widget cards are on; persisted so a reboot keeps the owner's choice. */
    private var showMedia by mutableStateOf(true)
    private var showCalendar by mutableStateOf(true)

    /** The centre pane's own choices: car model, paint, plate text and the 360 bubble. All persisted. */
    private var carModelId by mutableStateOf(CAR_MODELS.first().id)
    private var importedModels by mutableStateOf<List<ImportedModel>>(emptyList())
    private var carColorId by mutableStateOf(CarColor.YELLOW.id)
    private var plate by mutableStateOf(DEFAULT_PLATE)
    private var showBubble by mutableStateOf(true)
    private var bubbleX by mutableStateOf(1538f)
    private var bubbleY by mutableStateOf(10f)

    /** The tile whose app is running inside the grid pane, null when the grid itself is shown. */

    /** The freeform hint is said once per launch of the launcher, not on every tap. */
    private var warnedFreeform = false

    /** True while another window (the column app) has focus, so the widgets step aside. */
    private var columnTaken by mutableStateOf(false)

    /** True while a pane this launcher started is still up; the home sends `stop` when it is not. */
    private var paneUp = false

    /** Screen-px rect of the freeform window the pane opened in; null until one is launched. */
    private var paneRect: Rect? = null

    private val carSignals by lazy { CarSignals(this, appLog::writeProbe) }

    /** The platform's theme qualifier, resolved once per activity: light is a real light surface. */
    private val palette by lazy { launcherPalette(resources.getBoolean(R.bool.launcher_night)) }

    /** MediaProjection is owned by the detect test screen; this activity only restarts a granted one. */
    private var capIdleLogged = false

    /** The one probe log: day chunks under files/logs, mirrored line by line to Downloads. */
    private val appLog by lazy { AppLog.shared(this) }

    /** Records every Settings change, property and AutoCan frame the launcher can see. */
    private val carProbe by lazy { CarProbe(this, appLog, carSignals) }
    private val media by lazy { MediaWatcher(this) }
    private val address by lazy { AddressProvider(this) { toast(it) } }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            tiles = homeTiles()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyStatusBar()
        // One pooled client, built with this app's cache dir, before the probe makes its first call.
        Http.install(this)

        tiles = homeTiles()
        showMedia = widgetShown(KEY_SHOW_MEDIA)
        showCalendar = widgetShown(KEY_SHOW_CALENDAR)
        loadCarPrefs()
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

        carSignals.start()
        carProbe.start()
        appLog.writeProbe(
            paneFeatureLine(
                packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT),
                packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS),
            ),
        )
        logPipCapability(this)

        setContent {
            // The weather card needs a fix. Android 12 ignores a FINE request that does not also ask
            // for COARSE, so both go in one request; the dialog is asked for once, here.
            val askFix = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
            val now by produceState(now(), this) {
                while (true) {
                    value = this@MainActivity.now()
                    delay(1000)
                }
            }
            // The card keeps the last good reading; a failed fetch leaves it alone and logs why.
            // Keyed on the permission so granting location re-runs the first fetch.
            val coarse = hasCoarseLocation()
            val weather by produceState(cachedWeather(), coarse) {
                if (!coarse) askFix.launch(LOCATION_PERMISSIONS)
                while (true) {
                    val out = withContext(Dispatchers.IO) { fetchWeather(appLog::writeProbe) }
                    value = out.weather ?: when {
                        out.restart -> RESTART_CARD
                        out.offline -> OFFLINE_CARD
                        else -> value
                    }
                    // A ROM that denies this uid a socket is not retried as if it were a network
                    // blip: the card says offline and the next try is a full refresh away.
                    delay(
                        when {
                            out.restart -> REFRESH_MS
                            out.offline -> REFRESH_MS
                            out.weather == null -> RETRY_MS
                            else -> REFRESH_MS
                        },
                    )
                }
            }
            val climate by carSignals.climate.collectAsState()
            val battery by carSignals.battery.collectAsState()
            val canSpeed by carSignals.canSpeed.collectAsState()
            val gear by carSignals.gear.collectAsState()
            // The selected model is either an imported image or the built-in render; the pane draws
            // whichever it resolves to and both speed tiles read one resolved number.
            val selectedImported = importedModels.firstOrNull { it.id == carModelId }
            val baseModel = carModel(carModelId)
            val carPaint = carColor(carColorId)
            val mediaNow by media.now.collectAsState()
            val addressText by address.address.collectAsState()
            val speedLimit by address.speedLimit.collectAsState()
            // ponytail: stand-in signals for the emulator screenshot build (-PfakeSignals=true); the
            // release APK is compiled with FAKE_SIGNALS=false and reads the CAN bus instead.
            val fake = BuildConfig.FAKE_SIGNALS
            Screen(
                now = now,
                weather = weather,
                tiles = tiles,
                climate = if (fake) FakeSignals.climate else climate,
                battery = if (fake) FakeSignals.battery else battery,
                canSpeed = if (fake) FakeSignals.speed else canSpeed,
                gear = if (fake) FakeSignals.gear else gear,
                carModel = baseModel,
                carColor = carPaint,
                modelPhoto = if (selectedImported == null) baseModel.photo?.let { carDrawable(carPaint) } else null,
                importedModel = selectedImported,
                importedFile = selectedImported?.let { importedFile(modelsDir(), it) },
                selectedModelId = carModelId,
                importedModels = importedModels,
                mediaNow = mediaNow,
                address = if (fake) FakeSignals.address else addressText,
                speedLimit = if (fake) FakeSignals.speedLimit else speedLimit,
                signs = if (fake) FakeSignals.signs else emptyList(),
                plate = plate,
                showBubble = showBubble,
                bubbleX = bubbleX,
                bubbleY = bubbleY,
                showMedia = showMedia,
                showCalendar = showCalendar,
                columnTaken = columnTaken,
                onRail = ::rail,
                onTile = ::openTile,
                onMedia = ::mediaKey,
                onVolume = ::volume,
                onGrantMedia = ::openNotificationSettings,
                onToggleMedia = ::toggleMedia,
                onToggleCalendar = ::toggleCalendar,
                onModel = ::selectModel,
                onColor = ::selectColor,
                onPlate = ::savePlate,
                onToggleBubble = ::toggleBubble,
                onBubbleMove = ::moveBubble,
                onOpen360 = ::open360,
                onImportModel = ::importModel,
                onDeleteModel = ::deleteImportedModel,
            )
        }
        // Fresh start (boot or cold start) reopens the remembered right-hand windows; a config change
        // supplies a saved state and leaves the windows that are already up alone.
        if (savedInstanceState == null) window.decorView.post { restoreWindows() }
    }

    override fun onDestroy() {
        carProbe.stop()
        carSignals.stop()
        unregisterReceiver(packageReceiver)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        applyStatusBar()
        // The home is in front with no pane up: tell the vendor window service freeform is over,
        // and take back the pane rect the detector masks to (there is no real app window on screen).
        if (!paneUp) {
            vendorFreeform("stop")
            LauncherWindow.appPane = null
            appLog.writeProbe(launcherWindowLine("resume-home", null))
        }
        // The detector must never read this window's own drawing: its centre pane is a still VF3,
        // and the model reported that drawing as "Xe 4 bánh ~5 m" on every frame. It reads the app
        // pane's pixels instead, with everything else masked; no pane, no frame.
        LauncherWindow.visible = true
        appLog.writeProbe(launcherWindowLine("foreground", LauncherWindow.appPane))
        // Detection is opt-in: the test screen's Start sets the pref, its Stop clears it. Resuming
        // the launcher never asks for projection and never opens an overlay by itself; it only
        // re-attaches a session the owner already granted in this process.
        when {
            !DetectGate.enabled(this) -> Unit
            DetectGate.consent == null -> if (!capIdleLogged) {
                capIdleLogged = true
                appLog.writeProbe("cap idle reason=no-consent enabled=true")
            }
            !DetectGate.live -> startCapture("resume")
        }
    }

    // The media grant is asked for on the system screen; re-check on return, and never hold the
    // location listener or the session callbacks while the home is not visible.
    override fun onStart() {
        super.onStart()
        media.start()
        address.start()
    }

    /**
     * The launcher leaves the window: capture stays alive on purpose. The 360 view that replaces it
     * is the only thing worth detecting, and stopping here is why the car never saw a detection.
     */
    override fun onPause() {
        LauncherWindow.visible = false
        appLog.writeProbe(launcherWindowLine("hidden", LauncherWindow.appPane))
        super.onPause()
    }

    override fun onStop() {
        media.stop()
        address.stop()
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyStatusBar()
    }

    /**
     * A swipe-down shows the bar for a moment; the next focus gain pins it hidden again.
     *
     * Focus is also how the pane knows an app is covering the widget column: the freeform window
     * takes focus, the launcher loses it, and the widgets step aside until the window closes.
     * ponytail: focus, not the real window stack - a dialog above the launcher hides them too, which
     * is harmless because nothing is visible behind it either.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        columnTaken = !hasFocus
        // Focus back on the home means the pane closed; a later resume then says `stop`, and the
        // detector goes back to skipping this window instead of masking a pane that is gone.
        if (hasFocus) {
            paneUp = false
            LauncherWindow.appPane = null
            appLog.writeProbe(launcherWindowLine("focus-home", null))
        } else if (paneUp) {
            // Our freeform window took focus: it is the only real content under the capture.
            paneRect?.let {
                LauncherWindow.appPane = Rect(it)
                appLog.writeProbe(launcherWindowLine("pane", LauncherWindow.appPane))
            }
        }
        if (hasFocus) applyStatusBar()
    }

    /**
     * The status bar is never part of this screen: hidden, white icons, transient on a swipe-up.
     *
     * The window is edge-to-edge and the launcher paints its own navy behind the whole panel, so
     * the bar's own background *is* the launcher's dark surface - nothing is drawn on the window
     * itself (no deprecated `statusBarColor`, no scrim fighting the navy). Re-applied on resume,
     * configuration change and focus gain because the system re-shows the bar when another window
     * or a layout pass asks it to.
     *
     * ponytail: the home is a fixed 720dp board measured off the unit, so no inset padding is
     * applied - padding would shift every pane and clip the plate off the bottom. Content is only
     * under the bar during the swipe-down transient, which re-hides itself.
     */
    private fun applyStatusBar() {
        // Edge-to-edge for real: the board is 1600x720 and must start at y=0, not under a bar the
        // system keeps reserved (API 36 marks the insets FORCE_CONSUMING, so a fitted window would be
        // inset and the board cropped at the bottom).
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            // Light icons: the launcher's background is dark.
            isAppearanceLightStatusBars = false
            // Same navigation bar handling as before: hidden, swipe shows it transiently.
            isAppearanceLightNavigationBars = false
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        // A freeform app in the column is another window and shows the bars again on its own; the
        // global policy covers the Android 12 unit for that case. ponytail: measured no-op on the
        // API 36 emulator (insets still visible=true) - SystemUI there only honours the controller,
        // and a foreign window's insets cannot be hidden from here.
        runCatching {
            if (Settings.Global.getString(contentResolver, POLICY_CONTROL) != IMMERSIVE_ALL) {
                Settings.Global.putString(contentResolver, POLICY_CONTROL, IMMERSIVE_ALL)
            }
        }
        // The platform would otherwise paint its own scrim behind the transparent bar.
        window.isStatusBarContrastEnforced = false
    }

    // ------------------------------------------------------------------ the five panes

    @Composable
    private fun Screen(
        now: Now,
        weather: Weather?,
        tiles: List<AppEntry>,
        climate: ClimateState,
        battery: Int?,
        canSpeed: Int?,
        gear: String?,
        mediaNow: NowPlaying,
        address: String?,
        speedLimit: Int?,
        signs: List<CarSign>,
        carModel: CarModel,
        carColor: CarColor,
        modelPhoto: Int?,
        importedModel: ImportedModel?,
        importedFile: File?,
        selectedModelId: String,
        importedModels: List<ImportedModel>,
        plate: String,
        showBubble: Boolean,
        bubbleX: Float,
        bubbleY: Float,
        showMedia: Boolean,
        showCalendar: Boolean,
        columnTaken: Boolean,
        onRail: (Rail) -> Unit,
        onTile: (AppEntry) -> Unit,
        onMedia: (Int) -> Unit,
        onVolume: (Int) -> Unit,
        onGrantMedia: () -> Unit,
        onToggleMedia: () -> Unit,
        onToggleCalendar: () -> Unit,
        onModel: (String) -> Unit,
        onColor: (String) -> Unit,
        onPlate: (String) -> Unit,
        onToggleBubble: () -> Unit,
        onBubbleMove: (Float, Float) -> Unit,
        onOpen360: () -> Unit,
        onImportModel: (Uri) -> Unit,
        onDeleteModel: (ImportedModel) -> Unit,
    ) {
        var editingPlate by remember { mutableStateOf(false) }
        // Palette is the activity's own field: resolved once from the `launcher_night` qualifier, so
        // neither the card nor the chrome reads MaterialTheme or Configuration.uiMode directly.
        Box(Modifier.fillMaxSize().background(palette.background)) {
            Row(Modifier.fillMaxSize()) {
                LeftRail(onRail, Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-left"))
                GridPane(
                    now, weather, tiles, onTile, palette,
                    Modifier.width(Home.GRID.dp).fillMaxHeight().pane("grid"),
                )
                CarStatus(
                    climate,
                    battery,
                    canSpeed,
                    gear,
                    address,
                    speedLimit,
                    signs,
                    carModel,
                    carColor,
                    modelPhoto,
                    importedModel,
                    importedFile,
                    selectedModelId,
                    importedModels,
                    plate,
                    showBubble,
                    onModel = onModel,
                    onColor = onColor,
                    onEditPlate = { editingPlate = true },
                    onToggleBubble = onToggleBubble,
                    onImportModel = onImportModel,
                    onDeleteModel = onDeleteModel,
                    modifier = Modifier.width(Home.CAR.dp).fillMaxHeight().pane("car-status"),
                )
                if (columnTaken) {
                    // The column app owns that space; an empty box keeps the rail where it was.
                    Spacer(Modifier.width(Home.COL.dp).fillMaxHeight().pane("widgets"))
                } else {
                    WidgetColumn(
                        now, weather, mediaNow, onMedia, onGrantMedia, showMedia, showCalendar,
                        onToggleMedia, onToggleCalendar,
                        Modifier.width(Home.COL.dp).fillMaxHeight().pane("widgets"),
                    )
                }
                RightRail(onRail, onVolume, Modifier.width(Home.RAIL.dp).fillMaxHeight().pane("rail-right"))
            }
            // The screenshot separates the panes with a single dark pixel, over the navy.
            Seam(95, 0, 1, 720)
            Seam(559, 0, 1, 720)
            Seam(1039, 0, 1, 720)
            Seam(1503, 0, 1, 720)
            // Widget card seams: clock|next while anything sits under it, media|calendar only when
            // both are drawn. A hidden card leaves no seam and no gap.
            if (!columnTaken && (showMedia || showCalendar)) Seam(1040, 179, 464, 1)
            if (!columnTaken && showMedia && showCalendar) Seam(1040, 359, 464, 1)
            // Under the status band, so the strip has a band of its own above the pane content.
            Seam(96, 59, 464, 1)

            // The 360 bubble floats over the whole panel and is draggable anywhere; it is drawn in
            // this Compose tree (no WindowManager overlay), so it only shows while the launcher is up.
            if (showBubble) {
                Car360Bubble(x = bubbleX, y = bubbleY, onMove = onBubbleMove, onTap = onOpen360)
            }
            if (editingPlate) {
                PlateDialog(
                    initial = plate,
                    onDismiss = { editingPlate = false },
                    onConfirm = { text -> onPlate(text); editingPlate = false },
                )
            }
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
        val tint = if (active) palette.ink else palette.inkDim
        Box(modifier.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) { glyph(item, tint) }
        }
    }

    // ------------------------------------------------------------------ app grid pane

    @Composable
    private fun GridPane(
        now: Now,
        weather: Weather?,
        tiles: List<AppEntry>,
        onTile: (AppEntry) -> Unit,
        palette: LauncherPalette,
        modifier: Modifier,
    ) {
        Box(modifier) {
            StatusStrip(now, weather, Modifier.at(0, 0, Home.GRID, Home.STATUS))
            // Horizontal pages, never a vertical scroll: the list advances sideways like the stock
            // unit. 16 tiles (4 x 4) fit the 456x660 card without cutting an icon or a label.
            val pageCount = ((tiles.size + PER_PAGE - 1) / PER_PAGE).coerceAtLeast(1)
            val pager = rememberPagerState(pageCount = { pageCount })
            val card = palette.appCard

            Box(
                Modifier.at(Home.CARD_INSET, Home.STATUS, Home.CARD_W, 660)
                    .background(card)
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
                            )
                        )
                    }
                }
            }
        }
    }

    /** One page of the list: up to 16 cells, four to a row, at fixed positions. No scrolling. */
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
            Modifier.width(Home.CELL_W.dp).height(Home.CELL_H.dp)
                // ponytail: tap only. A long press used to open a second, narrower window; now that
                // one tap takes the whole widget column the two did the same thing, so the second
                // path is deleted rather than kept in sync.
                .clickable { onTile(entry) },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val bitmap = remember(entry) { entry.icon?.toBitmap()?.asImageBitmap() }
            if (bitmap != null) {
                Image(bitmap, entry.label, Modifier.size(Home.ICON.dp))
            } else {
                // A pinned tile whose app is not installed: drawn disc with a note, no icon to load.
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

    /**
     * The strip above the light card: weekday+date, outside temperature, clock, signal, wifi.
     * Each item owns a slot wide enough for its own text, so nothing runs into its neighbour.
     */
    @Composable
    private fun StatusStrip(now: Now, weather: Weather?, modifier: Modifier) {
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

    // ------------------------------------------------------------------ car status pane

    /**
     * The car screen: speed and gear from AutoCan's Settings mirror (GPS when the CAN value is
     * absent), climate from the AutoCan AIDL callback, battery from the vendor MCU, the car and lane
     * lines drawn as vectors, the plate and model chosen by the owner.
     *
     * ponytail: range, odometer and the red telltales have no source on this unit (they live inside
     * AutoCan's own XZM_TMAS_Decoder and android.car does not exist here), so those slots draw
     * nothing at all — no glyph, no dash. Add a source here when one is found.
     */
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun CarStatus(
        climate: ClimateState,
        battery: Int?,
        canSpeed: Int?,
        gear: String?,
        address: String?,
        speedLimit: Int?,
        signs: List<CarSign>,
        model: CarModel,
        color: CarColor,
        modelPhoto: Int?,
        importedModel: ImportedModel?,
        importedFile: File?,
        selectedModelId: String,
        importedModels: List<ImportedModel>,
        plate: String,
        showBubble: Boolean,
        onModel: (String) -> Unit,
        onColor: (String) -> Unit,
        onEditPlate: () -> Unit,
        onToggleBubble: () -> Unit,
        onImportModel: (Uri) -> Unit,
        onDeleteModel: (ImportedModel) -> Unit,
        modifier: Modifier,
    ) {
        val context = LocalContext.current
        var located by remember { mutableStateOf(context.hasFineLocation()) }
        val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            located = it[Manifest.permission.ACCESS_FINE_LOCATION] == true
        }
        // One speed for both tiles. CAN wins; GPS is only subscribed while the bus is silent, so no
        // location updates run when the car already answers.
        val hasCan = canSpeed != null
        val gps by produceState<Int?>(null, located, hasCan) {
            if (!located || hasCan) {
                value = null
                return@produceState
            }
            context.gpsSpeed().collect { value = it }
        }
        // Hold the last reading up to 10 s of silence, then show a dash - never a fabricated 0.
        val speedHold = remember { SpeedHold() }
        var speedClock by remember { mutableLongStateOf(0L) }
        LaunchedEffect(canSpeed, gps) {
            speedHold.sample(canSpeed, gps, SystemClock.elapsedRealtime())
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
        // The model row: an import action in place of the old model names, the 360 chip and paints.
        var showModelDialog by remember { mutableStateOf(false) }
        val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) onImportModel(uri)
        }
        // One row of signs above the car: the posted limit first, then anything else a source has.
        val signRow = listOfNotNull(
            speedLimit?.let { CarSign(p127Drawable(it), it, "biển giới hạn $it km/h") },
        ) + signs

        Box(modifier) {
            IconChip(40, 36, modifier = Modifier.at(8, 17, 40, 40)) { parkingGlyph(Home.red) }
            IconChip(40, 36, modifier = Modifier.at(58, 17, 40, 40)) { doorGlyph(Home.red) }
            IconChip(40, 36, modifier = Modifier.at(108, 17, 40, 40)) { seatbeltGlyph(Home.red) }

            // The vendor's AC block: set temperatures, AC state, fan level, air path.
            // A tap opens the vendor's own car screen: on this build the decoder pushes an AIR frame
            // only after that screen has run (CanApp.air_show), so this is what makes the pane show
            // real values instead of the last frame the vendor emitted.
            Row(
                Modifier.at(140, 15, 176, 44)
                    .clickable { appLog.writeProbe("air refresh ${openVendorCanScreen(context)}") },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            ) {
                Text(climate.leftTemp?.let { "L $it" } ?: "", color = palette.ink, fontSize = 15.sp, maxLines = 1)
                Text(climate.rightTemp?.let { "R $it" } ?: "", color = palette.ink, fontSize = 15.sp, maxLines = 1)
                Text(
                    "AC",
                    color = if (climate.acOn == true) palette.green else palette.inkDim,
                    fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
            Box(Modifier.at(320, 15, 74, 44).background(Home.blue, RoundedCornerShape(22.dp))) {
                // Icon and level are one centred group: equal outer gaps on both sides, instead of
                // the icon hugging the left edge of the pill with the number beside it.
                Row(
                    Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconChip(24, 24) { fanGlyph(palette.onAccent) }
                    Text(
                        climate.fanLevel?.toString() ?: "",
                        color = palette.onAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center, modifier = Modifier.width(20.dp),
                    )
                }
            }
            CarIcon(Modifier.at(413, 15, 44, 44)) { snowGlyph(palette.glyph) }

            // Speed number and its unit. One resolved value for both tiles: CAN wins, GPS is the
            // fallback, and the tile asks for fine location only while no CAN speed has arrived.
            Text(
                speed?.toString() ?: "", color = palette.ink, fontSize = 96.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center,
                modifier = Modifier.at(0, 67, Home.CAR, 90)
                    .clickable(enabled = !located && canSpeed == null) {
                        askLocation.launch(LOCATION_PERMISSIONS)
                    },
            )
            Text(
                "Km/h", color = palette.ink, fontSize = 26.sp, maxLines = 1, textAlign = TextAlign.Center,
                modifier = Modifier.at(0, 166, Home.CAR, 32),
            )
            // The posted limit is one of the signs in the row above the car (CarScreen).
            // Air path from the same AIR callback (the vendor's windMode code, 0..7), right of the unit.
            Text(
                climate.airFlow?.let { "Quạt $it" } ?: "", color = palette.inkDim, fontSize = 16.sp,
                maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.at(330, 172, 140, 22),
            )
            // Gear, exactly where the reference prints its green letter (Util.setGear's own letters).
            Text(
                gear ?: "", color = palette.green, fontSize = 50.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                textAlign = TextAlign.Center, modifier = Modifier.at(0, 200, Home.CAR, 52),
            )
            Row(Modifier.at(298, 222, 172, 22), verticalAlignment = Alignment.CenterVertically) {
                // No range source on this unit: the slot keeps its width so the battery stays put.
                Spacer(Modifier.width(44.dp))
                Spacer(Modifier.width(10.dp))
                Text(battery?.let { "$it%" } ?: "", color = palette.ink, fontSize = 18.sp, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                IconChip(44, 44, chipH = 22, iconH = 22) { batteryGlyph(palette.glyph, palette.green) }
            }

            // The car itself: lane lines converging up the pane, then the model. An imported image
            // fills the slot fit-centre; a built-in model draws its photo or its vector.
            CarScreen(
                label = importedModel?.name ?: model.label,
                photo = modelPhoto,
                importedFile = importedFile,
                vector = model,
                plate = plate,
                plateInk = palette.ink,
                speed = speed,
                signs = signRow,
                // The whole detected frame: the pane places objects where they really are. No frame,
                // an empty map.
                detect = DetectionBus.latest,
                onEditPlate = onEditPlate,
                modifier = Modifier.at(0, 255, Home.CAR, 380),
            )

            // The model names are gone; importing an image takes their place. The 360 chip and the
            // paint dots are untouched.
            Row(
                Modifier.at(0, 640, Home.CAR, 24),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CarChip(
                    label = "Nhập model",
                    on = importedModel != null,
                    description = "nhập mẫu xe từ ảnh",
                    onClick = { showModelDialog = true },
                )
                CarChip(
                    label = "360",
                    on = showBubble,
                    description = if (showBubble) "ẩn bong bóng 360" else "hiện bong bóng 360",
                    onClick = onToggleBubble,
                )
                // The five paints, one dot each on the same line; the selected dot wears a white ring.
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CarColor.entries.forEach { candidate ->
                        ColorDot(candidate, on = candidate == color) { onColor(candidate.id) }
                    }
                }
            }

            if (showModelDialog) {
                ModelDialog(
                    models = importedModels,
                    selectedId = selectedModelId,
                    onSelect = { onModel(it); showModelDialog = false },
                    onDelete = onDeleteModel,
                    onPick = {
                        showModelDialog = false
                        pickModel.launch(arrayOf("image/*"))
                    },
                    onDismiss = { showModelDialog = false },
                )
            }

            // The plate now rides on the car screen itself (see CarScreen), above the lane lines.
            // Current street address, from GPS + VietMap/Nominatim; blank until a fix and a cached or
            // fetched name exist, and a failed refresh keeps the last one on screen.
            Text(
                address ?: "", color = palette.inkDim, fontSize = 16.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.at(0, 668, Home.CAR, 24),
            )
        }
    }

    /**
     * The model sheet: the imported images with select and delete, and the import action. One dialog,
     * no new screen; selecting resists reboot because the id is kept in the car prefs.
     */
    @Composable
    private fun ModelDialog(
        models: List<ImportedModel>,
        selectedId: String,
        onSelect: (String) -> Unit,
        onDelete: (ImportedModel) -> Unit,
        onPick: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Mẫu xe") },
            text = {
                Column {
                    if (models.isEmpty()) {
                        Text("Chưa nhập mẫu nào. Thêm ảnh xe để hiện ở giữa.")
                    } else {
                        models.forEach { m ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onSelect(m.id) }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    (if (m.id == selectedId) "● " else "○ ") + m.name,
                                    color = if (m.id == selectedId) palette.green else palette.ink,
                                    fontSize = 16.sp, maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { onDelete(m) }) { Text("Xoá") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onPick) { Text("Nhập từ ảnh…") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
        )
    }

    /** A small selectable chip: filled when active, outlined otherwise. Used for model and 360. */
    @Composable
    private fun CarChip(label: String, on: Boolean, description: String, onClick: () -> Unit) {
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

    /**
     * One paint dot: 14dp of the car's own colour, ringed in white when it is the selected one.
     * Tap applies it immediately - no animation, the photo simply redraws.
     */
    @Composable
    private fun ColorDot(color: CarColor, on: Boolean, onClick: () -> Unit) {
        Box(
            Modifier.size(14.dp)
                .background(color.swatch, CircleShape)
                .border(if (on) 2.dp else 1.dp, if (on) palette.ink else Color(0x556F7686), CircleShape)
                .clickable(onClick = onClick)
                .semantics { contentDescription = "màu ${color.label}" },
        )
    }

    /**
     * A small round 360 button the owner can drop anywhere on the panel. Drawn in the launcher's own
     * Compose tree (no WindowManager overlay), so it only shows while the launcher is up; tapping
     * opens the 360 camera app, dragging moves the bubble and persists its corner.
     */
    @Composable
    private fun Car360Bubble(x: Float, y: Float, onMove: (Float, Float) -> Unit, onTap: () -> Unit) {
        val size = BUBBLE.toFloat()
        var pos by remember { mutableStateOf(Offset(x, y)) }
        Box(
            Modifier
                .offset { IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) }
                .size(BUBBLE.dp)
                .background(palette.panel.copy(alpha = 0.90f), CircleShape)
                .border(1.5.dp, Color(0xFF7FB2E5), CircleShape)
                .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = { onMove(pos.x, pos.y) },
                    ) { change, drag ->
                        change.consume()
                        val (nx, ny) = clampBubble(pos.x + drag.x, pos.y + drag.y, size)
                        pos = Offset(nx, ny)
                    }
                }
                .semantics { contentDescription = "360" },
            contentAlignment = Alignment.Center,
        ) {
            Text("360", color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }

    /** The plate editor: one line, at most [PLATE_MAX] characters, empty falls back to the default. */
    @Composable
    private fun PlateDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
        var draft by remember { mutableStateOf(initial) }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Tên xe / biển số") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (!it.contains('\n') && it.length <= PLATE_MAX) draft = it },
                    singleLine = true,
                    label = { Text("Tối đa $PLATE_MAX ký tự") },
                )
            },
            confirmButton = {
                TextButton(onClick = { onConfirm(sanitizePlate(draft)) }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Huỷ") }
            },
        )
    }

    // ------------------------------------------------------------------ right widget column

    @Composable
    private fun WidgetColumn(
        now: Now,
        weather: Weather?,
        mediaNow: NowPlaying,
        onMedia: (Int) -> Unit,
        onGrantMedia: () -> Unit,
        showMedia: Boolean,
        showCalendar: Boolean,
        onToggleMedia: () -> Unit,
        onToggleCalendar: () -> Unit,
        modifier: Modifier,
    ) {
        // No holes: the visible cards fill the column, the hidden one's share goes to its sibling.
        val heights = widgetHeights(showMedia, showCalendar)
        Box(modifier) {
            Column(Modifier.fillMaxSize()) {
                ClockCard(now, weather, Modifier.fillMaxWidth().height(heights.clock.dp).pane("card-time"))
                if (showMedia) {
                    MediaCard(
                        mediaNow,
                        onMedia,
                        onGrantMedia,
                        Modifier.fillMaxWidth().height(heights.media.dp).pane("card-media"),
                    )
                }
                if (showCalendar) {
                    CalendarCard(
                        now.month,
                        Modifier.fillMaxWidth().height(heights.calendar.dp).pane("card-calendar"),
                    )
                }
            }
            // Thin toggle strip along the bottom of the column, below the last card's content, so a
            // chip never covers card text. Card heights and the five panes are untouched.
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WidgetChip("Đài", showMedia, onToggleMedia)
                WidgetChip("Lịch", showCalendar, onToggleCalendar)
            }
        }
    }

    /**
     * A small toggle in the bottom strip: filled dot + filled pill when the card is shown, hollow
     * dot + outline when it is hidden. Tap flips it; the choice is persisted.
     */
    @Composable
    private fun WidgetChip(label: String, on: Boolean, onToggle: () -> Unit) {
        val tint = if (on) palette.ink else palette.inkDim
        Row(
            Modifier.height(24.dp)
                .background(if (on) palette.panel else Color.Transparent, RoundedCornerShape(7.dp))
                .border(1.dp, if (on) palette.panel else Color(0x556F7686), RoundedCornerShape(7.dp))
                .clickable(onClick = onToggle)
                .semantics { contentDescription = if (on) "Ẩn thẻ $label" else "Hiện thẻ $label" }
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

    /**
     * BaseTimeCard's real clock (tap opens the date/time settings) laid out like BaseWeatherCard.
     *
     * ponytail: values come from Open-Meteo over HTTPS, not the vendor's
     * com.hcn.common.WeatherInfo broadcast. City is picked from the unit's timezone (no location
     * permission); add a geo lookup when the real unit ships one. The last good reading is cached,
     * so a failed fetch keeps showing numbers instead of going blank.
     */
    @Composable
    private fun ClockCard(now: Now, weather: Weather?, modifier: Modifier) {
        Box(modifier.clickable { openTimeSettings() }) {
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

            // A cached reading carries its age here; the offline card carries its state instead.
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
        // 150 wide, not 110: "14,3 km/h" does not fit in 76 at 18sp and was cut to "14,3 km...".
        Box(Modifier.at(294, y - 6, 150, 30)) {
            Canvas(Modifier.at(0, 0, 26, 26)) { draw(tint) }
            Text(
                value ?: "", color = palette.inkDim, fontSize = 18.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.at(34, 3, 110, 24),
            )
        }
    }

    /**
     * The active MediaSession's app and track, with TransportControls on the three buttons. Without
     * the notification-listener grant the card offers the one screen that grants it and leaves the
     * two text rows empty; the buttons still fall back to AudioManager's media keys in [mediaKey].
     */
    @Composable
    private fun MediaCard(
        now: NowPlaying,
        onMedia: (Int) -> Unit,
        onGrant: () -> Unit,
        modifier: Modifier,
    ) {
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
                    "Cấp quyền đọc nhạc", color = palette.ink, fontSize = 13.sp,
                    maxLines = 1, modifier = Modifier.at(26, 86, 240, 18)
                        .clickable(onClick = onGrant)
                        .semantics { contentDescription = "mở cài đặt quyền đọc nhạc" },
                )
            }
            MediaButton(Modifier.at(46, 108, 29, 29), onMedia, KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                prevGlyph(palette.ink)
            }
            MediaButton(Modifier.at(217, 104, 36, 44), onMedia, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                playGlyph(palette.ink)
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
            CarIcon(Modifier.at(27, 18, 12, 26)) { chevron(false, palette.glyph) }
            CarIcon(Modifier.at(424, 18, 12, 26)) { chevron(true, palette.glyph) }
            Text(
                month.title, color = palette.ink, fontSize = 30.sp, maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.at(0, 20, Home.COL, 36).clickable { openCalendar() },
            )

            Home.CAL_HEADER.forEachIndexed { index, label ->
                Text(
                    label, color = palette.inkDim, fontSize = 20.sp, maxLines = 1, textAlign = TextAlign.Center,
                    modifier = Modifier.at(18 + index * 61, 73, 61, 24),
                )
            }

            val todayIndex = month.cells.indexOf(month.today)
            if (todayIndex >= 0) {
                Box(
                    Modifier.at(18 + (todayIndex % 7) * 61, 103 + (todayIndex / 7) * 48, 52, 52)
                        .background(Color(0x332E7BD6), RoundedCornerShape(8.dp))
                        .border(1.dp, palette.panel, RoundedCornerShape(8.dp))
                )
            }

            month.cells.forEachIndexed { index, date ->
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
                // Âm lịch under the solar day, like the stock card: the lunar day number, and
                // "1/tháng" on the first so a month boundary is readable without counting.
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

    private fun Modifier.at(x: Int, y: Int, w: Int, h: Int) =
        this.offset(x.dp, y.dp).size(w.dp, h.dp)

    // ------------------------------------------------------------------ behaviour

    private fun now(): Now {
        val at = LocalDateTime.now()
        // The reference prints 19:10, so the home clock is 24-hour whatever the locale says.
        val time = at.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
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
            Rail.GRID -> tiles = homeTiles()
            Rail.MAP -> startNavigation()
            Rail.YOUTUBE -> openPackage("com.google.android.youtube", "YouTube")
            Rail.CHROME -> openPackage("com.android.chrome", "Chrome")
            Rail.RADIO -> openRadio()
            Rail.VOLUME_UP, Rail.VOLUME_DOWN -> Unit
        }
    }

    private fun volume(direction: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun mediaKey(code: Int) {
        // A live session takes the key through TransportControls; without one, the stock dispatch.
        if (media.control(code)) return
        val am = getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** The system screen where the owner grants notification access (the media-session grant). */
    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            toast("Không mở được cài đặt quyền đọc nhạc")
        }
    }

    /** Utils.startNavigation: prefer the Amap auto, then any map app. */
    private fun startNavigation() {
        for (pkg in listOf("com.autonavi.amapauto", "com.google.android.apps.maps")) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
            val info = packageManager.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo
            if (info != null) {
                launchPane(ComponentName(info.packageName, info.name), "rail")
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
        val component = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_APP_CALENDAR)
            .resolveActivity(packageManager)
        if (component == null) openTimeSettings() else launchPane(component, "widget")
    }

    /** One tap that opens another app: which route took it, before the pane attempts write theirs. */
    private fun logTap(component: ComponentName?, path: String) =
        appLog.writeProbe(paneTapLine(component?.packageName, component?.className, path))

    /** A grid tile opens its app in the grid pane; an uninstalled tile is dropped when the list is built. */
    private fun openTile(entry: AppEntry) {
        val component = entry.component
        if (component == null) {
            toast("Chưa cài ${entry.label}")
            return
        }
        launchPane(component, "list")
    }

    private fun openPackage(pkg: String, label: String) {
        val info = mainActivity(pkg)
        if (info == null) {
            toast("Chưa cài $label")
            return
        }
        launchPane(ComponentName(info.packageName, info.name), "rail")
    }

    /**
     * The radio: the app's own main activity, not the skin/widget picker that also answers the
     * launcher query. Resolved at runtime - `com.hcn.autoradio` is a system app whose class names
     * are not part of any API, so nothing is hardcoded here.
     */
    private fun openRadio() {
        val info = mainActivity(RADIO_PACKAGE)
        if (info == null) {
            toast("Chưa cài Radio")
            return
        }
        Log.i(CAR_LOG, "radio -> ${info.packageName}/${info.name}")
        launchPane(ComponentName(info.packageName, info.name), "rail")
    }

    /**
     * The launch activity of [pkg], preferring the app's own screen over a skin / widget / config
     * activity that also declares MAIN+LAUNCHER (which is what the stock unit shows for the radio).
     */
    private fun mainActivity(pkg: String): android.content.pm.ActivityInfo? {
        val all = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0,
        ).map { it.activityInfo }
        val chosen = mainScreen(all.map { it.name }) ?: return null
        return all.first { it.name == chosen }
    }

    /** The strip the system draws above a freeform window; 0 when this image has no such dimen. */
    private fun captionPx(): Int = runCatching {
        resources.getDimensionPixelSize(
            resources.getIdentifier("status_bar_height", "dimen", "android"),
        )
    }.getOrDefault(0)

    /**
     * Freeform is a global switch, shared with the probe receiver so both routes agree:
     * [freeformOn] flips it when this uid may write the setting and reports the read-back.
     */
    private fun freeformEnabled(): Boolean = freeformOn(this)

    /**
     * Freeform is usable: the owner's switch is on and this image still has the @hide
     * `setLaunchWindowingMode`. Newer images drop it (NoSuchMethodException on TE1A.240213.009 /
     * BE2A.250530.026.F3), and bounds without it land full screen, so [restoreWindows] can say so.
     */
    private fun freeformAvailable(): Boolean = freeformEnabled() && hasLaunchWindowingMode()

    private fun windowPrefs() = getSharedPreferences(WINDOW_PREFS, MODE_PRIVATE)

    /**
     * Reopens the remembered column app after the launcher starts (boot, or a cold start). The
     * launcher is the home activity, so it is the thing that starts on boot; a saved instance state
     * means a config change, not a boot, and keeps the window that is already up.
     */
    private fun restoreWindows() {
        if (!freeformAvailable()) return
        val prefs = windowPrefs()
        val component = prefs.getString(PANE_APP, null)
            ?.let { ComponentName.unflattenFromString(it) } ?: return
        // Uninstalled since last run: drop the memory instead of throwing a toast at boot.
        if (packageManager.getLaunchIntentForPackage(component.packageName) == null) {
            prefs.edit().remove(PANE_APP).apply()
            return
        }
        launchInColumn(component)
    }

    /**
     * Every route that opens another app — the rail, the grid list, the widget column — comes here,
     * so one tap is one log line and one pane decision. [from] is `rail`, `list` or `widget`.
     *
     * The window lands on the pane's own rect: freeform on an image that has it (the stock
     * HLauncher's path), else the pinned Picture-in-Picture window. Full screen happens only when
     * [paneMode] says neither mode is usable, never on a timeout.
     */
    private fun launchPane(component: ComponentName, from: String) {
        logTap(component, from)
        val bounds = paneRect(from, component)
        val (mode, why) = paneMode(this, component)
        if (mode == null) {
            appLog.writeProbe(paneModeLine("fullscreen", why, bounds.left, bounds.top, bounds.right, bounds.bottom))
            return openFullScreen(component, from, why)
        }
        if (mode == WINDOWING_MODE_PINNED) return openPip(component, from, bounds)
        appLog.writeProbe(paneStockLine(bounds.left, bounds.top, bounds.right, bounds.bottom))
        if (!startPane(component, from, bounds)) {
            return openFullScreen(component, from, "start failed")
        }
        window.decorView.postDelayed({ checkPane(component, from, bounds, 1) }, PANE_FOCUS_MS)
    }

    /**
     * The pane's rect in screen pixels. The widget column's app is remembered here so
     * [restoreWindows] can put it back after a boot.
     */
    private fun paneRect(from: String, component: ComponentName): Rect {
        val density = resources.displayMetrics.density
        return when (from) {
            "widget" -> {
                windowPrefs().edit().putString(PANE_APP, component.flattenToString()).apply()
                val caption = captionPx()
                val column = columnBounds(density)
                Rect(column.left, column.top, column.right, column.bottom - caption)
            }
            else -> paneBounds(density)
        }
    }

    /**
     * Freeform is off on this ROM, so the pane is a Picture-in-Picture window: the launch asks the
     * window manager for [WINDOWING_MODE_PINNED] — the mode `enterPictureInPictureMode` puts an
     * activity in — with the pane rect as the bounds hint.
     *
     * ponytail: the window's aspect ratio and source rect are the pane app's own
     * `PictureInPictureParams`; `enterPictureInPictureMode` only ever moves the calling activity, so
     * a launcher cannot set them on another package. [paneMode] already refused an app that never
     * opted into PiP, so all that is left here is the launch and, if it fails, the full-screen log.
     */
    private fun openPip(component: ComponentName, from: String, bounds: Rect) {
        val (options, verdict) = paneOptions(bounds, WINDOWING_MODE_PINNED)
        if (verdict != "ok") {
            // The pinned request never landed (the @hide setter is withheld on this image), so the
            // launch below would be a plain full-screen start: say that instead of claiming a pane.
            appLog.writeProbe(paneModeLine("fullscreen", "pip $verdict", bounds.left, bounds.top, bounds.right, bounds.bottom))
            return openFullScreen(component, from, "pip $verdict")
        }
        appLog.writeProbe(paneModeLine("pip", verdict, bounds.left, bounds.top, bounds.right, bounds.bottom))
        if (startOpen(component, from, options, pane = false) != "ok") {
            openFullScreen(component, from, "pip start failed")
        }
    }

    /** HLauncher's own order, from Workspace.startFreeform/startFreeformActivity: start, launch, move. */
    private fun startPane(component: ComponentName, from: String, bounds: Rect): Boolean {
        val (options, verdict) = paneOptions(bounds, WINDOWING_MODE_FREEFORM)
        appLog.writeProbe(paneModeLine("freeform", verdict, bounds.left, bounds.top, bounds.right, bounds.bottom))
        vendorFreeform("start")
        if (startOpen(component, from, options, pane = true) != "ok") return false
        vendorFreeform("move")
        paneUp = true
        paneRect = bounds
        // A second pane while another already holds focus never fires a focus change: record it here.
        if (!hasWindowFocus()) {
            LauncherWindow.appPane = Rect(bounds)
            appLog.writeProbe(launcherWindowLine("pane", LauncherWindow.appPane))
        }
        return true
    }

    /** Launch options carrying [bounds] and the @hide `windowingMode`; the setter's verdict rides along. */
    private fun paneOptions(bounds: Rect, windowingMode: Int): Pair<Bundle?, String> {
        val options = runCatching {
            ActivityOptions.makeCustomAnimation(this, 0, 0).apply { setLaunchBounds(bounds) }
        }.getOrNull() ?: return null to "no options"
        return options.toBundle() to options.applyPaneMode(windowingMode)
    }

    /**
     * 1.2 s after a pane start the launcher keeps focus only when no window came up: the pane is
     * tried once more (the vendor window service drops the first start after a boot) and never
     * replaced by a full-screen launch, which is what the owner saw instead of a pane.
     */
    private fun checkPane(component: ComponentName, from: String, bounds: Rect, attempt: Int) {
        val focused = hasWindowFocus()
        appLog.writeProbe("pane focus $from=${if (focused) "launcher" else "app"}")
        if (!focused) return
        appLog.writeProbe(paneNofocusLine(from, attempt))
        if (attempt >= PANE_TRIES) return
        if (startPane(component, from, bounds)) {
            window.decorView.postDelayed({ checkPane(component, from, bounds, attempt + 1) }, PANE_FOCUS_MS)
        }
    }

    /**
     * The vendor window service's own protocol (`action.hcn.launcher.freeform.*`), the same three
     * broadcasts HLauncher's Workspace sends: `start` before a pane, `move` once it is up, `stop`
     * when the home comes back with no pane left.
     */
    private fun vendorFreeform(step: String) {
        appLog.writeProbe(paneBcastLine(step))
        sendBroadcast(Intent("action.hcn.launcher.freeform.$step"))
    }

    /**
     * One app takes the whole widget column: clock, media and calendar give up their space while the
     * app is up ([Screen] hides them while the launcher has no window focus) and come back when it
     * closes. The choice is remembered so [restoreWindows] can put it back after a boot.
     */
    private fun launchInColumn(component: ComponentName) = launchPane(component, "widget")

    /** The fallback: full screen, logged with the reason the pane did not stay. */
    private fun openFullScreen(component: ComponentName, from: String, why: String) {
        appLog.writeProbe(paneFallbackLine("$from $why"))
        startOpen(component, from, options = null, pane = false)
    }

    /** One start call: NEW_TASK, plus LAUNCH_ADJACENT and the pane options on a freeform attempt. */
    private fun startOpen(component: ComponentName, from: String, options: Bundle?, pane: Boolean): String {
        val intent = launcherIntent(component).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or (if (pane) Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT else 0),
        )
        val outcome = try {
            startActivity(intent, options)
            "ok"
        } catch (e: Throwable) {
            // Verbatim, no toast: the probe carries the exception the platform threw.
            "${e.javaClass.name}: ${e.message}"
        }
        val vendor = VENDOR_APP_PREFIXES.any { component.packageName.startsWith(it) }
        appLog.writeProbe(
            openLine(
                component.packageName, component.className, from, outcome,
                resolve = runCatching {
                    packageManager.resolveActivity(launcherIntent(component), 0)?.activityInfo?.name
                }.getOrNull() ?: "none",
                exported = if (vendor) {
                    runCatching { packageManager.getActivityInfo(component, 0).exported }.getOrNull()
                } else null,
            ),
        )
        return outcome
    }

    private fun launcherIntent(component: ComponentName) =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)

    /** Re-attaches a session the owner already granted in this process. */
    private fun startCapture(trigger: String) {
        val data = DetectGate.consent ?: return
        val started = runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_START)
                    .putExtra(ScreenCaptureService.EXTRA_RESULT, data)
                    .putExtra(ScreenCaptureService.EXTRA_CODE, Activity.RESULT_OK)
                    .putExtra(ScreenCaptureService.EXTRA_TRIGGER, trigger),
            )
            true
        }.getOrElse {
            appLog.writeProbe("cap start fail trigger=$trigger ${it.javaClass.name}: ${it.message}")
            false
        }
        if (started) {
            capIdleLogged = false
            appLog.writeProbe("cap start request trigger=$trigger")
        }
    }

    /** Stops the session with a reason; the service writes the matching `cap stopped` line. */
    private fun stopCapture(why: String) {
        DetectGate.setEnabled(this, false)
        startService(
            Intent(this, ScreenCaptureService::class.java)
                .setAction(ScreenCaptureService.ACTION_STOP)
                .putExtra(ScreenCaptureService.EXTRA_WHY, why)
                .putExtra(ScreenCaptureService.EXTRA_TRIGGER, "launcher"),
        )
    }

    private fun toggleMedia() {
        showMedia = !showMedia
        setWidgetShown(KEY_SHOW_MEDIA, showMedia)
    }

    private fun toggleCalendar() {
        showCalendar = !showCalendar
        setWidgetShown(KEY_SHOW_CALENDAR, showCalendar)
    }

    // ------------------------------------------------------------------ car pane state

    private fun carPrefs() = getSharedPreferences(CAR_PREFS, MODE_PRIVATE)

    private fun loadCarPrefs() {
        val prefs = carPrefs()
        // Only keep imports whose file still exists, so a wiped filesDir cannot select a dead id.
        val dir = modelsDir()
        importedModels = decodeImportedModels(prefs.getString(KEY_IMPORTED, null))
            .filter { importedFile(dir, it).exists() }
        carModelId = resolveModelId(prefs.getString(KEY_MODEL, null), importedModels)
        carColorId = carColor(prefs.getString(KEY_CAR_COLOR, null) ?: "").id
        plate = prefs.getString(KEY_PLATE, null)?.let { sanitizePlate(it) } ?: DEFAULT_PLATE
        showBubble = prefs.getBoolean(KEY_BUBBLE, true)
        bubbleX = prefs.getFloat(KEY_BUBBLE_X, 1538f)
        bubbleY = prefs.getFloat(KEY_BUBBLE_Y, 10f)
    }

    /** Where imported car images live: the app's private storage, no permission needed. */
    private fun modelsDir() = File(filesDir, "models").apply { mkdirs() }

    private fun selectModel(id: String) {
        carModelId = resolveModelId(id, importedModels)
        carPrefs().edit().putString(KEY_MODEL, carModelId).apply()
    }

    /**
     * Copy the picked image into private storage and select it. Runs off the UI thread; a file over
     * 8 MB or one that does not decode leaves the current model untouched and toasts once.
     */
    private fun importModel(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { copyImport(uri) }
            withContext(Dispatchers.Main) {
                result.onSuccess { model ->
                    importedModels = importedModels + model
                    carPrefs().edit()
                        .putString(KEY_IMPORTED, encodeImportedModels(importedModels))
                        .putString(KEY_MODEL, model.id)
                        .apply()
                    carModelId = model.id
                    toast("Đã nhập ${model.name}")
                }.onFailure { toast(it.message ?: "Không đọc được ảnh") }
            }
        }
    }

    /** Stream the URI into filesDir/models with the 8 MB cap, then confirm it decodes as an image. */
    private fun copyImport(uri: Uri): ImportedModel {
        val name = queryName(uri) ?: "model"
        val id = UUID.randomUUID().toString()
        val target = File(modelsDir(), importedFileName(id))
        var total = 0L
        try {
            val input = contentResolver.openInputStream(uri) ?: error("Không mở được ảnh")
            input.use { ins ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (!modelSizeOk(total)) error("Ảnh quá lớn (tối đa 8 MB)")
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!modelSizeOk(total)) error("Ảnh quá lớn (tối đa 8 MB)")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Tệp không phải ảnh")
            return ImportedModel(id, name)
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
    }

    /** The picked file's display name, for the model sheet; falls back to the URI's last segment. */
    private fun queryName(uri: Uri): String? {
        val proj = arrayOf(OpenableColumns.DISPLAY_NAME)
        contentResolver.query(uri, proj, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    /** Delete an imported image; when it was selected, fall back to the built-in model. */
    private fun deleteImportedModel(model: ImportedModel) {
        importedFile(modelsDir(), model).delete()
        importedModels = importedModels - model
        val edit = carPrefs().edit().putString(KEY_IMPORTED, encodeImportedModels(importedModels))
        if (carModelId == model.id) {
            carModelId = CAR_MODELS.first().id
            edit.putString(KEY_MODEL, carModelId)
        }
        edit.apply()
    }

    private fun selectColor(id: String) {
        carColorId = carColor(id).id
        carPrefs().edit().putString(KEY_CAR_COLOR, carColorId).apply()
    }

    private fun savePlate(text: String) {
        plate = sanitizePlate(text)
        carPrefs().edit().putString(KEY_PLATE, plate).apply()
    }

    private fun toggleBubble() {
        showBubble = !showBubble
        carPrefs().edit().putBoolean(KEY_BUBBLE, showBubble).apply()
    }

    private fun moveBubble(x: Float, y: Float) {
        val (nx, ny) = clampBubble(x, y, BUBBLE.toFloat())
        bubbleX = nx
        bubbleY = ny
        carPrefs().edit().putFloat(KEY_BUBBLE_X, nx).putFloat(KEY_BUBBLE_Y, ny).apply()
    }

    /** Open the 360 camera app; when it is not installed, hide the bubble so it stops inviting a tap. */
    private fun open360() {
        val info = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(CAM360), 0
        ).firstOrNull()?.activityInfo
            ?: packageManager.queryIntentActivities(
                Intent(Intent.ACTION_VIEW).setPackage(CAM360), 0
            ).firstOrNull()?.activityInfo
        if (info == null) {
            showBubble = false
            carPrefs().edit().putBoolean(KEY_BUBBLE, false).apply()
            toast("Chưa cài camera 360")
            return
        }
        launchPane(ComponentName(info.packageName, info.name), "rail")
    }

    /** Compose Preview of the rebuilt screen at the unit's own resolution. */
    @Preview(name = "ZA002 home 1600x720", widthDp = 1600, heightDp = 720, showBackground = true)
    @Composable
    private fun ScreenPreview() {
        Screen(
            now = Now("19:10", "Thứ 2, 7/12", monthCard(LocalDate.of(2026, 12, 7))),
            weather = Weather("Đà Nẵng", "Có mây", "27°C", "93,0%", "4,7 km/h"),
            tiles = emptyList(),
            climate = ClimateState(),
            battery = 88,
            canSpeed = 0,
            gear = "P",
            mediaNow = NowPlaying(app = "YouTube Music", title = "Bài hát mẫu", playing = true),
            address = "Đường Bạch Đằng, Hải Châu, Đà Nẵng",
            speedLimit = 50,
            signs = emptyList(),
            carModel = CAR_MODELS.first(),
            carColor = CarColor.YELLOW,
            modelPhoto = carModel("vf3").photo?.let { carDrawable(CarColor.YELLOW) },
            importedModel = null,
            importedFile = null,
            selectedModelId = CAR_MODELS.first().id,
            importedModels = emptyList(),
            plate = DEFAULT_PLATE,
            showBubble = true,
            bubbleX = 1538f,
            bubbleY = 10f,
            showMedia = true,
            showCalendar = true,
            columnTaken = false,
            onRail = {},
            onTile = {},
            onMedia = {},
            onVolume = {},
            onGrantMedia = {},
            onToggleMedia = {},
            onToggleCalendar = {},
            onModel = {},
            onColor = {},
            onPlate = {},
            onToggleBubble = {},
            onBubbleMove = { _, _ -> },
            onOpen360 = {},
            onImportModel = {},
            onDeleteModel = {},
        )
    }

    /**
     * ponytail: emulator-only stand-in for the CAN bus, compiled in with `-PfakeSignals=true` so one
     * screenshot can show every field. The release APK has FAKE_SIGNALS=false and never reads this.
     */
    private object FakeSignals {
        val climate = ClimateState(acOn = true, fanLevel = 3, airFlow = 2, leftTemp = "22", rightTemp = "24")
        const val battery = 73
        const val speed = BuildConfig.FAKE_SPEED
        const val gear = "D"
        const val address = "495 Nguyễn Khang, Phường Quan Hoa, Quận Cầu Giấy, Thành Phố Hà Nội"
        // 47 is not in the bundled artwork set, so the limit sign is drawn in Compose.
        const val speedLimit = 47
        val signs = listOf(
            CarSign(art = R.drawable.p130, label = "biển cấm dừng"),
            CarSign(art = R.drawable.i407a, label = "biển đường một chiều"),
        )
    }

    private companion object {
        /** 4 columns x 4 rows: the screenshot's grid. */
        const val PER_PAGE = 16

        /** A pane start is checked this long after: focus still on the home means no window came up. */
        const val PANE_FOCUS_MS = 1_200L

        /** One retry after a no-show pane, then the home stays as it is (never full screen). */
        const val PANE_TRIES = 2

        /** Open-Meteo allows this; the card keeps the cached reading between calls. */
        const val REFRESH_MS = 15 * 60 * 1000L

        /** Nothing on the card yet: retry soon instead of waiting out a full refresh period.
         *  ponytail: fixed 20 s while empty (~180/h worst case), back off if the API ever complains. */
        const val RETRY_MS = 20 * 1000L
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
        Rail.RADIO -> radioGlyph(tint)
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

/** The reference's portable radio: body, antenna, speaker dial, display slit. */
private fun DrawScope.radioGlyph(tint: Color) {
    val s = size.minDimension
    drawRoundRect(tint, Offset(0.12f * s, 0.30f * s), Size(0.76f * s, 0.52f * s), CornerRadius(0.10f * s))
    drawLine(tint, Offset(0.24f * s, 0.32f * s), Offset(0.62f * s, 0.05f * s), s * 0.09f)
    drawCircle(Home.navy, 0.14f * s, Offset(0.31f * s, 0.62f * s))
    drawCircle(tint, 0.05f * s, Offset(0.31f * s, 0.62f * s))
    drawRoundRect(
        Home.navy, Offset(0.49f * s, 0.38f * s), Size(0.33f * s, 0.20f * s), CornerRadius(0.04f * s),
    )
}

/** Icon for a pinned music tile whose app is not installed: a red disc with a note. */
private fun DrawScope.musicTileGlyph() {
    val s = size.minDimension
    drawCircle(Color(0xFFE0245E), 0.47f * s, Offset(size.width / 2, size.height / 2))
    drawRoundRect(
        Color.White, Offset(0.56f * s, 0.22f * s), Size(0.07f * s, 0.36f * s), CornerRadius(2f),
    )
    drawRoundRect(
        Color.White, Offset(0.41f * s, 0.22f * s), Size(0.22f * s, 0.07f * s), CornerRadius(2f),
    )
    drawCircle(Color.White, 0.10f * s, Offset(0.48f * s, 0.63f * s))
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
    // Radius 0.44 + half the 0.09 stroke stays inside the icon box (0.485 < 0.5): a 0.46 ring was
    // clipped against the chip edge and read as off-centre.
    ring(0.44f, size.minDimension * 0.09f, color)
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

private fun DrawScope.doorGlyph(color: Color) = withTransform({
    // The drawing sits up-left of its box (ink measured at -3,-4 of 40); one translate centres it.
    translate(size.width * 0.0625f, size.height * 0.10f)
}) {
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

private fun DrawScope.seatbeltGlyph(color: Color) = withTransform({
    // Ink sat 2 of 40 above the box centre; this translate puts it back on the centreline.
    translate(0f, size.height * 0.05f)
}) {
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

private fun DrawScope.fanGlyph(color: Color) = withTransform({
    // Three blades at -90/30/150 reach 0.37 down but only 0.25 up, so the ink sits 0.06 high;
    // this drops the drawing back onto the box centre.
    translate(0f, size.minDimension * 0.06f)
}) {
    // Dead centre of its box: 0.44 pushed the blades 2dp left inside the pill.
    val cx = size.width * 0.5f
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

private fun DrawScope.batteryGlyph(outline: Color, fill: Color) {
    drawRoundRect(
        outline, Offset(0f, size.height * 0.10f), Size(size.width * 0.88f, size.height * 0.80f),
        CornerRadius(3f), style = Stroke(size.height * 0.08f),
    )
    drawRoundRect(
        fill, Offset(size.width * 0.05f, size.height * 0.20f), Size(size.width * 0.60f, size.height * 0.60f),
        CornerRadius(2f),
    )
    drawRoundRect(
        outline, Offset(size.width * 0.90f, size.height * 0.38f),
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

private fun DrawScope.sunCloudGlyph(sun: Color, cloud: Color) {
    drawCircle(sun, size.minDimension * 0.26f, Offset(size.width * 0.34f, size.height * 0.34f))
    drawRoundRect(
        cloud, Offset(size.width * 0.18f, size.height * 0.52f),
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

/** Fraction of the car box the photograph fills: half, so the car sits between the map's lane bars. */
private const val CAR_PHOTO_SCALE = 0.5f

/**
 * The car screen inside a 480x380 box: a top-down map of the road ahead, own car at the bottom
 * centre, the model on top. A model with a photograph (VF3) shows it scaled to fit — no stretch, no
 * square backing; a model without one (VF5) is drawn as vectors. Absolute pixels are safe because
 * the panel is fixed at density 160, so 1 px = 1 dp.
 *
 * The detector's objects are drawn where they really are ([MapPanel], [mapBlob]): nothing in this
 * pane carries a name, a distance or a chip any more — the owner reads position, size and colour.
 * No detected lane, no bars; no detected frame, an empty map.
 */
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
    detect: Frame?,
    onEditPlate: () -> Unit,
    modifier: Modifier,
) {
    // Decode the imported image off the UI thread, subsampled so a big photo cannot OOM the unit.
    val importedBitmap by produceState<ImageBitmap?>(null, importedFile) {
        val file = importedFile
        value = if (file == null) null else withContext(Dispatchers.IO) {
            decodeModelFile(file)?.asImageBitmap()
        }
    }
    // The band is the legal safe distance for the speed on the speedometer, so the map's top edge is
    // exactly the gap the law asks for; no speed yet reads as the 35 m band, like the detector does.
    // A live frame wins: its boxes were analysed at its own band, so the map must scale by that one.
    val panel =
        MapPanel(MAP_LEFT, MAP_TOP, MAP_W, MAP_H, detect?.rangeM ?: legalSafeM((speed ?: 0).toFloat()))
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { detectMap(detect, panel) }
        // The model first, so the rows above and below it stay readable. An imported image fits the
        // slot centred (no crop, no stretch); otherwise the built-in photo, then the vector.
        val bitmap = importedBitmap
        when {
            bitmap != null -> Image(
                bitmap,
                contentDescription = "xe $label",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(CAR_PHOTO_SCALE * OVERLAY_SCALE)
                    .align(Alignment.BottomCenter).offset(0.dp, EGO_LIFT_DP.dp),
            )
            photo != null -> Image(
                painterResource(photo),
                contentDescription = "xe $label",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(CAR_PHOTO_SCALE * OVERLAY_SCALE)
                    .align(Alignment.BottomCenter).offset(0.dp, EGO_LIFT_DP.dp),
            )
            else -> {
                // The vector keeps its proportions: its own length at the photo's scale, bottom centre.
                val len = vector.length * CAR_PHOTO_SCALE * OVERLAY_SCALE
                Canvas(Modifier.fillMaxSize()) {
                    drawCar(vector, cx = CAR_BOX_W / 2f, top = EGO_BOTTOM - len, bottom = EGO_BOTTOM)
                }
            }
        }
        // The plate on top, at 34sp so it reads from the driver's seat; long-press still edits it.
        Text(
            plate, color = plateInk, fontSize = 38.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, textAlign = TextAlign.Center,
            modifier = Modifier.offset(0.dp, 0.dp).size(Home.CAR.dp, 44.dp)
                .combinedClickable(onClick = {}, onLongClick = onEditPlate)
                .semantics { contentDescription = "biển tên xe" },
        )
        // The row of road signs, right under the speed cluster and above the car's head. No sign,
        // no row (the car keeps its place, nothing jumps).
        SignRow(signs, Modifier.offset(0.dp, 44.dp).size(Home.CAR.dp, 52.dp))
    }
}

/**
 * The row of road signs above the car: the posted limit first, then whatever else a source has.
 * Only signs with real data are in it, so no data means no row at all; more than fits scrolls
 * sideways instead of wrapping or shrinking.
 */
@Composable
private fun SignRow(signs: List<CarSign>, modifier: Modifier) {
    if (signs.isEmpty()) return
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        signs.forEach { sign ->
            // Half the row it used to be: the owner asked for the signs at half size, so the limit
            // sign is 52 dp (was 104) and the others 38 dp (was 76), gap 4 dp (was 8).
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

/** The top-down map inside the car box: 320 px wide, 190 tall, centred, under the sign row. */
private const val MAP_LEFT = 80f
private const val MAP_TOP = 100f
private const val MAP_W = 320f
private const val MAP_H = 190f

/** Own car: bottom edge here, lifted clear of the pane's rounding (380 px box, 1 px = 1 dp). */
private const val EGO_BOTTOM = 366f
private const val EGO_LIFT_DP = -12

/**
 * One blob's small metre label. Lazy, not an object-level val: a JVM unit test loads this file's
 * class and android.graphics.Paint is a stub there, so touching it at class init would fail tests.
 */
private var distancePaint: android.graphics.Paint? = null

private fun paintForDistance(): android.graphics.Paint =
    distancePaint ?: android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = android.graphics.Paint.Align.LEFT
    }.also { distancePaint = it }

/** Heading in degrees, 0 = moving straight ahead (up the pane), NaN-free: 0 when not moving. */
private fun headingDeg(vx: Float, vy: Float): Float {
    val speed = kotlin.math.hypot(vx, vy)
    if (speed < OverlayRenderer.ARROW_MIN_PX_PER_S) return 0f
    return Math.toDegrees(kotlin.math.atan2(vx.toDouble(), -vy.toDouble())).toFloat()
}

/**
 * The map: the detected lane's two bands, a soft planning line up the lane, then one silhouette per
 * object at its measured place. No warning text at all — position, size, shape and colour carry the
 * message, and the only number is the estimated distance in metres.
 */
private fun DrawScope.detectMap(frame: Frame?, panel: MapPanel) {
    val lane = frame?.lane?.let { mapLane(it, panel) }
    if (lane != null) {
        val ink = Color(OverlayRenderer.colorFor(lane.level))
        // A band, not a rule: filled and fading toward the far edge, so the pane reads as a road
        // going away instead of two rails lying flat.
        // At 320 px wide a metre is ~5 px, so the stripe needs its own floor to read at all.
        val band = (0.6f * panel.pxPerM).coerceAtLeast(3f)
        val steps = 6
        for (step in 0 until steps) {
            val t0 = step / steps.toFloat()
            val t1 = (step + 1) / steps.toFloat()
            val near = t0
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
        // The planned path: the lane's own centre line, a soft neutral ray. Not a detection — a
        // hint of where the car is about to go, so the objects can be read against it.
        drawLine(
            Color(0x59FFFFFF),
            Offset((lane.leftBottom + lane.rightBottom) / 2f, panel.bottom),
            Offset((lane.leftTop + lane.rightTop) / 2f, panel.top),
            2f,
        )
        // Drift is also a frame around the map, in the same colour: no chip carries it any more.
        if (lane.level != LaneLevel.GREEN) {
            drawRoundRect(
                ink, Offset(panel.left, panel.top), Size(panel.w, panel.h),
                CornerRadius(10f), style = Stroke(2f),
            )
        }
    }
    for (t in frame?.tracks.orEmpty()) {
        val blob = mapBlob(t.warning, panel) ?: continue
        // 0 at the far edge, 1 on the ego's own row: the depth cue for the silhouette's scale.
        val near = ((panel.bottom - blob.cy) / panel.h).coerceIn(0f, 1f)
        val speed = kotlin.math.hypot(t.vxPxPerS, t.vyPxPerS)
        drawBlob(blob, near, headingDeg(t.vxPxPerS, t.vyPxPerS), speed, t.hold)
    }
}

/**
 * One silhouette seen from above: shape carries the class, colour the warning level, the depth cue
 * shrinks it with distance, the heading turns it, and a fading hold keeps a one-frame miss from
 * blinking it out.
 */
private fun DrawScope.drawBlob(b: MapBlob, near: Float, headingDeg: Float, speedPxPerS: Float, hold: Float) {
    val ink = Color(OverlayRenderer.colorFor(b.level))
    val a = hold.coerceIn(0f, 1f)
    val scale = BLOB_FAR_SCALE + (1f - BLOB_FAR_SCALE) * near
    val w = (b.w * scale).coerceAtLeast(MIN_BLOB_PX / 2f)
    val h = (b.h * scale).coerceAtLeast(MIN_BLOB_PX / 2f)
    val body = ink.copy(alpha = (OverlayRenderer.BODY_ALPHA / 255f * 0.7f * a).coerceIn(0f, 1f))
    val edge = ink.copy(alpha = a)
    val edgeW = if (b.level == WarnLevel.RED) 2.5f else 1.5f
    val topLeft = Offset(b.cx - w / 2f, b.cy - h / 2f)
    withTransform({ rotate(headingDeg, Offset(b.cx, b.cy)) }) {
        when (b.objectClass) {
            // Shoulders first, head on top: the only class wider than it is long.
            ObjectClass.PEDESTRIAN -> {
                drawOval(body, Offset(b.cx - w, b.cy - h * 0.25f), Size(w * 2f, h * 0.8f))
                drawOval(edge, Offset(b.cx - w, b.cy - h * 0.25f), Size(w * 2f, h * 0.8f), style = Stroke(edgeW))
                drawCircle(edge, w / 2f, Offset(b.cx, b.cy))
            }
            // Two wheels and a tank: a bike from above is long and thin.
            ObjectClass.MOTORCYCLE -> {
                drawOval(body, topLeft, Size(w, h), style = Fill)
                drawCircle(edge, w * 0.34f, Offset(b.cx, b.cy - h * 0.32f), style = Stroke(edgeW))
                drawCircle(edge, w * 0.34f, Offset(b.cx, b.cy + h * 0.32f), style = Stroke(edgeW))
            }
            ObjectClass.CAR -> {
                drawRoundRect(body, topLeft, Size(w, h), CornerRadius(w * 0.3f))
                // A window band across the roof: the front of the car is no longer a guess.
                drawRect(
                    ink.copy(alpha = (0.45f * a).coerceIn(0f, 1f)),
                    Offset(topLeft.x + w * 0.14f, topLeft.y + h * 0.3f),
                    Size(w * 0.72f, h * 0.34f),
                )
                drawRoundRect(edge, topLeft, Size(w, h), CornerRadius(w * 0.3f), style = Stroke(edgeW))
            }
            // Truck: a narrower cab at the front (up), so the outline reads long, not round.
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
        // Danger (collision or blind spot) is a ring around it, never a label.
        if (b.danger) {
            drawCircle(edge, maxOf(w, h) / 2f + 5f, Offset(b.cx, b.cy), style = Stroke(2.5f))
        }
    }
    // The motion ray: centre out along the track's own velocity, length follows its speed. No
    // velocity (a still frame, or a box that just appeared) means no ray - never a made-up one.
    if (speedPxPerS >= OverlayRenderer.ARROW_MIN_PX_PER_S) {
        val rad = Math.toRadians(headingDeg.toDouble())
        val ux = kotlin.math.sin(rad).toFloat()
        val uy = -kotlin.math.cos(rad).toFloat()
        val len = (speedPxPerS * 0.06f).coerceAtMost(h * 1.5f + 12f)
        drawLine(edge, Offset(b.cx, b.cy), Offset(b.cx + ux * len, b.cy + uy * len), edgeW)
    }
    // The only number in the pane: estimated metres, small, just off the silhouette's shoulder.
    val d = b.distanceM
    if (d.isFinite() && d > 0f) {
        val paint = paintForDistance()
        paint.color = android.graphics.Color.argb(
            (255 * a).toInt().coerceIn(0, 255),
            (ink.red * 255).toInt().coerceIn(0, 255),
            (ink.green * 255).toInt().coerceIn(0, 255),
            (ink.blue * 255).toInt().coerceIn(0, 255),
        )
        paint.textSize = 11f
        drawContext.canvas.nativeCanvas.drawText(
            "~${d.roundToInt()}m", b.cx + w / 2f + 2f, b.cy - h / 2f - 1f, paint,
        )
    }
}

/**
 * Decode an imported model at bounds-derived subsampling, so a huge photo lands at the slot's scale
 * instead of OOM-killing the 4 GB unit. Null when the file is gone or is not a decodable image.
 */
private fun decodeModelFile(file: File): Bitmap? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val opts = BitmapFactory.Options().apply {
        inSampleSize = inSampleSizeFor(bounds.outWidth, bounds.outHeight)
    }
    return BitmapFactory.decodeFile(file.path, opts)
}

/**
 * A model with no photograph yet — VF5 today: tapered nose at the top, roof and rear window down the
 * middle, trunk, tail bar and bumper at the bottom, two rear wheels poking out each side.
 */
private fun DrawScope.drawCar(model: CarModel, cx: Float, top: Float, bottom: Float) {
    val w = model.width
    val len = bottom - top
    val l = cx - w / 2f
    val r = cx + w / 2f
    val corner = w * 0.16f

    // Ground shadow, then the two rear wheels so the body overlaps their inner half.
    drawOval(Color(0x66000000), Offset(cx - w * 0.62f, bottom - len * 0.02f), Size(w * 1.24f, len * 0.10f))
    val wheelW = w * 0.13f
    val wheelH = len * 0.16f
    val wheel = Color(0xFF0B0F15)
    drawRoundRect(wheel, Offset(l - wheelW * 0.5f, bottom - wheelH * 0.85f), Size(wheelW, wheelH), CornerRadius(wheelW * 0.45f))
    drawRoundRect(wheel, Offset(r - wheelW * 0.5f, bottom - wheelH * 0.85f), Size(wheelW, wheelH), CornerRadius(wheelW * 0.45f))

    // Body: narrower front edge that rounds out to full width at the shoulders.
    val noseHalf = w * 0.30f
    val shoulder = top + len * 0.16f
    val body = Path().apply {
        moveTo(cx - noseHalf, top)
        lineTo(cx + noseHalf, top)
        quadraticBezierTo(r, top, r, shoulder)
        lineTo(r, bottom - corner)
        quadraticBezierTo(r, bottom, r - corner, bottom)
        lineTo(l + corner, bottom)
        quadraticBezierTo(l, bottom, l, bottom - corner)
        lineTo(l, shoulder)
        quadraticBezierTo(l, top, cx - noseHalf, top)
        close()
    }
    drawPath(body, model.body)
    drawPath(body, model.trim, style = Stroke(2.5f))

    // Glass roof panel with a highlight line down its centre.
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

    // Rear window (kính sau), tapering up toward the roof.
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

    // Trunk crease, the tail-light bar and the bumper band at the tail.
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

/** Any drawn glyph in its own box; a plain Box+Canvas without touch handling. */
@Composable
private fun CarIcon(modifier: Modifier, draw: DrawScope.() -> Unit) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { draw() }
    }
}

// ---------------------------------------------------------------------- data

/** The two music tiles the owner asked for in the slots the FM and calendar tiles used. */
private val PINNED = listOf(
    "com.google.android.apps.youtube.music" to "YouTube Music",
    "com.apple.android.music" to "Apple Music",
)

private const val PREFS = "weather"
private const val KEY_LAST = "last"

/** When the cached reading was fetched; its age is what the card prints under a cached value. */
private const val KEY_AT = "last_at"

/**
 * The chunk whose `weather net=eperm` line was already written. The refresh runs every 15 minutes
 * and the cause is the same denial, so it is said once per chunk rather than once per attempt.
 */
private var lastEpermChunk: String? = null

/** Card visibility lives in its own small prefs file, read once at start and written on each tap. */
private const val WIDGET_PREFS = "widgets"
/** Where the column app is remembered. */
private const val WINDOW_PREFS = "windows"

/** Global immersive policy: every window on the panel hides the bars until a swipe. */
private const val POLICY_CONTROL = "policy_control"
private const val IMMERSIVE_ALL = "immersive.full=*"

/** The app that took the widget column, as `ComponentName.flattenToString()`. */
private const val PANE_APP = "pane_app"
private const val KEY_SHOW_MEDIA = "show_media"
private const val KEY_SHOW_CALENDAR = "show_calendar"

/** The centre pane's own prefs: car model, paint, plate text, and the 360 bubble's state and corner. */
private const val CAR_PREFS = "car"
private const val KEY_MODEL = "model_id"
private const val KEY_IMPORTED = "imported_models"
private const val KEY_CAR_COLOR = "car_color"
private const val KEY_PLATE = "plate"
private const val KEY_BUBBLE = "show_bubble"
private const val KEY_BUBBLE_X = "bubble_x"
private const val KEY_BUBBLE_Y = "bubble_y"
private const val BUBBLE = 56

/** Asked in one request: FINE alone is ignored on Android 12 unless COARSE is asked with it. */
private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/** The 360 camera app on the unit; opened from the bubble, never assumed to be installed. */
private const val CAM360 = "ivicar.cn.ivicaravm"

private const val WEATHER_LOG = "Za002Weather"

/** Đà Nẵng's centre: the weather card's coordinates when the unit reports no location at all. */
private val DANANG = 16.05 to 108.20

/** The FM radio. System app, so its activity is resolved rather than named. */
private const val RADIO_PACKAGE = "com.hcn.autoradio"

/** Vendor packages whose activity also gets `resolve=` and `exported=` in the open log. */
private val VENDOR_APP_PREFIXES = listOf("com.hcn.", "com.tmas.", "ivicar.")

/**
 * Activity-name fragments of the radio's skin / widget / config screens. The radio declares more
 * than one MAIN+LAUNCHER activity, and the first one is the widget picker the owner kept landing on.
 */
private val SKIN_ACTIVITIES = listOf("skin", "widget", "config", "setting")

/**
 * Which of a package's MAIN+LAUNCHER activities to open: the app's own screen, i.e. the first whose
 * class name is not a skin / widget / config screen. Falls back to the first when they all are, and
 * to null when the package has none. Pure, so the pick is pinned by a test instead of by a device.
 */
internal fun mainScreen(names: List<String>): String? =
    names.firstOrNull { name -> SKIN_ACTIVITIES.none { name.contains(it, ignoreCase = true) } }
        ?: names.firstOrNull()

private fun Context.widgetShown(key: String): Boolean =
    getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE).getBoolean(key, true)

private fun Context.setWidgetShown(key: String, shown: Boolean) {
    getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE).edit().putBoolean(key, shown).apply()
}

/**
 * The grid: installed pinned music tiles first, then every other installed app once. A pinned app
 * that is not installed is left out, so no tile can fail to launch.
 */
private fun Context.homeTiles(): List<AppEntry> =
    PINNED.mapNotNull { (pkg, label) -> pinnedTile(pkg, label).takeIf { it.component != null } } +
        installedApps().filter { entry -> PINNED.none { it.first == entry.packageName } }

/** A pinned tile: its launch intent and icon when installed, nothing when it is not. */
private fun Context.pinnedTile(pkg: String, label: String): AppEntry {
    val component = packageManager.getLaunchIntentForPackage(pkg)?.component
    val icon = component?.let { runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() }
    return AppEntry(pkg, label, component, icon)
}

/** Every launchable activity, one tile per package, sorted the way a Vietnamese user expects. */
private fun Context.installedApps(): List<AppEntry> {
    val pm = packageManager
    val collator = java.text.Collator.getInstance(Locale("vi", "VN"))
        .apply { strength = java.text.Collator.PRIMARY }
    val seen = HashSet<String>()
    return pm.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
    ).asSequence()
        .map { it.activityInfo }
        // A package that answers the launcher query twice still gets one tile.
        .filter { it.packageName != packageName && seen.add(it.packageName) }
        .map {
            AppEntry(
                it.packageName,
                it.loadLabel(pm).toString().ifBlank { it.packageName },
                ComponentName(it.packageName, it.name),
                it.loadIcon(pm),
            )
        }
        .sortedWith(compareBy(collator) { it.label })
        .toList()
        .oneTilePerApp()
}

/**
 * The same app installed under two package ids answers the launcher query twice with the same label
 * and icon; keep one tile so the grid never shows the pair as a duplicate.
 */
private fun List<AppEntry>.oneTilePerApp(): List<AppEntry> {
    val bitmaps = associateWith { entry ->
        entry.icon?.let { runCatching { it.toBitmap() }.getOrNull() }
    }
    val tiles = mutableListOf<AppEntry>()
    for (entry in this) {
        val icon = bitmaps[entry]
        val twin = tiles.any { kept -> kept.label == entry.label && icon != null && icon.sameAs(bitmaps[kept]) }
        if (!twin) tiles.add(entry)
    }
    return tiles
}

/**
 * The card's city label: the timezone names it, and an unknown zone is Đà Nẵng. The coordinates in
 * the request are the real fix when there is one (see [weatherFix]); this is only the label.
 */
private fun zoneCity(): String = when (TimeZone.getDefault().id) {
    "Asia/Bangkok" -> "Bangkok"
    "Asia/Singapore" -> "Singapore"
    "Asia/Tokyo" -> "Tokyo"
    "Asia/Seoul" -> "Seoul"
    "Asia/Shanghai", "Asia/Hong_Kong" -> "Thượng Hải"
    else -> "Đà Nẵng"
}

/**
 * A location for the weather card: one fresh fix from the network provider (or GPS if that fails),
 * then whatever the system last cached. Coarse permission is enough - a city block is plenty for a
 * weather card. Every refusal is logged and the caller falls back to Đà Nẵng's own coordinates.
 *
 * Returns the fix and where it came from (`gps`, `network`, `last`, `danang`), so a probe line can
 * say which source was used; [probe] is the app's own file log, since another uid (Termux) cannot
 * read this app's logcat.
 */
private suspend fun Context.weatherFix(probe: (String) -> Unit): Pair<Location?, String> {
    val manager = getSystemService(LocationManager::class.java)
    val coarse = hasCoarseLocation()
    val allowed = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .filter { provider -> runCatching { manager?.isProviderEnabled(provider) == true }.getOrDefault(false) }
        .joinToString(",")
    probe(
        weatherPermLine(
            coarse,
            hasFineLocation(),
            allowed.ifEmpty { "none" },
            runCatching { manager?.isLocationEnabled == true }.getOrDefault(false),
        ),
    )
    if (!coarse) {
        Log.w(WEATHER_LOG, "no ACCESS_COARSE_LOCATION, so the card uses Đà Nẵng's coordinates")
        return null to "danang"
    }
    if (manager == null) return null to "danang"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val executor = ContextCompat.getMainExecutor(this)
        for (provider in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            val fix = try {
                withTimeoutOrNull(6_000) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        manager.getCurrentLocation(provider, null, executor) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    }
                }
            } catch (e: SecurityException) {
                Log.w(WEATHER_LOG, "location fix refused on $provider", e)
                probe("refused $provider ${e.javaClass.name}: ${e.message}")
                null
            } catch (e: IllegalArgumentException) {
                null // The provider does not exist on this build; try the next one.
            }
            if (fix != null) {
                val latLon = "${"%.3f".format(fix.latitude)},${"%.3f".format(fix.longitude)}"
                probe("fix $provider $latLon")
                return fix to provider
            }
            Log.w(WEATHER_LOG, "no fix from $provider within 6s")
            probe("no fix from $provider within 6s")
        }
    }
    val last = try {
        manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
    } catch (e: SecurityException) {
        probe("refused lastKnown ${e.javaClass.name}: ${e.message}")
        null
    }
    if (last != null) probe("fix last ${"%.3f".format(last.latitude)},${"%.3f".format(last.longitude)}")
    return last to if (last == null) "danang" else "last"
}

/**
 * One Open-Meteo reading, formatted for the card. A failure is classified first: `EPERM` from the
 * ROM is the card's offline state (logged once per chunk, transports probed once), anything else
 * keeps the cache and is retried soon. Null reading + offline=false means "try again shortly".
 */
private suspend fun Context.fetchWeather(probe: (String) -> Unit): WeatherFetch {
    var url = ""
    val started = SystemClock.elapsedRealtime()
    return try {
        val city = zoneCity()
        val (fix, source) = weatherFix(probe)
        val lat = fix?.latitude ?: DANANG.first
        val lon = fix?.longitude ?: DANANG.second
        url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code"
        // The unit's rom hands this uid no active network (netdiag: active=none, tcp EPERM) while a
        // Termux shell on the same box reaches the API: ask for one and keep the answer in the log
        // (`net api`/`net req`). Ktor's engine hides Network.openConnection, so the request itself
        // goes over the default route - the probe is what says whether that route exists at all.
        wantedNetwork(probe)
        val reply = Http.call(url, log = probe)
        val body = reply.body?.takeIf { reply.status in 200..299 }
            ?: error("http status=${reply.status} failure=${reply.failure}")
        val current = JSONObject(body).getJSONObject("current")
        val vi = Locale("vi", "VN")
        val weather = Weather(
            city,
            sky(current.getInt("weather_code")),
            String.format(Locale.US, "%.0f°C", current.getDouble("temperature_2m")),
            String.format(vi, "%.1f%%", current.getDouble("relative_humidity_2m")),
            String.format(vi, "%.1f km/h", current.getDouble("wind_speed_10m")),
        )
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(
                KEY_LAST,
                JSONArray().put(city).put(weather.sky).put(weather.temp)
                    .put(weather.humidity).put(weather.wind).toString(),
            )
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
        Log.i(WEATHER_LOG, "weather from $source $lat,$lon: ${weather.temp} ${weather.sky}")
        probe(weatherOkLine(city, weather.temp, source, SystemClock.elapsedRealtime() - started))
        WeatherFetch(weather)
    } catch (e: Exception) {
        Log.w(WEATHER_LOG, "fetch failed: ${e.javaClass.name}: ${e.message}")
        probe(weatherFailLine(e, url))
        when (weatherError(e)) {
            WeatherError.EPERM -> {
                // A process that never got gid 3003 is refused every socket the same way, and the gid
                // is only assigned at process start: the honest state is "restart the app", not
                // "offline", and no retry can change it. Read once, use for both the log and the state.
                val noGid = !aidInet()
                // One line per 15-minute chunk: 29 identical lines per refresh is what this fixes.
                val chunk = logChunkName(java.time.Instant.now())
                if (lastEpermChunk != chunk) {
                    lastEpermChunk = chunk
                    probe(weatherOfflineLine(android.os.Process.myUid(), noGid))
                    if (!noGid) {
                        weatherTransports(probe)
                        probe(netInfo())
                    }
                }
                WeatherFetch(null, offline = !noGid, restart = noGid)
            }
            WeatherError.NETWORK, WeatherError.OTHER -> {
                probe(weatherViaFailLine("direct", e))
                probe(netInfo())
                WeatherFetch(null, offline = false)
            }
        }
    }
}

/**
 * The card when the ROM denies the app a socket and nothing is cached: no numbers at all, only the
 * state in the sky line. It is never mistaken for a reading because every metric stays empty.
 */
private val OFFLINE_CARD = Weather("", "Ngoại tuyến", "", "", "")

/**
 * The card when the process never got gid AID_INET: every socket is refused until the app starts
 * again, so the state says so instead of pretending the car is out of coverage. The gid is copied at
 * process fork, so nothing inside this process can change it; the card waits for the next launch.
 */
private val RESTART_CARD = Weather("", "Cần khởi động lại app", "", "", "")

/** The last good reading and its age, so a failed fetch keeps numbers instead of going blank. */
private fun Context.cachedWeather(): Weather? {
    val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val raw = prefs.getString(KEY_LAST, null) ?: return null
    val at = prefs.getLong(KEY_AT, 0L)
    return runCatching {
        val saved = JSONArray(raw)
        Weather(
            saved.getString(0), saved.getString(1), saved.getString(2),
            saved.getString(3), saved.getString(4),
            note = at.takeIf { it > 0 }?.let { cacheNote(System.currentTimeMillis() - it) },
        )
    }.getOrNull()
}

/** WMO weather code to the card's short Vietnamese description. */
private fun sky(code: Int): String = when (code) {
    1, 2 -> "Ít mây"
    3 -> "Có mây"
    45, 48 -> "Sương mù"
    51, 53, 55, 56, 57 -> "Mưa phùn"
    61, 63, 65, 66, 67, 80, 81, 82 -> "Mưa"
    71, 73, 75, 77, 85, 86 -> "Tuyết"
    95, 96, 99 -> "Giông"
    else -> "Trời quang"
}
