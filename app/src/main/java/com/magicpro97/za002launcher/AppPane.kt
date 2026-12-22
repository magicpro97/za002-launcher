package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.CAR_SETTINGS_PACKAGE
import com.magicpro97.za002launcher.domain.Home
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import kotlin.math.roundToInt

/** `WindowConfiguration.WINDOWING_MODE_FREEFORM`, @hide on the SDK stubs. */
internal const val WINDOWING_MODE_FREEFORM = 5

/** `WindowConfiguration.WINDOWING_MODE_PINNED`, @hide: the mode a Picture-in-Picture window lives in. */
internal const val WINDOWING_MODE_PINNED = 2

/**
 * `ActivityInfo.FLAG_SUPPORTS_PICTURE_IN_PICTURE`: the app said `android:supportsPictureInPicture`.
 * The platform stubs hide the constant, so it is measured: on emulator-5554 (API 33) this app's PiP
 * activity reports flags 0x410200 and com.android.settings (no PiP) 0x310200 - the differing bit.
 */
internal const val FLAG_SUPPORTS_PICTURE_IN_PICTURE = 0x00400000

/**
 * Asks [options] for `windowingMode` through the @hide `setLaunchWindowingMode`, the half a
 * bounds-only launch is missing: some images ignore `setLaunchBounds` unless the mode is named too
 * and the app then opens full screen. The setter is @hide, so it is reflected; the verdict is
 * returned verbatim for the probe log.
 */
internal fun ActivityOptions.applyPaneMode(windowingMode: Int): String = runCatching {
    ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
        .invoke(this, windowingMode)
    "ok"
}.getOrElse { "none ${it.javaClass.simpleName}" }

/** The `pane mode=` name for [windowingMode]. */
internal fun paneModeName(windowingMode: Int): String =
    if (windowingMode == WINDOWING_MODE_PINNED) "pip" else "freeform"

/** Whether this image still has the @hide `setLaunchWindowingMode` a bounds-only pane needs. */
internal fun hasLaunchWindowingMode(): Boolean = runCatching {
    ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
}.isSuccess

/**
 * Freeform is a global switch. The launcher asks for WRITE_SECURE_SETTINGS so it can flip the
 * switch itself instead of asking the owner for adb, but a normal install is refused and then the
 * read-back stays 0 - which is exactly what the unit reports (`ro.build.characteristics=default`,
 * no `android.software.freeform_window_management`).
 *
 * ponytail: runtime write, no recovery if a ROM drops freeform from config_freeformWindows; that
 * case still reads back 0 and the caller falls back to the PiP window or full screen.
 */
internal fun freeformOn(context: Context): Boolean = runCatching {
    // The pair the stock launcher sets together: without it an app that is not resizable ignores
    // the bounds and opens full screen.
    for (key in arrayOf("enable_freeform_support", "force_resizable_activities")) {
        if (Settings.Global.getInt(context.contentResolver, key, 0) == 0) {
            Settings.Global.putInt(context.contentResolver, key, 1)
        }
    }
    Settings.Global.getInt(context.contentResolver, "enable_freeform_support", 0) != 0
}.getOrDefault(false)

/** Target column slot on the 1600×720 home screen where a floating pane app can open. */
enum class PaneSlot {
    /** Column 1 (left of center car pane, beside left rail). */
    LEFT,

    /** Column 3 (right of center car pane, beside right rail). */
    RIGHT,
}

/** 3-way app launch target chosen in the App Grid segmented selector (`Trái | Phải | Toàn màn`). */
enum class PaneLaunchMode {
    LEFT,
    RIGHT,
    FULLSCREEN,
}

/** Maps a [PaneLaunchMode] to its floating [PaneSlot], or `null` when launching full-screen. */
internal fun PaneLaunchMode.toPaneSlotOrNull(): PaneSlot? = when (this) {
    PaneLaunchMode.LEFT -> PaneSlot.LEFT
    PaneLaunchMode.RIGHT -> PaneSlot.RIGHT
    PaneLaunchMode.FULLSCREEN -> null
}

