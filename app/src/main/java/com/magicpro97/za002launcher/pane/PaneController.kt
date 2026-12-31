package com.magicpro97.za002launcher.pane

import android.os.Handler
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import com.magicpro97.za002launcher.BootHomeGuard
import com.magicpro97.za002launcher.LAUNCH_GRACE_MS
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.activitycenter.ActivityNotification
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.detect.launcherWindowLine
import com.magicpro97.za002launcher.domain.pane.ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.pane.BoundedDispatch
import com.magicpro97.za002launcher.domain.pane.PaneBarScopeFence
import com.magicpro97.za002launcher.domain.pane.isAlwaysFullscreenPackage
import com.magicpro97.za002launcher.domain.pane.isAutoRestoreBlockedPackage
import com.magicpro97.za002launcher.domain.pane.opposite
import com.magicpro97.za002launcher.domain.pane.toLaunchMode
import com.magicpro97.za002launcher.domain.pane.toPaneSlotOrNull
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import com.magicpro97.za002launcher.fullScreenLaunchIntent
import com.magicpro97.za002launcher.isDefaultHome
import com.magicpro97.za002launcher.domain.pane.openLine
import com.magicpro97.za002launcher.domain.pane.paneFallbackLine
import com.magicpro97.za002launcher.paneLaunchIntent
import com.magicpro97.za002launcher.paneLaunchOptions
import com.magicpro97.za002launcher.domain.pane.paneModeLine
import com.magicpro97.za002launcher.paneSlotBounds
import com.magicpro97.za002launcher.domain.pane.paneTapLine
import com.magicpro97.za002launcher.resolveNotificationLaunchMode
import com.magicpro97.za002launcher.resolveQuickSlotTarget
import com.magicpro97.za002launcher.shouldRestoreFloatingPane
import com.magicpro97.za002launcher.ui.HomeViewModel
import androidx.lifecycle.lifecycleScope
import android.graphics.Rect
import android.app.PendingIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val VENDOR_APP_PREFIXES = listOf("com.hcn.", "com.tmas.", "ivicar.")

