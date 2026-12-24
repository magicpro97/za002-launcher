package com.magicpro97.za002launcher.home

import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.domain.CAR_SETTINGS_PACKAGE
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import android.content.ComponentName

/** One tap to a system or vendor screen, with a fallback when the head unit lacks it. */
internal class SystemScreens(private val activity: MainActivity, private val appLog: AppLog) {

    fun requestOverlayPermission() {
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    "package:${activity.packageName}".toUri(),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            openSystemSettings()
        }
    }

    fun openSystemSettings() {
        activity.bootHomeGuard.onUserOpenedApp()
        try {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            activity.toast("Không mở được cài đặt hệ thống")
        }
    }

    fun openNotificationSettings() {
        try {
            activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            activity.toast("Không mở được cài đặt quyền đọc thông báo")
        }
    }

    /** Opens vendor head-unit Car Settings (`com.hcn.autosetting`) strictly in Full-Screen mode. */
    fun openCarSettings() {
        activity.bootHomeGuard.onUserOpenedApp()
        val info = activity.appGrid.mainActivity(CAR_SETTINGS_PACKAGE)
        val component = info?.let { ComponentName(it.packageName, it.name) }
            ?: activity.packageManager.getLaunchIntentForPackage(CAR_SETTINGS_PACKAGE)?.component
        if (component != null) {
            activity.panes.openFullScreen(component, "settings", "car-settings-fullscreen", clearPersistedPane = true)
            return
        }
        val fallbackIntent = activity.packageManager.getLaunchIntentForPackage(CAR_SETTINGS_PACKAGE)
        if (fallbackIntent != null) {
            activity.mainHandler.removeCallbacks(activity.panes.restorePaneRunnable)
            fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                activity.startActivity(fallbackIntent)
                return
            } catch (_: Throwable) {
            }
        }
        openSystemSettings()
    }

    fun openTimeSettings() {
        activity.bootHomeGuard.onUserOpenedApp()
        try {
            activity.startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            activity.toast("Không mở được cài đặt ngày giờ")
        }
    }

    fun openCalendar() {
        val component = activity.appGrid.findCalendarComponent()
        if (component == null) {
            openTimeSettings()
        } else {
            val slot = activity.viewModel.resolveFloatingSlot(PaneSlot.RIGHT)
            val from = if (slot == PaneSlot.RIGHT) "widget" else "rail"
            activity.panes.launchPane(component, from, slot)
        }
    }

    fun openAppDetailsSettingsForTpms() {
        activity.bootHomeGuard.onUserOpenedApp()
        activity.toast(activity.getString(R.string.ac_tpms_perm_settings_toast))
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:${activity.packageName}".toUri(),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            openSystemSettings()
        }
    }

    fun openLocationSettings() {
        activity.bootHomeGuard.onUserOpenedApp()
        try {
            activity.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openSystemSettings()
        }
    }
}