/** Maps a physical floating [PaneSlot] to its corresponding [PaneLaunchMode]. */
internal fun PaneSlot.toLaunchMode(): PaneLaunchMode = when (this) {
    PaneSlot.LEFT -> PaneLaunchMode.LEFT
    PaneSlot.RIGHT -> PaneLaunchMode.RIGHT
}

/** Parses persisted DataStore string into [PaneLaunchMode], defaulting cleanly to [PaneLaunchMode.LEFT]. */
internal fun parsePaneLaunchMode(raw: String?): PaneLaunchMode = when (raw) {
    PaneLaunchMode.LEFT.name -> PaneLaunchMode.LEFT
    PaneLaunchMode.RIGHT.name -> PaneLaunchMode.RIGHT
    PaneLaunchMode.FULLSCREEN.name -> PaneLaunchMode.FULLSCREEN
    else -> PaneLaunchMode.LEFT
}

/**
 * Packages that depend heavily on full-screen soft-keyboard (IME) input or have Android 10
 * freeform focusability quirks (`com.termux` F-Droid uses `targetSdkVersion=28` + custom
 * `TerminalView` input; `com.android.settings` has multi-pane forms/search).
 *
 * A normal tap in the App Grid launches these full-screen automatically; long-pressing any tile
 * still places the app into a floating side slot when explicitly desired.
 */
internal val FULLSCREEN_PREFERRED_PACKAGES: Set<String> = setOf(
    "com.termux",
    "com.android.settings",
)

/**
 * Packages that must ALWAYS launch full-screen (`PaneLaunchMode.FULLSCREEN`) with zero launch
 * bounds (`464×656` floating panes are unusable for 360 surround cameras and automotive DSP/EQ
 * consoles on 1600×720 head units).
 */
internal val ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES: Set<String> = setOf(
    "ivicar.cn.ivicaravm",
    "com.auto.hcamera",
    "com.hcn.avm",
    "com.tmas.camera360",
)

internal val ALWAYS_FULLSCREEN_AUDIO_EQ_PACKAGES: Set<String> = setOf(
    "com.hcn.autoeq",
    "com.hcn.dsp",
    "com.hcn.sound",
    "com.hcn.eq",
    "com.tmas.dsp",
    "com.tmas.eq",
    "com.android.musicfx",
    "com.syu.eq",
    "com.ts.eq",
)

internal val ALWAYS_FULLSCREEN_VEHICLE_SETTINGS_PACKAGES: Set<String> = setOf(
    CAR_SETTINGS_PACKAGE,
)

internal val ALWAYS_FULLSCREEN_PACKAGES: Set<String> =
    ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES +
        ALWAYS_FULLSCREEN_AUDIO_EQ_PACKAGES +
        ALWAYS_FULLSCREEN_VEHICLE_SETTINGS_PACKAGES

/**
 * Returns `true` when [packageName] must ALWAYS open full-screen (Camera 360 apps, Audio/EQ/DSP
 * consoles, vendor Car Settings, or any user/resolved package passed in [extraFullscreenPackages]).
 */
internal fun isAlwaysFullscreenPackage(
    packageName: String?,
    extraFullscreenPackages: Set<String> = emptySet(),
): Boolean {
    val clean = packageName?.trim().orEmpty()
    if (clean.isEmpty()) return false
    return clean in ALWAYS_FULLSCREEN_PACKAGES || clean in extraFullscreenPackages
}

/**
 * Returns `true` when [packageName] must NEVER be persisted into floating-pane state
 * (`activePaneApp` / `leftPaneApp` / `rightPaneApp`) or launched by `auto-restore`:
 * covers every [isAlwaysFullscreenPackage] (including `ivicar.cn.ivicaravm`, `com.hcn.autoeq`,
 * `com.hcn.autosetting`, fullscreen quick-slot apps) plus [FULLSCREEN_PREFERRED_PACKAGES]
 * (`com.termux`, `com.android.settings`).
 */
internal fun isAutoRestoreBlockedPackage(
    packageName: String?,
    extraFullscreenPackages: Set<String> = emptySet(),
): Boolean {
    val clean = packageName?.trim().orEmpty()
    if (clean.isEmpty()) return false
    return isAlwaysFullscreenPackage(clean, extraFullscreenPackages) || clean in FULLSCREEN_PREFERRED_PACKAGES
}

