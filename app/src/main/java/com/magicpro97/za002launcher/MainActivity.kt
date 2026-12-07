package com.magicpro97.za002launcher

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One launcher activity with its icon already decoded. */
private class AppEntry(val component: ComponentName, val label: String, val icon: Drawable)

/** One of the 7 fixed dock slots; null component means the slot is empty. */
private class Slot(val component: ComponentName?, val label: String, val icon: Drawable?)

private val White = Color(0xFFF2FAFF)
private val Dim = Color(0xFFB6C2CF)

/** Reference geometry of the sa205 Home, straight from the mdpi-1600x720 dimens (dp == px). */
private object G {
    const val W = 1600
    const val H = 720
    const val STATUS = 60
    const val TIME_X = 27; const val TIME_Y = 90; const val TIME_W = 754; const val TIME_H = 100
    const val MEDIA_Y = 214; const val MEDIA_W = 754; const val MEDIA_H = 128
    const val LOGO_Y = 366; const val LOGO_W = 754; const val LOGO_H = 128
    const val NAVI_X = 873; const val NAVI_Y = 90; const val NAVI_W = 700; const val NAVI_H = 404
    const val APPS_X = 27; const val APPS_Y = 518; const val APPS_W = 1278; const val APPS_H = 170
    const val CELL_W = 157
    const val ALLAPPS_RIGHT = 1265; const val ALLAPPS_W = 103
    const val SWITCH_X = 1473; const val SWITCH_Y = 518; const val SWITCH_W = 100; const val SWITCH_H = 60
}

/**
 * Home screen for the TMAS ZA002 cluster (1600x720, mdpi), built with Compose.
 *
 * The skin that actually runs on the unit is com.hcn.auto.theme.sa205
 * (persist.sys.launcher.theme.pkg), and its MainLayout.getLayoutResId() is R.layout.layout_main.
 * Every rect below is that layout's mdpi-1600x720 dimen value, used as dp 1:1 - not a scale of
 * the 1280x720 design - with the panel size read from getRealMetrics.
 */
class MainActivity : AppCompatActivity() {

    private var slots by mutableStateOf<List<Slot>>(emptyList())
    private var windowOn by mutableStateOf(false)

    /** Slots live where the skin keeps them: SPUtils("app_list"), one entry per slot. */
    private val prefs by lazy { getSharedPreferences("app_list", Context.MODE_PRIVATE) }

