package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.di.appEntryPoints
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.magicpro97.za002launcher.work.scheduleDailyHousekeeping

/**
 * Pure predicate identifying boot / package-upgrade broadcasts that trigger background
 * housekeeping verification without violating Android 10 background activity launch limits.
 */
internal fun isBootRestoreAction(action: String?): Boolean = when (action) {
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_LOCKED_BOOT_COMPLETED,
    Intent.ACTION_MY_PACKAGE_REPLACED -> true
    else -> false
}

/**
 * Handles head-unit ACC reboot (`ACTION_BOOT_COMPLETED`, `ACTION_LOCKED_BOOT_COMPLETED`) and
 * self-upgrade (`ACTION_MY_PACKAGE_REPLACED`) within normal Android 10 non-system app limits:
 *
 * - Never calls `startActivity()` or starts foreground camera/projection from background (avoids
 *   Android 10 background launch blocks and crashes).
 * - When credential-encrypted storage is unlocked, re-ensures periodic WorkManager housekeeping
 *   is enqueued and records a boot marker so post-reboot cold start in [MainActivity] restores
 *   persisted UI/pane/ADAS state deterministically.
 */
class BootRestoreReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (!isBootRestoreAction(action)) return
        val appContext = context.applicationContext
        val unlocked = runCatching {
            appContext.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true
        }.getOrDefault(true)
        if (!unlocked) return

        if (action == Intent.ACTION_BOOT_COMPLETED) appContext.appEntryPoints().diagnosticSsh().restore(appContext)
        val pending = goAsync()
        Thread(
            {
                try {
                    appContext.scheduleDailyHousekeeping()
                    appContext.appEntryPoints().appLog().writeProbe("boot action=$action unlocked=true")
                    if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
                        appContext.appEntryPoints().bootHomeGuard().onBootBroadcast(appContext, action)
                    }
                } finally {
                    pending.finish()
                }
            },
            "boot-restore",
        ).apply { isDaemon = true }.start()
    }
}