/**
 * Resolves the effective [PaneLaunchMode] for tapping or long-pressing an app tile in the grid:
 * - Always-fullscreen packages (Camera 360, Audio/EQ/DSP, or user-configured fullscreen quick
 *   slots in [extraFullscreenPackages]) ALWAYS open `FULLSCREEN`.
 * - Normal tap: `FULLSCREEN` always opens full-screen for every app; [FULLSCREEN_PREFERRED_PACKAGES]
 *   default cleanly to `FULLSCREEN`; all other apps follow [selectedMode].
 * - Long-press: forces a floating side slot (for [FULLSCREEN_PREFERRED_PACKAGES], opens in the
 *   currently selected side slot or `LEFT`; for regular apps, opens in the opposite side slot).
 */
internal fun resolveTileLaunchMode(
    packageName: String,
    selectedMode: PaneLaunchMode,
    isLongPress: Boolean = false,
    extraFullscreenPackages: Set<String> = emptySet(),
): PaneLaunchMode {
    if (isAlwaysFullscreenPackage(packageName, extraFullscreenPackages)) {
        return PaneLaunchMode.FULLSCREEN
    }
    if (isLongPress) {
        return when {
            packageName in FULLSCREEN_PREFERRED_PACKAGES ->
                if (selectedMode == PaneLaunchMode.RIGHT) PaneLaunchMode.RIGHT else PaneLaunchMode.LEFT
            selectedMode == PaneLaunchMode.LEFT -> PaneLaunchMode.RIGHT
            selectedMode == PaneLaunchMode.RIGHT -> PaneLaunchMode.LEFT
            else -> PaneLaunchMode.LEFT
        }
    }
    if (selectedMode == PaneLaunchMode.FULLSCREEN) return PaneLaunchMode.FULLSCREEN
    if (packageName in FULLSCREEN_PREFERRED_PACKAGES) return PaneLaunchMode.FULLSCREEN
    return selectedMode
}

/**
 * Resolves the floating [PaneSlot] for quick-launch triggers (LeftRail, RightRail, Calendar, 360)
 * so launching a new app while working in `RIGHT` stays in `RIGHT` instead of jumping to `LEFT`:
 * - If [targetMode] explicitly names a floating side (`LEFT` or `RIGHT`), honor it (since moving
 *   or opening an app into `RIGHT` syncs [targetMode] to `RIGHT`, this naturally stays on `RIGHT`,
 *   while an explicit tap on `Trái` is also honored).
 * - If [targetMode] is `FULLSCREEN`, stay on [activeSlot] when a floating pane is currently active,
 *   or fall back to [fallbackSlot].
 */
internal fun resolveFloatingLaunchSlot(
    activeSlot: PaneSlot?,
    targetMode: PaneLaunchMode,
    fallbackSlot: PaneSlot = PaneSlot.LEFT,
): PaneSlot = targetMode.toPaneSlotOrNull() ?: activeSlot ?: fallbackSlot

/**
 * Resolves the effective [PaneLaunchMode] when opening an app from the Activity Center:
 * - Honors explicit `FULLSCREEN` mode and [FULLSCREEN_PREFERRED_PACKAGES].
 * - Otherwise stays on the active/targeted floating side (`LEFT` or `RIGHT`).
 */
internal fun resolveNotificationLaunchMode(
    packageName: String,
    activeSlot: PaneSlot?,
    targetMode: PaneLaunchMode,
    extraFullscreenPackages: Set<String> = emptySet(),
): PaneLaunchMode {
    if (isAlwaysFullscreenPackage(packageName, extraFullscreenPackages)) return PaneLaunchMode.FULLSCREEN
    if (targetMode == PaneLaunchMode.FULLSCREEN) return PaneLaunchMode.FULLSCREEN
    if (packageName in FULLSCREEN_PREFERRED_PACKAGES) return PaneLaunchMode.FULLSCREEN
    return resolveFloatingLaunchSlot(activeSlot, targetMode, PaneSlot.LEFT).toLaunchMode()
}

/**
 * Resolves the initial [PaneLaunchMode] on cold start from persisted DataStore fields so an active
 * `RIGHT` pane is never hydrated with a stale `LEFT` selector.
 */
