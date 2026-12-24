package com.magicpro97.za002launcher.home

import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.isDefaultHome
import com.magicpro97.za002launcher.ui.HomeViewModel
import android.content.Intent
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.launch

/** Whether this launcher is the default Home, and the way back to it. */
internal class HomeRole(
    private val activity: MainActivity,
    private val viewModel: HomeViewModel,
    private val appLog: AppLog,
    private val gearSource: GearSource,
    private val stock360: Stock360Handover,
) {

    fun requestHome(source: String, target: String): Boolean {
        val details = "src=$source target=$target"
        val guard = when {
            gearSource.reversing -> "reversing"
            activity.cameras.fullScreen360Open -> "fullScreen360Open"
            stock360.blocked() -> "stock360.blocked"
            else -> null
        }
        if (guard != null) {
            appLog.writeProbe("pane fullscreen-home return $details result=blocked:$guard")
            return false
        }
        return try {
            activity.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            appLog.writeProbe("pane fullscreen-home return requested $details result=ok")
            true
        } catch (e: RuntimeException) {
            appLog.writeProbe("pane fullscreen-home return failed ${e.javaClass.simpleName} $details result=failed:${e.javaClass.simpleName}")
            activity.toast(activity.getString(R.string.fullscreen_home_failed))
            false
        }
    }

    internal fun returnFromExpandedApp(): Boolean =
        requestHome("overlay", activity.fullscreenHome.targetPackage ?: "unknown")

    fun syncHomeRole(): Boolean {
        val defaultHome = isDefaultHome(activity)
        viewModel.onDefaultHomeChanged(defaultHome)
        val cats = activity.intent?.categories?.joinToString(",") ?: "none"
        appLog.writeProbe("home default=$defaultHome cats=$cats")
        return defaultHome
    }

    fun requestDefaultHome() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = activity.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                val ok = runCatching {
                    activity.homeRoleRequest.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    true
                }.getOrDefault(false)
                if (ok) return
            }
        }
        try {
            activity.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            try {
                activity.startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                activity.toast("Không mở được cài đặt màn hình chính")
            }
        }
    }
}
