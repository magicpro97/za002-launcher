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
import android.graphics.Rect
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.ScreenCaptureService
import com.magicpro97.za002launcher.detect.launcherWindowLine
import com.magicpro97.za002launcher.ui.HomeActions
import com.magicpro97.za002launcher.ui.HomeEvent
import com.magicpro97.za002launcher.ui.HomeScreen
import com.magicpro97.za002launcher.ui.HomeViewModel
import com.magicpro97.za002launcher.ui.Rail
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Thin Android Activity host for the TMAS ZA002 launcher (1600x720, Android 10+).
 *
 * Follows Android's Guide to App Architecture with compile-time Hilt DI: all state, vehicle
 * signals, weather polling, and DataStore preferences live in [HomeViewModel] and injected
 * repositories. This Activity owns only window chrome, pane Intent launches, and lifecycle hooks.
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject lateinit var appLog: AppLog
    @Inject lateinit var appGrid: AppGridRepository

    private val viewModel: HomeViewModel by viewModels()

    private val isNight by lazy { resources.getBoolean(R.bool.launcher_night) }

    /** True while a pane this launcher started is still up; the home sends `stop` when it is not. */
    private var paneUp = false

    /** True while an app was launched into a PiP pane (PiP keeps launcher window focus active). */
    private var pipActive = false

    /** Screen-px rect of the freeform/PiP window the pane opened in; null until one is launched. */
    private var paneRect: Rect? = null

    /** Prevents spamming `cap idle` on every resume before MediaProjection consent is granted. */
    private var capIdleLogged = false

    private val projectionConsent = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            DetectGate.consent = data
            DetectGate.setEnabled(this, true)
            appLog.writeProbe("cap consent granted trigger=home")
            startCapture("home")
        } else {
            appLog.writeProbe("cap consent denied trigger=home code=${result.resultCode}")
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            viewModel.refreshTiles()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyStatusBar()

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

        syncLocationPermissions()
        appLog.writeProbe(
            paneFeatureLine(
                packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT),
                packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS),
            ),
        )
        logPipCapability(this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is HomeEvent.Toast -> toast(event.message)
                        is HomeEvent.LaunchPane -> launchPane(event.component, event.from)
                    }
                }
            }
        }

        setContent {
            val askLocation = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { syncLocationPermissions() }

            LaunchedEffect(Unit) {
                if (!hasCoarseLocation()) askLocation.launch(LOCATION_PERMISSIONS)
            }

            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val actions = remember(viewModel) {
                HomeActions(
                    onRail = ::rail,
                    onTile = ::openTile,
                    onMedia = ::mediaKey,
                    onVolume = ::volume,
                    onGrantMedia = ::openNotificationSettings,
                    onOpenTimeSettings = ::openTimeSettings,
                    onOpenCalendar = ::openCalendar,
                    onRefreshAir = { appLog.writeProbe("air refresh ${openVendorCanScreen(this)}") },
                    onRequestLocation = { askLocation.launch(LOCATION_PERMISSIONS) },
                    onToggleMedia = viewModel::toggleMedia,
                    onToggleCalendar = viewModel::toggleCalendar,
                    onModel = viewModel::selectModel,
                    onColor = viewModel::selectColor,
                    onPlate = viewModel::savePlate,
                    onToggleBubble = viewModel::toggleBubble,
                    onToggleAdas = ::toggleAdas,
                    onBubbleMove = viewModel::moveBubble,
                    onOpen360 = viewModel::open360,
                    onImportModel = viewModel::importModel,
                    onDeleteModel = viewModel::deleteImportedModel,
                    decodeModelFile = viewModel::decodeModelBitmap,
                )
            }

            Za002Theme(darkTheme = isNight) {
                HomeScreen(
                    state = uiState,
                    clockFlow = viewModel.clock,
                    actions = actions,
                )
            }
        }

        if (savedInstanceState == null) {
            window.decorView.post { viewModel.restorePaneApp(freeformAvailable()) }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onForegroundStart()
    }

    override fun onResume() {
        super.onResume()
        applyStatusBar()
        syncLocationPermissions()
        if (!paneUp) {
            vendorFreeform("stop")
            LauncherWindow.appPane = null
            appLog.writeProbe(launcherWindowLine("resume-home", null))
        }
        LauncherWindow.visible = true
        appLog.writeProbe(launcherWindowLine("foreground", LauncherWindow.appPane))
        when {
            !DetectGate.enabled(this) -> Unit
            DetectGate.consent == null -> if (!capIdleLogged) {
                capIdleLogged = true
                appLog.writeProbe("cap idle reason=no-consent enabled=true")
            }
            !DetectGate.live -> startCapture("resume")
        }
    }

    override fun onPause() {
        LauncherWindow.visible = false
        appLog.writeProbe(launcherWindowLine("hidden", LauncherWindow.appPane))
        super.onPause()
    }

    override fun onStop() {
        viewModel.onForegroundStop()
        super.onStop()
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyStatusBar()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        viewModel.onColumnTakenChanged(!hasFocus)
        if (hasFocus) {
            if (!pipActive) {
                paneUp = false
                LauncherWindow.appPane = null
                appLog.writeProbe(launcherWindowLine("focus-home", null))
            } else {
                paneRect?.let {
                    LauncherWindow.appPane = Rect(it)
                    appLog.writeProbe(launcherWindowLine("focus-pip", LauncherWindow.appPane))
                }
            }
            applyStatusBar()
        } else if (paneUp) {
            paneRect?.let {
                LauncherWindow.appPane = Rect(it)
                appLog.writeProbe(launcherWindowLine("pane", LauncherWindow.appPane))
            }
        }
    }

    private fun syncLocationPermissions() {
        viewModel.onLocationPermissionsChanged(
            coarse = hasCoarseLocation(),
            fine = hasFineLocation(),
        )
    }

    private fun applyStatusBar() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        try {
            if (Settings.Global.getString(contentResolver, POLICY_CONTROL) != IMMERSIVE_ALL) {
                Settings.Global.putString(contentResolver, POLICY_CONTROL, IMMERSIVE_ALL)
            }
        } catch (_: Throwable) {
            // Non-system installs cannot write global policy_control.
        }
        @Suppress("DEPRECATION")
        window.isStatusBarContrastEnforced = false
    }

    private fun rail(item: Rail) {
        when (item) {
            Rail.SOUND -> openPackage("com.hcn.autoeq", "hiệu ứng âm thanh")
            Rail.SETTINGS -> try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                toast("Không mở được cài đặt")
            }
            Rail.GRID -> {
                pipActive = false
                paneUp = false
                LauncherWindow.appPane = null
                viewModel.refreshTiles()
            }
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
        if (viewModel.controlMedia(code)) return
        val am = getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            toast("Không mở được cài đặt quyền đọc nhạc")
        }
    }

    private fun startNavigation() {
        val component = appGrid.findNavigationComponent()
        if (component != null) {
            launchPane(component, "rail")
        } else {
            toast("Không mở được ứng dụng bản đồ")
        }
    }

    private fun openTimeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            toast("Không mở được cài đặt ngày giờ")
        }
    }

    private fun openCalendar() {
        val component = appGrid.findCalendarComponent()
        if (component == null) openTimeSettings() else launchPane(component, "widget")
    }

    private fun openTile(entry: AppEntry) {
        val component = entry.component
        if (component == null) {
            toast("Chưa cài ${entry.label}")
            return
        }
        launchPane(component, "list")
    }

    private fun openPackage(pkg: String, label: String) {
        val info = appGrid.mainActivity(pkg)
        if (info == null) {
            toast("Chưa cài $label")
            return
        }
        launchPane(ComponentName(info.packageName, info.name), "rail")
    }

    private fun openRadio() {
        val info = appGrid.mainActivity(DefaultAppGridRepository.RADIO_PACKAGE)
        if (info == null) {
            toast("Chưa cài Radio")
            return
        }
        Log.i(CAR_LOG, "radio -> ${info.packageName}/${info.name}")
        launchPane(ComponentName(info.packageName, info.name), "rail")
    }

    private fun captionPx(): Int = runCatching {
        resources.getDimensionPixelSize(
            resources.getIdentifier("status_bar_height", "dimen", "android"),
        )
    }.getOrDefault(0)

    private fun freeformAvailable(): Boolean = freeformOn(this) && hasLaunchWindowingMode()

    private fun launchPane(component: ComponentName, from: String) {
        appLog.writeProbe(paneTapLine(component.packageName, component.className, from))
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

    private fun paneRect(from: String, component: ComponentName): Rect {
        val density = resources.displayMetrics.density
        return when (from) {
            "widget" -> {
                viewModel.rememberPaneApp(component)
                val caption = captionPx()
                val column = columnBounds(density)
                Rect(column.left, column.top, column.right, column.bottom - caption)
            }
            else -> paneBounds(density)
        }
    }

    private fun openPip(component: ComponentName, from: String, bounds: Rect) {
        val (options, verdict) = paneOptions(bounds, WINDOWING_MODE_PINNED)
        if (verdict != "ok") {
            appLog.writeProbe(paneModeLine("fullscreen", "pip $verdict", bounds.left, bounds.top, bounds.right, bounds.bottom))
            return openFullScreen(component, from, "pip $verdict")
        }
        appLog.writeProbe(paneModeLine("pip", verdict, bounds.left, bounds.top, bounds.right, bounds.bottom))
        if (startOpen(component, from, options, pane = false) != "ok") {
            openFullScreen(component, from, "pip start failed")
        } else {
            pipActive = true
            paneUp = true
            paneRect = bounds
            LauncherWindow.appPane = Rect(bounds)
            appLog.writeProbe(launcherWindowLine("pip-pane", LauncherWindow.appPane))
        }
    }

    private fun startPane(component: ComponentName, from: String, bounds: Rect): Boolean {
        val (options, verdict) = paneOptions(bounds, WINDOWING_MODE_FREEFORM)
        appLog.writeProbe(paneModeLine("freeform", verdict, bounds.left, bounds.top, bounds.right, bounds.bottom))
        vendorFreeform("start")
        if (startOpen(component, from, options, pane = true) != "ok") return false
        vendorFreeform("move")
        pipActive = false
        paneUp = true
        paneRect = bounds
        if (!hasWindowFocus()) {
            LauncherWindow.appPane = Rect(bounds)
            appLog.writeProbe(launcherWindowLine("pane", LauncherWindow.appPane))
        }
        return true
    }

    private fun paneOptions(bounds: Rect, windowingMode: Int): Pair<Bundle?, String> {
        val options = runCatching {
            ActivityOptions.makeCustomAnimation(this, 0, 0).apply { setLaunchBounds(bounds) }
        }.getOrNull() ?: return null to "no options"
        val verdict = options.applyPaneMode(windowingMode)
        return options.toBundle() to verdict
    }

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

    private fun vendorFreeform(step: String) {
        appLog.writeProbe(paneBcastLine(step))
        sendBroadcast(Intent("action.hcn.launcher.freeform.$step"))
    }

    private fun openFullScreen(component: ComponentName, from: String, why: String) {
        pipActive = false
        paneUp = false
        LauncherWindow.appPane = null
        appLog.writeProbe(paneFallbackLine("$from $why"))
        startOpen(component, from, options = null, pane = false)
    }

    private fun startOpen(component: ComponentName, from: String, options: Bundle?, pane: Boolean): String {
        val intent = launcherIntent(component).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or (if (pane) Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT else 0),
        )
        val outcome = try {
            startActivity(intent, options)
            "ok"
        } catch (e: Throwable) {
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

    private fun toggleAdas() {
        if (DetectGate.live) {
            DetectGate.setEnabled(this, false)
            startService(
                Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_STOP)
                    .putExtra(ScreenCaptureService.EXTRA_WHY, "owner")
                    .putExtra(ScreenCaptureService.EXTRA_TRIGGER, "home"),
            )
            toast("Đã tắt nhận diện ADAS")
            return
        }
        if (DetectGate.consent != null) {
            DetectGate.setEnabled(this, true)
            startCapture("home")
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        val capture = manager?.createScreenCaptureIntent()
        if (capture == null) {
            appLog.writeProbe("cap no MediaProjectionManager trigger=home")
            toast("Thiết bị không hỗ trợ ghi hình màn hình")
            return
        }
        projectionConsent.launch(capture)
    }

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

    private companion object {
        const val PANE_FOCUS_MS = 1_200L
        const val PANE_TRIES = 2
        const val POLICY_CONTROL = "policy_control"
        const val IMMERSIVE_ALL = "immersive.full=*"
        val LOCATION_PERMISSIONS = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val VENDOR_APP_PREFIXES = listOf("com.hcn.", "com.tmas.", "ivicar.")
    }
}

private val SKIN_ACTIVITIES = listOf("skin", "widget", "config", "setting")

/**
 * Which of a package's MAIN+LAUNCHER activities to open: the app's own screen, i.e. the first whose
 * class name is not a skin / widget / config screen.
 */
internal fun mainScreen(names: List<String>): String? =
    names.firstOrNull { name -> SKIN_ACTIVITIES.none { name.contains(it, ignoreCase = true) } }
        ?: names.firstOrNull()