internal fun resolveRestoredTargetPane(
    savedTarget: PaneLaunchMode,
    savedActiveSlot: PaneSlot?,
    savedActiveApp: String?,
): PaneLaunchMode {
    if (savedTarget == PaneLaunchMode.FULLSCREEN) return PaneLaunchMode.FULLSCREEN
    if (savedActiveSlot != null && !savedActiveApp.isNullOrBlank()) {
        return savedActiveSlot.toLaunchMode()
    }
    return savedTarget
}

/**
 * Pure snapshot of active floating-pane chrome used to verify state transitions (launching
 * full-screen or expanding an active floating pane clears active pane state without overwriting
 * the user's persisted [targetMode]).
 */
internal data class FloatingPaneState(
    val activeSlot: PaneSlot? = null,
    val activePackage: String? = null,
    val columnTaken: Boolean = false,
    val targetMode: PaneLaunchMode = PaneLaunchMode.LEFT,
) {
    val isActive: Boolean get() = activeSlot != null && activePackage != null
}

/** State transition when launching or expanding into full-screen: clears active floating pane. */
internal fun FloatingPaneState.afterFullScreenTransition(): FloatingPaneState =
    copy(activeSlot = null, activePackage = null, columnTaken = false)

/**
 * State transition when opening or moving a floating pane app into [slot].
 * Symmetrically synchronizes [FloatingPaneState.targetMode] (`LEFT ↔ RIGHT`) whenever the user has
 * not explicitly selected [PaneLaunchMode.FULLSCREEN], preventing subsequent launches from jumping
 * back to `LEFT`.
 */
internal fun FloatingPaneState.afterFloatingLaunch(slot: PaneSlot, packageName: String): FloatingPaneState =
    copy(
        activeSlot = slot,
        activePackage = packageName,
        columnTaken = slot == PaneSlot.RIGHT,
        targetMode = if (targetMode == PaneLaunchMode.FULLSCREEN) PaneLaunchMode.FULLSCREEN else slot.toLaunchMode(),
    )

/**
 * State transition when the user taps `⇄` (`swapPane`):
 * - If a floating app is active, moves it to the opposite slot (`LEFT ↔ RIGHT`) and synchronizes
 *   [FloatingPaneState.targetMode] (unless explicitly `FULLSCREEN`) plus [FloatingPaneState.columnTaken].
 * - If no floating app is active, toggles [FloatingPaneState.targetMode] between `LEFT` and `RIGHT`.
 */
internal fun FloatingPaneState.afterSwap(): FloatingPaneState {
    val slot = activeSlot
    val pkg = activePackage
    if (slot != null && pkg != null) {
        val opposite = slot.opposite()
        return afterFloatingLaunch(opposite, pkg)
    }
    val nextSlot = if (targetMode == PaneLaunchMode.LEFT) PaneSlot.RIGHT else PaneSlot.LEFT
    return copy(targetMode = nextSlot.toLaunchMode())
}

/** Updates the user's preferred [PaneLaunchMode] (`LEFT | RIGHT | FULLSCREEN`) without touching active pane state. */
internal fun FloatingPaneState.afterSelectTarget(mode: PaneLaunchMode): FloatingPaneState =
    copy(targetMode = mode)

/** Opposite floating side slot (`LEFT ↔ RIGHT`). */
internal fun PaneSlot.opposite(): PaneSlot =
    if (this == PaneSlot.LEFT) PaneSlot.RIGHT else PaneSlot.LEFT

/**
 * Pure UI model for Column 3's `64 dp` `RightPaneHeaderStrip` (`y = 0..64 dp`, aligned horizontally
 * with Column 1's `StatusStrip`).
 */
internal sealed interface RightPaneHeaderState {
    /** An app is currently running in [PaneSlot.RIGHT]: show its name + `⇄`, `⤢`, `×` controls. */
    data class ActiveRightApp(val appLabel: String) : RightPaneHeaderState

    /**
     * No app is occupying [PaneSlot.RIGHT]: show `Nhạc` / `Lịch` toggles, and when an app is open in
     * [PaneSlot.LEFT] also expose a 1-tap `⇄ Đưa sang phải` pill.
     */
    data class WidgetControls(
        val showMedia: Boolean,
        val showCalendar: Boolean,
        val canMoveLeftAppToRight: Boolean,
    ) : RightPaneHeaderState
}

