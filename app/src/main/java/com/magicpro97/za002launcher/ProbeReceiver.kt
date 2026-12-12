package com.magicpro97.za002launcher

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Answers one question about the unit over the tailnet instead of a hand on the screen:
 *
 * ```
 * am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver --es cmd can
 * am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver --es cmd pane --es pkg com.android.settings
 * ```
 *
 * from the unit's own Termux writes the outcome into the app log. The component is named because a
 * manifest receiver never sees an implicit broadcast since API 26. It exists because a background
 * shell cannot start another app's activity (Android 10 blocks it) while this process is the home and
 * holds SYSTEM_ALERT_WINDOW. `can` opens the vendor car screen, whose resume is what makes AutoCan
 * push an AIR frame; `pane` opens a package exactly where a tile would put it.
 */
class ProbeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val log = AppLog.shared(context)
        val cmd = intent?.getStringExtra("cmd").orEmpty()
        log.writeProbe("probe cmd=$cmd")
        when (cmd) {
            "can" -> log.writeProbe("probe can ${openVendorCanScreen(context)}")
            "pane" -> log.writeProbe(openPane(context, intent?.getStringExtra("pkg").orEmpty()))
        }
    }

    /**
     * One pane launch, the launcher's own order: bounds, freeform mode, vendor `start`, launch,
     * vendor `move`. ponytail: the geometry comes from [paneBounds] so it cannot drift from the
     * launcher's, but the resolve/exported fields `openLine` logs are the launcher's own path.
     */
    private fun openPane(context: Context, pkg: String): String {
        if (pkg.isEmpty()) return "probe pane no pkg"
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            ?: return "probe pane no launch intent $pkg"
        val bounds = paneBounds(context.resources.displayMetrics.density)
        val options = runCatching {
            ActivityOptions.makeCustomAnimation(context, 0, 0).apply { setLaunchBounds(bounds) }
        }.getOrNull()
        val mode = options?.applyFreeformMode() ?: "none"
        context.sendBroadcast(Intent("action.hcn.launcher.freeform.start"))
        val outcome = try {
            context.startActivity(launch, options?.toBundle())
            context.sendBroadcast(Intent("action.hcn.launcher.freeform.move"))
            "ok"
        } catch (e: Throwable) {
            "${e.javaClass.simpleName}: ${e.message}"
        }
        return "probe pane $pkg bounds=$bounds mode=$mode start=$outcome"
    }
}