/** Opens, moves, expands, closes and restores the app that floats beside the launcher. */
internal class PaneController(
    private val activity: MainActivity,
    private val viewModel: HomeViewModel,
    private val appLog: AppLog,
    private val gearSource: GearSource,
    private val stock360: Stock360Handover,
    private val launcherWindow: LauncherWindow,
    private val bootHomeGuard: BootHomeGuard,
    private val appGrid: AppGridRepository,
    private val mainHandler: Handler,
) {
    val unknownBoundedPane: Boolean get() = barScope.unknownPane

    fun startOpen(component: ComponentName, from: String, options: Bundle?, pane: Boolean, stockCommit: Boolean = false): String {
        activity.cancelOwnBarsRehide()
        activity.fullscreenHome.dismiss("another-launch")
        if (!stockCommit && component.packageName == DefaultAppGridRepository.CAM360_PACKAGE) {
            activity.launchStock360AppFullScreen(component)
            return "handover"
        }
        val intent = if (pane) {
            paneLaunchIntent(component)
        } else {
            fullScreenLaunchIntent(component)
        }
        val outcome = try {
            activity.startActivity(intent, options)
            "ok"
        } catch (e: Throwable) {
            "${e.javaClass.name}: ${e.message}"
        }
        val vendor = VENDOR_APP_PREFIXES.any { component.packageName.startsWith(it) }
        activity.lifecycleScope.launch(Dispatchers.IO) {
            appLog.writeProbe(
                openLine(
                    component.packageName, component.className, from, outcome,
                    resolve = runCatching {
                        activity.packageManager.resolveActivity(launcherIntent(component), 0)?.activityInfo?.name
                    }.getOrNull() ?: "none",
                    exported = if (vendor) {
                        runCatching { activity.packageManager.getActivityInfo(component, 0).exported }.getOrNull()
                    } else null,
                ),
            )
        }
        return outcome
    }

    private fun launcherIntent(component: ComponentName) =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)

    /** True while an app was launched into a PiP pane (PiP keeps launcher window focus active). */
    var pipActive = false

    internal fun openFullScreen(
        component: ComponentName,
        from: String,
        why: String,
        clearPersistedPane: Boolean = true,
        stockCommit: Boolean = false,
    ): String {
        if (gearSource.reversing) return "reverse"
        if (!stockCommit && component.packageName == DefaultAppGridRepository.CAM360_PACKAGE) {
            activity.launchStock360AppFullScreen(component)
            return "handover"
        }
        bootHomeGuard.onUserOpenedApp()
        mainHandler.removeCallbacks(restorePaneRunnable)
        appLog.writeProbe(paneFallbackLine("$from $why"))
        val outcome = startOpen(component, from, options = null, pane = false, stockCommit = stockCommit)
        // A failed fullscreen start must not discard a usable floating pane.
        if (outcome != "ok") return outcome
        pipActive = false
        viewModel.paneRect = null
        launcherWindow.appPane = null
        viewModel.onColumnTakenChanged(false)
        viewModel.onActivePaneChanged(null, null, persist = clearPersistedPane)
        return outcome
    }

    fun openTile(entry: AppEntry, mode: PaneLaunchMode) {
        val component = entry.component
        if (component == null) {
            activity.toast("Chưa cài ${entry.label}")
            return
        }
        // Camera 360 packages ALWAYS open Full-Screen (and release Camera2 cleanly first if opening stock 360).
        val cam360Pkg = appGrid.find360Component()?.packageName
        if (entry.packageName in ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES || entry.packageName == cam360Pkg) {
            activity.launchStock360AppFullScreen(overrideComponent = component)
            return
        }
        val extraFull = viewModel.uiState.value.quickApps.extraFullscreenPackages()
        val effectiveMode = if (isAlwaysFullscreenPackage(entry.packageName, extraFull)) {
            PaneLaunchMode.FULLSCREEN
        } else {
            mode
        }
        val slot = effectiveMode.toPaneSlotOrNull()
        if (slot == null) {
            openFullScreen(component, "list", "mode-fullscreen", clearPersistedPane = true)
        } else {
            val from = if (slot == PaneSlot.RIGHT) "widget" else "list"
            launchPane(component, from, slot)
        }
    }

    /**
     * Launches [component] into [slot] (column 1 = [PaneSlot.LEFT], column 3 = [PaneSlot.RIGHT])
     * using the exact bounded-window mechanism verified from ZA002's `/system/framework/services.jar`
     * (`ActivityStarter.startActivityUnchecked`), `HLauncher` (`Workspace.startFreeformActivity`),
     * and `TMAS_T500_VF3_ODO_v1_5.apk` (`RendererActivity.showPipViewDriverMode`):
     * bare component `Intent` + `0x10001000` + `ActivityOptions.makeCustomAnimation(0, 0).setLaunchBounds(bounds)`.
     *
     * CRITICAL ZA002 WM RULE: `services.jar` checks `getHomeStack().shouldBeVisible(null)` before
     * starting any bounded freeform activity and silently returns `START_SUCCESS` (no window!) when
     * `homeStack` is hidden behind a non-default launcher. Therefore, when this app is NOT yet set as
     * the default Home launcher, fall back cleanly to full-screen launch so apps always open.
     */
    internal fun launchPane(
        component: ComponentName,
        from: String,
        slot: PaneSlot = if (from == "widget") PaneSlot.RIGHT else PaneSlot.LEFT,
        userInitiated: Boolean = true,
        source: String = if (userInitiated) "manual" else "pending",
    ) {
        if (gearSource.reversing) return
        appLog.writeProbe("pane launch src=$source pkg=${component.packageName}")
        if (userInitiated) {
            bootHomeGuard.onUserOpenedApp()
        }
        val extraFull = viewModel.uiState.value.quickApps.extraFullscreenPackages()
        if (isAlwaysFullscreenPackage(component.packageName, extraFull)) {
            openFullScreen(component, from, "always-fullscreen", clearPersistedPane = true)
            return
        }
        mainHandler.removeCallbacks(restorePaneRunnable)
        appLog.writeProbe(paneTapLine(component.packageName, component.className, from))
        val defaultHome = isDefaultHome(activity)
        viewModel.onDefaultHomeChanged(defaultHome)
        if (!defaultHome) {
            openFullScreen(component, from, "not-default-home", clearPersistedPane = false)
            return
        }
        val bounds = activity.paneSlotBounds(slot)
        val options = paneLaunchOptions(activity, bounds)
        val route = if (slot == PaneSlot.RIGHT) "bounds-right" else "bounds-left"
        appLog.writeProbe(paneModeLine(route, if (options != null) "ok" else "no-options", bounds.left, bounds.top, bounds.right, bounds.bottom))

        val outcome = startOpen(component, from, options, pane = true)
        if (outcome != "ok") {
            openFullScreen(component, from, "bounds start failed: $outcome", clearPersistedPane = false)
            return
        }
        pipActive = false
        viewModel.paneRect = Rect(bounds)
        launcherWindow.appPane = Rect(bounds)
        viewModel.onActivePaneChanged(slot, component, persist = true)
        appLog.writeProbe(launcherWindowLine(route, launcherWindow.appPane))
    }

    fun closeActivePane() {
        activity.cancelOwnBarsRehide()
        mainHandler.removeCallbacks(restorePaneRunnable)
        val wasPaneUp = viewModel.paneUp
        pipActive = false
        viewModel.paneRect = null
        launcherWindow.appPane = null
        viewModel.onColumnTakenChanged(false)
        viewModel.onActivePaneChanged(null, null, persist = true)
        if (wasPaneUp) {
            val moved = isDefaultHome(activity) && runCatching { activity.moveTaskToBack(false) }.getOrDefault(false)
            if (!moved) barScope.recordBoundedDispatch(BoundedDispatch.UNCERTAIN)
        }
    }

    fun swapPane() {
        val currentSlot = viewModel.activePaneSlot
        val currentComp = viewModel.activePaneComponent
        if (viewModel.paneUp && currentSlot != null && currentComp != null) {
            val opposite = currentSlot.opposite()
            launchPane(currentComp, if (opposite == PaneSlot.RIGHT) "widget" else "rail", opposite)
            return
        }
        // No active pane yet: switch target slot (and re-open its remembered app if one exists).
        val nextSlot = if (viewModel.uiState.value.targetPane == PaneLaunchMode.LEFT) PaneSlot.RIGHT else PaneSlot.LEFT
        viewModel.selectTargetPane(nextSlot.toLaunchMode())
        val remembered = if (nextSlot == PaneSlot.LEFT) viewModel.leftPaneComponent else viewModel.rightPaneComponent
        if (remembered != null) {
            launchPane(remembered, if (nextSlot == PaneSlot.RIGHT) "widget" else "rail", nextSlot)
        }
    }

    /**
     * 1-tap expand: relaunches the active floating-pane app in clean full-screen mode (no bounds,
     * `FLAG_ACTIVITY_NEW_TASK` only) and clears active floating-pane state so IME / full keyboard
     * works comfortably and the floating pane will not re-cover it on return.
     */
    fun expandActivePane() {
        val active = viewModel.activePaneComponent ?: return
        if (!viewModel.paneUp || gearSource.reversing || activity.cameras.fullScreen360Open || stock360.blocked()) return
        val missingPermission = activity.fullscreenHome.unavailableMessage()
        missingPermission?.let { activity.toast(activity.getString(it)) }
        val launchTimeMs = System.currentTimeMillis()
        appLog.writeProbe("pane expand-fullscreen ${active.packageName}")
        when (openFullScreen(active, "rail", "expand-fullscreen", clearPersistedPane = true)) {
            "ok" -> if (missingPermission == null) activity.fullscreenHome.show(active.packageName, launchTimeMs)
            "reverse", "handover" -> Unit
            else -> activity.toast(activity.getString(R.string.fullscreen_expand_failed))
        }
    }

    fun launchQuickSlot(slot: QuickLaunchSlot, fallbackSlot: PaneSlot) {
        val config = viewModel.uiState.value.quickApps
        val resolved = resolveQuickSlotTarget(
            slot = slot,
            config = config,
            isInstalled = { pkg -> appGrid.mainActivity(pkg) != null || activity.packageManager.getLaunchIntentForPackage(pkg) != null },
        )
        val pkg = resolved.packageName
        if (pkg == null) {
            if (slot == QuickLaunchSlot.VOICE) {
                launchVoiceAssistantFallbackIntents()
            } else {
                activity.toast("Chưa cài ${slot.label}")
            }
            return
        }
        // Camera 360 packages ALWAYS open full-screen after releasing Camera2 cleanly.
        val cam360Comp = appGrid.find360Component()
        if (pkg in ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES || pkg == cam360Comp?.packageName) {
            activity.open360Entry()
            return
        }
        val info = appGrid.mainActivity(pkg)
        val component = info?.let { ComponentName(it.packageName, it.name) }
            ?: activity.packageManager.getLaunchIntentForPackage(pkg)?.component
        if (component == null) {
            activity.toast("Chưa cài ${slot.label}")
            return
        }
        if (resolved.launchFullscreen) {
            openFullScreen(component, "quick-${slot.name.lowercase()}", "always-fullscreen", clearPersistedPane = true)
            return
        }
        if (viewModel.paneUp && viewModel.activePaneComponent?.packageName == pkg) {
            closeActivePane()
            return
        }
        val targetSlot = viewModel.resolveFloatingSlot(fallbackSlot)
        val from = if (targetSlot == PaneSlot.RIGHT) "widget" else "rail"
        launchPane(component, from, targetSlot)
    }

    private fun launchVoiceAssistantFallbackIntents() {
        activity.cancelOwnBarsRehide()
        val fallbackIntents = listOf(
            Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        for (intent in fallbackIntents) {
            val ok = try {
                activity.startActivity(intent)
                true
            } catch (_: Throwable) {
                false
            }
            if (ok) {
                appLog.writeProbe("voice open action=${intent.action}")
                return
            }
        }
        appLog.writeProbe("voice open failed=no-assistant")
        activity.toast("Chưa cài trợ lý giọng nói (Kiki / Google)")
    }

    internal var restoreActivePane = false

    fun logRestoreDecision(pkg: String?, source: String, action: String, age: Long? = null) {
        appLog.writeProbe(
            "pane auto-restore decision pkg=$pkg armed=${age != null} " +
                "expired=${age != null && age >= LAUNCH_GRACE_MS} paneUp=${viewModel.paneUp} action=$action src=$source",
        )
    }

    internal fun schedulePaneRestore() {
        mainHandler.removeCallbacks(restorePaneRunnable)
        if (launcherWindow.visible && activity.hasWindowFocus() && !bootHomeGuard.observing.value) {
            mainHandler.postDelayed(restorePaneRunnable, 400L)
        }
    }

    fun restorePendingPane(): Boolean {
        val (component, slot) = viewModel.takePendingPaneRestore() ?: return false
        if (!viewModel.paneUp) {
            logRestoreDecision(component.packageName, "pending", "restore")
            launchPane(component, if (slot == PaneSlot.RIGHT) "widget" else "rail", slot, userInitiated = false)
            return true
        }
        return false
    }

    internal val restorePaneRunnable = Runnable {
        if (gearSource.reversing || !activity.hasWindowFocus() || !launcherWindow.visible ||
            bootHomeGuard.observing.value
        ) return@Runnable
        val restoreActive = restoreActivePane
        restoreActivePane = false
        if (restorePendingPane() || !restoreActive) return@Runnable
        val comp = viewModel.activePaneComponent
        val slot = viewModel.activePaneSlot
        if (!shouldRestoreFloatingPane(
                launcherVisible = launcherWindow.visible,
                paneUp = viewModel.paneUp,
                hasActiveTarget = comp != null && slot != null,
                isDefaultHome = isDefaultHome(activity),
                imeVisible = activity.isImeVisible(),
            )
        ) {
            return@Runnable
        }
        val activeComp = comp ?: return@Runnable
        val activeSlot = slot ?: return@Runnable
        if (isAutoRestoreBlockedPackage(
                activeComp.packageName,
                viewModel.uiState.value.quickApps.extraFullscreenPackages(),
            )
        ) {
            appLog.writeProbe("pane auto-restore blocked pkg=${activeComp.packageName}")
            viewModel.onActivePaneChanged(null, null, persist = true)
            return@Runnable
        }
        appLog.writeProbe("pane auto-restore ${activeComp.packageName} slot=$activeSlot")
        launchPane(
            activeComp,
            if (activeSlot == PaneSlot.RIGHT) "widget" else "rail",
            activeSlot,
            userInitiated = false,
            source = "active",
        )
    }

    fun openNotification(item: ActivityNotification) {
        activity.cancelOwnBarsRehide()
        viewModel.dismissActivityCenter()
        val launchMode = resolveNotificationLaunchMode(
            packageName = item.packageName,
            activeSlot = if (viewModel.paneUp) viewModel.activePaneSlot else null,
            targetMode = viewModel.uiState.value.targetPane,
            extraFullscreenPackages = viewModel.uiState.value.quickApps.extraFullscreenPackages(),
        )
        val slot = launchMode.toPaneSlotOrNull()
        val pi = viewModel.notificationPendingIntent(item.key)
        if (pi != null) {
            val bounded = slot != null && isDefaultHome(activity)
            val boundsOptions = if (bounded && slot != null) {
                paneLaunchOptions(activity, activity.paneSlotBounds(slot))
            } else {
                null
            }
            val sent = try {
                if (boundsOptions != null) {
                    pi.send(activity, 0, null, null, null, null, boundsOptions)
                } else {
                    pi.send()
                }
                if (bounded) barScope.recordBoundedDispatch(
                    if (boundsOptions != null) BoundedDispatch.SENT else BoundedDispatch.UNCERTAIN,
                )
                true
            } catch (_: PendingIntent.CanceledException) {
                if (bounded) barScope.recordBoundedDispatch(BoundedDispatch.CANCELED)
                false
            } catch (_: Throwable) {
                if (bounded) barScope.recordBoundedDispatch(BoundedDispatch.UNCERTAIN)
                try {
                    pi.send()
                    true
                } catch (_: Throwable) {
                    false
                }
            }
            if (sent) return
        }
        val info = appGrid.mainActivity(item.packageName)
        if (info != null) {
            val component = ComponentName(info.packageName, info.name)
            if (slot == null) {
                openFullScreen(component, "notif", "mode-fullscreen", clearPersistedPane = true)
            } else {
                launchPane(component, "notif", slot)
            }
            return
        }
        val launch = activity.packageManager.getLaunchIntentForPackage(item.packageName)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { activity.startActivity(launch) } catch (_: Throwable) {}
        } else {
            activity.toast("Không mở được ${item.appName}")
        }
    }
    private companion object {
        // Process-only latch, no Activity retained. Local launch/move success is not foreign
        // absence proof; do not clear on Activity replacement or a logical pane transition.
        val barScope = PaneBarScopeFence()
    }

}