/** Resolves the pure [RightPaneHeaderState] from lightweight pane/widget fields (zero telemetry/clock reads). */
internal fun resolveRightPaneHeaderState(
    activeSlot: PaneSlot?,
    activePackage: String?,
    activeLabel: String?,
    showMedia: Boolean,
    showCalendar: Boolean,
    fallbackLabel: String = "Khung phải",
): RightPaneHeaderState =
    if (activeSlot == PaneSlot.RIGHT && !activePackage.isNullOrBlank()) {
        RightPaneHeaderState.ActiveRightApp(
            appLabel = activeLabel?.takeIf { it.isNotBlank() } ?: fallbackLabel,
        )
    } else {
        RightPaneHeaderState.WidgetControls(
            showMedia = showMedia,
            showCalendar = showCalendar,
            canMoveLeftAppToRight = activeSlot == PaneSlot.LEFT && !activePackage.isNullOrBlank(),
        )
    }

/** Resolves a human-readable app label for [packageName] from loaded [tiles] with zero main-thread IPC. */
internal fun resolveActivePaneLabel(packageName: String?, tiles: List<AppEntry>): String? {
    if (packageName.isNullOrBlank()) return null
    tiles.firstOrNull { it.packageName == packageName }?.label?.takeIf { it.isNotBlank() }?.let { return it }
    return when (packageName) {
        DefaultAppGridRepository.RADIO_PACKAGE -> "Radio"
        DefaultAppGridRepository.CAM360_PACKAGE -> "Camera 360"
        "com.hcn.autoeq" -> "Âm thanh / EQ"
        else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
    }
}

/**
 * IME-safe guard deciding whether [MainActivity] may re-apply immersive system-bar hiding.
 *
 * Returns `false` whenever:
 * - the launcher is not visible,
 * - the launcher window does not hold window focus (e.g. a floating freeform pane or dialog is focused),
 * - the soft keyboard (IME) is currently visible,
 * - or a floating pane app is active (avoids WindowManager relayouts / system-UI flag toggles that
 *   can dismiss or interfere with IME inside a freeform window on ZA002 Android 10).
 */
internal fun shouldRehideSystemBars(
    launcherVisible: Boolean,
    hasWindowFocus: Boolean,
    imeVisible: Boolean,
    paneActive: Boolean,
): Boolean = launcherVisible && hasWindowFocus && !imeVisible && !paneActive

/**
 * Android 10 `Settings.Global.POLICY_CONTROL` value that prevents floating freeform apps (Maps,
 * YouTube, Chrome, Tailscale) from pulling the system Status Bar down over the launcher's top
 * header strips, while keeping navigation & IME 100% untouched for third-party apps:
 * - `immersive.status=apps`: hides ONLY the top status bar across Home and focused floating apps
 *   (AOSP `PolicyControl` excludes `TYPE_INPUT_METHOD` and system dialogs automatically).
 * - `immersive.navigation=<launcherPackage>`: hides the navigation bar ONLY on this launcher,
 *   never touching third-party apps or IME navigation/dismiss bars.
 */
internal fun resolveStatusBarPolicyControl(launcherPackage: String): String =
    "immersive.status=apps:immersive.navigation=$launcherPackage"

/**
 * IME-safe guard for hiding ONLY the top System Status Bar (never touching navigation bar or IME):
 * allowed whenever the launcher is visible, holds window focus, and IME is NOT visible — EVEN
 * when a floating pane app is active (`paneActive == true`) so returning focus to Home or
 * exiting Cam 360 immediately dismisses any lingering System Status Bar without disturbing IME.
 */
internal fun shouldHideStatusBarOnly(
    launcherVisible: Boolean,
    hasWindowFocus: Boolean,
    imeVisible: Boolean,
): Boolean = launcherVisible && hasWindowFocus && !imeVisible

/**
 * Decides whether a delayed status-bar auto-rehide (1.2 s after transient swipe or reveal) should
 * be scheduled when the system status bar becomes visible on Android 10.
 */