    private val removedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            slots = resolveSlots()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // android-edge-to-edge: enableEdgeToEdge() owns the decor-fits flags; the panel then
        // hides the bars outright because it is a fixed 1600x720 dashboard.
        enableEdgeToEdge()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        slots = resolveSlots()
        ContextCompat.registerReceiver(
            this, removedReceiver, IntentFilter(Intent.ACTION_PACKAGE_REMOVED).apply {
                addDataScheme("package")
            }, ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setContent {
            val clock by produceState("--:--" to "--") {
                val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
                val dateFmt = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US)
                val dayFmt = DateTimeFormatter.ofPattern("EEEE", Locale("vi", "VN"))
                while (true) {
                    val now = LocalDateTime.now()
                    value = now.format(timeFmt) to "${now.format(dateFmt)}  ${now.format(dayFmt)}"
                    delay(1000)
                }
            }

            Home(
                clock = clock,
                slots = slots,
                windowOn = windowOn,
                onToggleWindow = { windowOn = !windowOn },
                onLaunch = ::launch,
                onAssign = { index, entry ->
                    prefs.edit()
                        .putString("slot$index", "${entry.component.packageName}/${entry.component.className}")
                        .apply()
                    slots = resolveSlots()
                },
                onMediaKey = ::mediaKey,
                onPackage = ::openPackage,
                onMaps = ::openMaps,
            )
        }
    }

    override fun onDestroy() {
        unregisterReceiver(removedReceiver)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- layout_main (sa205)

    @Composable
    private fun Home(
        clock: Pair<String, String>,
        slots: List<Slot>,
        windowOn: Boolean,
        onToggleWindow: () -> Unit,
        onLaunch: (ComponentName) -> Unit,
        onAssign: (Int, AppEntry) -> Unit,
        onMediaKey: (Int) -> Unit,
        onPackage: (String, String) -> Unit,
        onMaps: () -> Unit,
    ) {
        var pickSlot by remember { mutableStateOf<Int?>(null) }
        var pickApp by remember { mutableStateOf(false) }
        var pickWindow by remember { mutableStateOf(false) }

        Box(Modifier.fillMaxSize()) {
            Image(
                painterResource(R.drawable.car_home_wallpaper), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
            )
            TimeCard(clock, Modifier.at(G.TIME_X, G.TIME_Y, G.TIME_W, G.TIME_H))
            MediaCard(onMediaKey, Modifier.at(G.TIME_X, G.MEDIA_Y, G.MEDIA_W, G.MEDIA_H))
            LogoCard(Modifier.at(G.TIME_X, G.LOGO_Y, G.LOGO_W, G.LOGO_H))
            NaviCard(onClick = { pickWindow = true }, Modifier.at(G.NAVI_X, G.NAVI_Y, G.NAVI_W, G.NAVI_H))
            AppStrip(
                slots = slots,
                onLaunch = onLaunch,
                onLongPress = { pickSlot = it },
                modifier = Modifier.at(G.APPS_X, G.APPS_Y, G.APPS_W, G.APPS_H),
            )
            AllAppsButton(
                onClick = { pickApp = true },
                modifier = Modifier.at(G.ALLAPPS_RIGHT - G.ALLAPPS_W, G.APPS_Y, G.ALLAPPS_W, G.APPS_H),
            )
            SwitchCard(windowOn, onToggleWindow, Modifier.at(G.SWITCH_X, G.SWITCH_Y, G.SWITCH_W, G.SWITCH_H))
        }

        if (pickApp) {
            AppPicker(allApps(), onPick = { onLaunch(it.component) }, onClose = { pickApp = false })
        }
        pickSlot?.let { index ->
            val taken = slots.mapNotNull { it.component }
            AppPicker(
                apps = allApps().filterNot { it.component in taken },
                onPick = { entry -> onAssign(index, entry); pickSlot = null },
                onClose = { pickSlot = null },
            )
        }
        if (pickWindow) {
            WindowPicker(onMaps, onPackage) { pickWindow = false }
        }
        BackHandler(enabled = pickApp || pickSlot != null || pickWindow) {
            pickApp = false; pickSlot = null; pickWindow = false
        }
    }

    /** Compose Preview for the migrated screen (migration skill step 7). */
    @Preview(name = "sa205 Home 1600x720", widthDp = 1600, heightDp = 720, showBackground = true)
    @Composable
    private fun HomePreview() {
        Home(
            clock = "18:20" to "2026/12/07  Thứ Hai",
            slots = List(7) { Slot(null, "", null) },
            windowOn = false,
            onToggleWindow = {},
            onLaunch = {},
            onAssign = { _, _ -> },
            onMediaKey = {},
            onPackage = { _, _ -> },
            onMaps = {},
        )
    }

    private fun Modifier.at(x: Int, y: Int, w: Int, h: Int) =
        this.offset(x.dp, y.dp).size(w.dp, h.dp)

    /** sa205_card_time: hh:mm 90sp + yyyy/MM/dd and weekday 26sp. */
    @Composable
    private fun TimeCard(clock: Pair<String, String>, modifier: Modifier) {
        Box(modifier.semantics { contentDescription = "card:time" }) {
            Image(
                painterResource(R.drawable.sa205_time_bg_n), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
            )
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(40.dp))
                Text(
                    clock.first, color = White, fontSize = 90.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(40.dp))
                Text(clock.second, color = White, fontSize = 26.sp, maxLines = 1)
            }
        }
    }

    /** sa205_card_media: cover 110, title/artist 20sp, progress 500x6, pre/play/next 60. */
    @Composable
    private fun MediaCard(onMediaKey: (Int) -> Unit, modifier: Modifier) {
        Box(modifier.semantics { contentDescription = "card:media" }) {
            Image(
                painterResource(R.drawable.sa205_media_bg_n), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
            )
            Row(
                Modifier.fillMaxSize().padding(horizontal = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painterResource(R.drawable.sa205_icon_media_cover_n), null,
                    Modifier.size(110.dp)
                )
                Column(Modifier.padding(start = 44.dp).widthIn(max = 500.dp)) {
                    // ponytail: no media session is wired to the vendor player yet, so the
                    // metadata slot stays honest instead of inventing a track.
                    Text(
                        "--", color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text("--", color = Dim, fontSize = 20.sp, maxLines = 1)
                    Box(
                        Modifier.padding(top = 4.dp).width(500.dp).height(6.dp)
                            .background(Color(0x33FFFFFF), RoundedCornerShape(3.dp))
                    ) {
                        Image(
                            painterResource(R.drawable.sa205_progress_n), null,
                            Modifier.fillMaxWidth(0f), contentScale = ContentScale.FillBounds
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MediaButton(R.drawable.sa205_icon_pre_n, "Bài trước") {
                        onMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    }
                    Spacer(Modifier.width(16.dp))
                    MediaButton(R.drawable.sa205_icon_play_n, "Phát / tạm dừng") {
                        onMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    }
                    Spacer(Modifier.width(16.dp))
                    MediaButton(R.drawable.sa205_icon_next_n, "Bài sau") {
                        onMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                    }
                }
            }
        }
    }

    @Composable
    private fun MediaButton(icon: Int, label: String, onClick: () -> Unit) {
        Box(Modifier.size(60.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Image(painterResource(icon), label, Modifier.size(60.dp))
        }
    }

    /** sa205_card_logo: background art only. */
    @Composable
    private fun LogoCard(modifier: Modifier) {
        Box(modifier.semantics { contentDescription = "card:logo" }) {
            Image(
                painterResource(R.drawable.sa205_logo_bg_n), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
            )
        }
    }

    /**
     * sa205_card_navi: bg art + a 586x323 freeform ImageView that the skin fills at runtime with
     * a window snapshot. There is no static source for it in the APK, so the card shows the art
     * only and the tap opens the window picker, as BaseNavigationCard does.
     */
    @Composable
    private fun NaviCard(onClick: () -> Unit, modifier: Modifier) {
        Box(modifier.semantics { contentDescription = "card:navi" }.clickable(onClick = onClick)) {
            Image(
                painterResource(R.drawable.sa205_navi_bg_n), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
            )
        }
    }

    /** sa205_card_dock_override: 7 fixed slots, 157 wide, icon 90 + name 24sp. */
    @Composable
    @OptIn(ExperimentalFoundationApi::class)
    private fun AppStrip(
        slots: List<Slot>,
        onLaunch: (ComponentName) -> Unit,
        onLongPress: (Int) -> Unit,
        modifier: Modifier,
    ) {
        Box(modifier.semantics { contentDescription = "card:apps" }) {
            Image(
                painterResource(R.drawable.sa205_apps_bg), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
            )
            Row(Modifier.fillMaxSize().padding(start = 10.dp, top = 20.dp)) {
                slots.forEachIndexed { index, slot ->
                    Column(
                        Modifier.width(G.CELL_W.dp).fillMaxHeight()
                            .semantics { contentDescription = "slot:$index" }
                            .combinedClickable(
                                onClick = { slot.component?.let(onLaunch) },
                                onLongClick = { onLongPress(index) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val icon = slot.icon
                        if (icon == null) {
                            Image(
                                painterResource(R.drawable.icon_background_o), null,
                                Modifier.size(90.dp)
                            )
                        } else {
                            val bitmap = remember(slot) { icon.toBitmap().asImageBitmap() }
                            Image(bitmap, slot.label, Modifier.size(90.dp))
                        }
                        Text(
                            slot.label, color = White, fontSize = 24.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 15.dp).width(150.dp),
                        )
                    }
                }
            }
        }
    }

    /** sa205_card_apps: 90x90 button + label, right edge at app container end - 40. */
    @Composable
    private fun AllAppsButton(onClick: () -> Unit, modifier: Modifier) {
        Column(
            modifier.semantics { contentDescription = "card:allapps" }.clickable(onClick = onClick),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.sa205_icon_apps_n), "Tất cả ứng dụng", Modifier.size(90.dp))
            Text(
                "Ứng dụng", color = White, fontSize = 24.sp, maxLines = 1,
                modifier = Modifier.padding(top = 15.dp),
            )
        }
    }

    /** sa205_card_switch: 100x60 toggle + "Window" label. */
    @Composable
    private fun SwitchCard(on: Boolean, onToggle: () -> Unit, modifier: Modifier) {
        Column(
            modifier.semantics { contentDescription = "card:switch" }.clickable(onClick = onToggle),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painterResource(if (on) R.drawable.sa205_switch_on else R.drawable.sa205_switch_off),
                if (on) "Window bật" else "Window tắt",
                Modifier.size(G.SWITCH_W.dp, G.SWITCH_H.dp),
            )
            Text("Window", color = White, fontSize = 24.sp, maxLines = 1)
        }
    }

    // ---------------------------------------------------------------- dialogs

    /** sa205_card_dialog: 506x207 pop box with the three window sources. */
    @Composable
    private fun WindowPicker(onMaps: () -> Unit, onPackage: (String, String) -> Unit, onClose: () -> Unit) {
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(Modifier.size(506.dp, 207.dp)) {
                Image(
                    painterResource(R.drawable.sa205_pop_box_bg), null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
                )
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WindowButton(R.drawable.sa205_window_icon_navi_n, "Bản đồ") { onMaps(); onClose() }
                    WindowButton(R.drawable.sa205_window_icon_dvr_n, "Camera hành trình") {
                        onPackage("com.hcn.dvr", "Camera hành trình"); onClose()
                    }
                    WindowButton(R.drawable.sa205_window_icon_video_n, "Video") {
                        onPackage("com.google.android.youtube", "YouTube"); onClose()
                    }
                }
            }
        }
    }

    @Composable
    private fun WindowButton(icon: Int, label: String, onClick: () -> Unit) {
        Column(
            Modifier.clickable(onClick = onClick),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(icon), label, Modifier.size(126.dp))
            Text(label, color = White, fontSize = 16.sp, maxLines = 1)
        }
    }

    /** Single-choice list of installed apps, used both to assign a slot and to launch one. */
    @Composable
    private fun AppPicker(
        apps: List<AppEntry>,
        onPick: (AppEntry) -> Unit,
        onClose: () -> Unit,
    ) {
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Column(
                Modifier.size(506.dp, 500.dp)
                    .background(Color(0xEE0B1A26), RoundedCornerShape(16.dp))
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Chọn ứng dụng", color = White, fontSize = 22.sp)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "✕", color = Dim, fontSize = 20.sp,
                        modifier = Modifier.clickable(onClick = onClose).padding(12.dp),
                    )
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp)) {
                    items(apps, key = { it.component.flattenToString() }) { entry ->
                        val bitmap = remember(entry) { entry.icon.toBitmap().asImageBitmap() }
                        Row(
                            Modifier.fillMaxWidth().height(60.dp)
                                .clickable { onPick(entry); onClose() },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(bitmap, entry.label, Modifier.size(44.dp))
                            Text(
                                entry.label, color = White, fontSize = 20.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- data

    private fun allApps(): List<AppEntry> = installedApps(this)

    private fun resolveSlots(): List<Slot> {
        val pm = packageManager
        return (0 until SLOTS).map { i ->
            val stored = prefs.getString("slot$i", DEFAULT_SLOTS[i]) ?: DEFAULT_SLOTS[i]
            val component = parseComponent(stored)
            val info = component?.let {
                pm.resolveActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it), 0
                )
            }
            if (component == null || info == null) Slot(null, "", null)
            else Slot(component, info.loadLabel(pm).toString(), info.loadIcon(pm))
        }
    }

    private fun parseComponent(value: String): ComponentName? {
        if (value.isBlank() || !value.contains('/')) return null
        val pkg = value.substringBefore('/')
        val cls = value.substringAfter('/')
        return ComponentName(pkg, if (cls.startsWith(".")) pkg + cls else cls)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun mediaKey(code: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun openMaps() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")))
        } catch (e: ActivityNotFoundException) {
            toast("Không mở được Google Maps")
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

    private companion object {
        const val SLOTS = 7

        /** sa205 AppCard defaults; an empty string is an empty slot. */
        val DEFAULT_SLOTS = listOf(
            "com.hcn.autoradio/com.hcn.autoradio.RadioMain",
            "com.hcn.AutoMediaPlayer/com.hcn.AutoMediaPlayer.MusicPlayerUiActivity",
            "com.autochips.bluetooth/com.autochips.bluetooth.MainBluetoothActivity",
            "com.google.android.apps.maps/com.google.android.maps.MapsActivity",
            "com.autochips.bluetooth/com.autochips.bluetooth.BtMusicActivity",
            "com.hcn.AutoMediaPlayer/com.hcn.AutoMediaPlayer.VideoPlayerUiActivity",
            "com.android.settings/com.android.settings.Settings",
        )

        fun installedApps(context: Context): List<AppEntry> {
            val pm = context.packageManager
            val collator = java.text.Collator.getInstance(Locale("vi", "VN"))
                .apply { strength = java.text.Collator.PRIMARY }
            return pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
            ).asSequence()
                .filter { it.activityInfo.packageName != context.packageName }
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
    }
}
