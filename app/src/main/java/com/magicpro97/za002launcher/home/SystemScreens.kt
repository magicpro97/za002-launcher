package com.magicpro97.za002launcher.home

import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.AppLog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri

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
}