internal fun shouldScheduleStatusBarRehide(
    launcherVisible: Boolean,
    hasWindowFocus: Boolean,
    imeVisible: Boolean,
    statusBarVisible: Boolean,
): Boolean = statusBarVisible && shouldHideStatusBarOnly(launcherVisible, hasWindowFocus, imeVisible)

/**
 * Legacy API-29 `View.setSystemUiVisibility` flag bitmask verified from stock ZA002 `HLauncher`
 * (`com.android.launcher3.Launcher.setSystemUiVisibility = 0x1706`):
 * `IMMERSIVE_STICKY | LAYOUT_FULLSCREEN | LAYOUT_HIDE_NAVIGATION | LAYOUT_STABLE | FULLSCREEN | HIDE_NAVIGATION`.
 */
internal const val LEGACY_FULL_IMMERSIVE_FLAGS: Int = 0x1706

/**
 * Status-bar-only legacy `View.setSystemUiVisibility` bitmask (`0x1504`) used while a floating
 * pane is active: hides ONLY the top status bar (`FULLSCREEN | IMMERSIVE_STICKY | LAYOUT_FULLSCREEN | LAYOUT_STABLE`)
 * without modifying navigation bar or IME visibility.
 */
internal const val LEGACY_STATUS_ONLY_IMMERSIVE_FLAGS: Int = 0x1504

/**
 * IME-safe guard for auto-restoring a floating pane after returning from an external full-screen
 * activity (e.g. turn-signal Camera 360): never relaunches/resets the pane while IME is active.
 */
internal fun shouldRestoreFloatingPane(
    launcherVisible: Boolean,
    paneUp: Boolean,
    hasActiveTarget: Boolean,
    isDefaultHome: Boolean,
    imeVisible: Boolean,
): Boolean = launcherVisible && paneUp && hasActiveTarget && isDefaultHome && !imeVisible

/**
 * Symmetric flush pixel bounds aligned to the 1600×720 launcher grid (`Home.RAIL=96`,
 * `Home.STATUS=64`, `Home.GRID=464`, `Home.CAR=480`, `Home.COL=464`, `Home.H=720`), scaled by
 * [density] and bounded within the physical display (`[screenWidthPx] × [screenHeightPx]`):
 * - [PaneSlot.LEFT]: `96, 64, 560, 720` (`464 × 656`) — sits cleanly below the 64 dp `StatusStrip`.
 * - [PaneSlot.RIGHT]: `1040, 64, 1504, 720` (`464 × 656`) — sits cleanly below the 64 dp
 *   `RightPaneHeaderStrip`, symmetric with `LEFT` (`Δtop == 0, Δbottom == 0, Δwidth == 0, Δheight == 0`)
 *   so swapping `LEFT ↔ RIGHT` avoids ZA002's 60 px `mStable.top` inset push-down and Activity
 *   relayout/recreate on `TaskRecord` reuse.
 */
internal fun paneSlotEdges(
    slot: PaneSlot,
    density: Float,
    screenWidthPx: Int = (Home.W * density).roundToInt(),
    screenHeightPx: Int = (Home.H * density).roundToInt(),
): IntArray {
    val safeW = screenWidthPx.coerceAtLeast(1)
    val safeH = screenHeightPx.coerceAtLeast(Home.STATUS + 1)
    val railPx = (Home.RAIL * density).roundToInt()
    val paneW = (Home.GRID * density).roundToInt().coerceIn(1, safeW)
    val top = (Home.STATUS * density).roundToInt().coerceAtLeast(Home.STATUS).coerceAtMost(safeH - 1)
    val bottom = (Home.H * density).roundToInt().coerceAtMost(safeH).coerceAtLeast(top + 1)
    return when (slot) {
        PaneSlot.LEFT -> {
            val left = railPx.coerceIn(0, (safeW - paneW).coerceAtLeast(0))
            intArrayOf(left, top, left + paneW, bottom)
        }
        PaneSlot.RIGHT -> {
            val left = ((Home.RAIL + Home.GRID + Home.CAR) * density).roundToInt()
                .coerceIn(0, (safeW - paneW).coerceAtLeast(0))
            intArrayOf(left, top, left + paneW, bottom)
        }
    }
}

