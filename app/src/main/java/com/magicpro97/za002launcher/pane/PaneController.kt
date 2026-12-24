package com.magicpro97.za002launcher.pane

import android.os.Handler
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import com.magicpro97.za002launcher.BootHomeGuard
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.fullScreenLaunchIntent
import com.magicpro97.za002launcher.openLine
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
}
