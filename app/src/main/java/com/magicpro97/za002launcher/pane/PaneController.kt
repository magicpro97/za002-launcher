package com.magicpro97.za002launcher.pane

import android.os.Handler
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import com.magicpro97.za002launcher.BootHomeGuard
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.domain.pane.ALWAYS_FULLSCREEN_CAMERA_360_PACKAGES
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.pane.isAlwaysFullscreenPackage
import com.magicpro97.za002launcher.domain.pane.toPaneSlotOrNull
import com.magicpro97.za002launcher.fullScreenLaunchIntent
import com.magicpro97.za002launcher.openLine
import com.magicpro97.za002launcher.paneFallbackLine
import com.magicpro97.za002launcher.paneLaunchIntent
import com.magicpro97.za002launcher.ui.HomeViewModel
import androidx.lifecycle.lifecycleScope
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

    fun startOpen(component: ComponentName, from: String, options: Bundle?, pane: Boolean, stockCommit: Boolean = false): String {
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
        mainHandler.removeCallbacks(activity.restorePaneRunnable)
        mainHandler.removeCallbacks(activity.rehideSystemBarsRunnable)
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
            activity.launchPane(component, from, slot)
        }
    }
}