/** Preferred Vietnamese automotive voice assistant packages installed on TMAS ZA002 units. */
internal val VOICE_ASSISTANT_PACKAGES = listOf(
    "ai.zalo.kiki.car",
    "com.tmas.assistant",
    "com.asvoice.asvoiceai",
)

/** [paneSlotEdges] as a [Rect] for `ActivityOptions.setLaunchBounds`. */
internal fun paneSlotBounds(
    slot: PaneSlot,
    density: Float,
    screenWidthPx: Int = (Home.W * density).roundToInt(),
    screenHeightPx: Int = (Home.H * density).roundToInt(),
): Rect = paneSlotEdges(slot, density, screenWidthPx, screenHeightPx).let { Rect(it[0], it[1], it[2], it[3]) }

/**
 * Resolves physical pixel bounds for [slot] using the display's real metrics (`maximumWindowMetrics`
 * on API 30+, `defaultDisplay.getRealMetrics` on API 29) so `displayMetrics.heightPixels` never
 * clips the bottom edge when system bars are momentarily visible.
 */
internal fun Context.paneSlotBounds(slot: PaneSlot): Rect {
    val fallbackDensity = resources.displayMetrics.density
    val (density, screenW, screenH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
        if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            Triple(fallbackDensity, bounds.width(), bounds.height())
        } else {
            Triple(fallbackDensity, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        }
    } else {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(WindowManager::class.java)?.defaultDisplay?.getRealMetrics(dm)
        val realDensity = if (dm.density > 0f) dm.density else fallbackDensity
        val realW = if (dm.widthPixels > 0) dm.widthPixels else resources.displayMetrics.widthPixels
        val realH = if (dm.heightPixels > 0) dm.heightPixels else resources.displayMetrics.heightPixels
        Triple(realDensity, realW, realH)
    }
    return paneSlotBounds(slot, density, screenW, screenH)
}

/**
 * True when this launcher is the active default HOME app.
 *
 * Verified from ZA002's `/system/framework/services.jar` (`ActivityStarter.startActivityUnchecked`):
 * when `ro.auto.homefreeform=true`, any launch with non-zero `setLaunchBounds` checks
 * `getHomeStack().shouldBeVisible(null)` and silently returns `START_SUCCESS` (dropping the launch!)
 * if the default Home stack is covered by a regular non-home activity.
 */
internal fun isDefaultHome(context: Context): Boolean = runCatching {
    val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
    resolved?.activityInfo?.packageName == context.packageName
}.getOrDefault(false)

/**
 * Exact bounded-pane Intent verified from both stock `HLauncher` (`Workspace.startFreeformActivity`)
 * and vendor `TMAS_T500_VF3_ODO_v1_5.apk` (`RendererActivity.showPipViewDriverMode`):
 * bare component `Intent` (no ACTION_MAIN / CATEGORY_LAUNCHER) + `0x10001000`
 * (`FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_LAUNCH_ADJACENT`).
 */
internal fun paneLaunchIntent(component: ComponentName): Intent =
    Intent()
        .setClassName(component.packageName, component.className)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)

/**
 * Clean full-screen launch Intent matching vendor `TMAS AppUtils.openApp`:
 * `FLAG_ACTIVITY_NEW_TASK` ONLY (no `FLAG_ACTIVITY_LAUNCH_ADJACENT`, launched with `options = null`
 * and no `setLaunchBounds`). On ZA002 `services.jar` (`ActivityStarter.startActivityUnchecked`),
 * this opens a fresh full-screen task OR promotes an existing freeform task to
 * `WINDOWING_MODE_FULLSCREEN` with full soft-keyboard (IME) input.
 */
internal fun fullScreenLaunchIntent(component: ComponentName): Intent =
    Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(component)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/**
 * Exact `ActivityOptions` bundle verified from `HLauncher` and `TMAS`:
 * `makeCustomAnimation(0, 0)` + `setLaunchBounds(bounds)` without manually calling
 * `@hide setLaunchWindowingMode` (ZA002's `ActivityStarter` assigns `mWindowMode = 5` and
 * `resizeMode = RESIZE_MODE_RESIZEABLE` automatically when `bounds.left != 0 || bounds.top != 0`).
 */
internal fun paneLaunchOptions(context: Context, bounds: Rect): Bundle? = runCatching {
    ActivityOptions.makeCustomAnimation(context, 0, 0).apply {
        setLaunchBounds(bounds)
    }.toBundle()
}.getOrNull()

/**
 * The windowing mode one pane launch can ask for, and why it cannot be a pane at all (`mode` null).
 *
 * Freeform when the ROM really took the switch and the @hide setter is there. Otherwise the unit's
 * own Picture-in-Picture window: [PackageManager.FEATURE_PICTURE_IN_PICTURE] is on the ZA002
 * (`pm list features`) even though freeform is not, and the pane app owns its
 * `PictureInPictureParams` - `enterPictureInPictureMode` only ever moves the calling activity, so a
 * launcher can ask the window manager for the pinned mode and nothing more.
 */
internal fun paneMode(context: Context, component: ComponentName): Pair<Int?, String> {
    val pm = context.packageManager
    return paneModeFor(
        freeform = freeformOn(context) && hasLaunchWindowingMode(),
        pipFeature = pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE),
        flags = runCatching { pm.getActivityInfo(component, 0).flags }.getOrNull(),
    )
}

/** [paneMode] without the platform lookups, so the decision itself is what the test pins down. */
internal fun paneModeFor(freeform: Boolean, pipFeature: Boolean, flags: Int?): Pair<Int?, String> = when {
    freeform -> WINDOWING_MODE_FREEFORM to "freeform on"
    !pipFeature -> null to "freeform off no pip feature"
    flags == null -> null to "freeform off no activity"
    flags and FLAG_SUPPORTS_PICTURE_IN_PICTURE == 0 ->
        null to "freeform off no supportsPictureInPicture flags=0x${flags.toString(16)}"
    else -> WINDOWING_MODE_PINNED to "freeform off"
}

/**
 * Pane geometry in physical pixels, for the window an app opens in. [Home] geometry is in dp at the
 * panel's density (160 on the unit), and `setLaunchBounds` wants real pixels, so scale by the
 * running display's density rather than assuming the unit's.
 *
 * ponytail: the embedded path (`android.app.ActivityView`, @SystemApi) is gone. Its StateCallback is
 * an abstract class, so the Proxy this launcher built could never be its callback -
 * `IllegalArgumentException: ActivityView.StateCallback is not interface` - and a hidden-API class
 * is blocked anyway. Apps open as a freeform window (the stock HLauncher's own path), as a PiP
 * window when the ROM has no freeform, or full screen; add an embed path back only with a real
 * StateCallback subclass.
 */

/**
 * Pane geometry helpers. The grid pane: [paneEdges] is x from the rail's right edge to the grid's,
 * y over the whole panel height - the same rect the Compose pane occupies, so the window lands on
 * the empty column and the rail/chrome stay visible around it. [columnEdges] is the widget column.
 */
internal fun paneEdges(density: Float): IntArray = intArrayOf(
    (Home.RAIL * density).roundToInt(),
    0,
    ((Home.RAIL + Home.GRID) * density).roundToInt(),
    (Home.H * density).roundToInt(),
)

/** [paneEdges] as the Rect `setLaunchBounds` takes. */
internal fun paneBounds(density: Float): Rect =
    paneEdges(density).let { Rect(it[0], it[1], it[2], it[3]) }

/**
 * The widget column in physical pixels: the same rect the Compose widget column occupies
 * (`Home.RAIL + Home.GRID + Home.CAR` across, [Home.COL] wide, `y = Home.STATUS..Home.H`), so an
 * app opened in Column 3 stays symmetric with Column 1 and leaves `RightPaneHeaderStrip` uncovered.
 */
internal fun columnEdges(density: Float): IntArray {
    val left = ((Home.RAIL + Home.GRID + Home.CAR) * density).roundToInt()
    val width = (Home.COL * density).roundToInt()
    return intArrayOf(
        left,
        (Home.STATUS * density).roundToInt(),
        left + width,
        ((Home.STATUS + Home.COLUMN_H) * density).roundToInt(),
    )
}

/** [columnEdges] as the Rect `setLaunchBounds` takes. */
internal fun columnBounds(density: Float): Rect =
    columnEdges(density).let { Rect(it[0], it[1], it[2], it[3]) }
