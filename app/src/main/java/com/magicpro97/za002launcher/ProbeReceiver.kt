package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.climate.openVendorCanScreen
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.di.applicationLog
import com.magicpro97.za002launcher.domain.pane.paneModeLine
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle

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
 * push an AIR frame; `pane` opens a package exactly where a tile would put it, on the same
 * [paneMode] decision the launcher takes, so the probe reads the real route and not a copy of it.
 */
class ProbeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val entries = context.appEntryPoints()
        val log = entries.appLog()
        val cmd = intent?.getStringExtra("cmd").orEmpty()
        log.writeProbe("probe cmd=$cmd")
        when (cmd) {
            "can" -> log.writeProbe("probe can ${openVendorCanScreen(context)}")
            // Every channel the vendor code leaves open, counted once a minute; the owner changes the
            // AC on the car's own panel while it runs and the log names the channel that moved.
            "air-scan" -> log.writeProbe("probe ${entries.airScan().start()}")
            "air-scan-stop" -> log.writeProbe("probe ${entries.airScan().stop()}")
            "pane" -> log.writeProbe(
                openPane(context, intent?.getStringExtra("pkg").orEmpty(), intent?.getStringExtra("cls")),
            )
        }
    }

    /**
     * One pane launch, the launcher's own order: mode decision, bounds, vendor `start`, launch,
     * vendor `move` (freeform only - a pinned PiP window never goes through the vendor service).
     * `cls` aims it at one activity of [pkg]; the launcher resolves the launch activity itself, so
     * that is only the emulator's stand-in for the unit's store app.
     */
    private fun openPane(context: Context, pkg: String, cls: String?): String {
        if (pkg.isEmpty()) return "probe pane no pkg"
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return "probe pane no launch intent $pkg"
        if (!cls.isNullOrEmpty()) {
            intent.setClassName(pkg, cls)
            val target = intent.component
            val info = target?.let { runCatching { context.packageManager.getActivityInfo(it, 0) }.getOrNull() }
            if (info == null || !info.exported) {
                return "probe pane refused non-exported $pkg/$cls"
            }
        }
        val component = intent.component ?: return "probe pane no component $pkg"
        val bounds = paneBounds(context.resources.displayMetrics.density)
        val rect = "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
        val log = context.applicationLog()
        val (mode, why) = paneMode(context, component)
        if (mode == null) {
            log.writeProbe(paneModeLine("fullscreen", why, bounds.left, bounds.top, bounds.right, bounds.bottom))
            return "probe pane $pkg mode=fullscreen why=$why bounds=$rect start=${startIt(context, intent, null)}"
        }
        val freeform = mode == WINDOWING_MODE_FREEFORM
        val options = runCatching {
            ActivityOptions.makeCustomAnimation(context, 0, 0).apply { setLaunchBounds(bounds) }
        }.getOrNull()
        val verdict = options?.applyPaneMode(mode) ?: "no options"
        // A pinned request the @hide setter refused never lands: the launch is a full-screen start.
        val denied = !freeform && verdict != "ok"
        val name = if (denied) "fullscreen" else paneModeName(mode)
        val verdictWhy = if (denied) "pip $verdict" else verdict
        log.writeProbe(paneModeLine(name, verdictWhy, bounds.left, bounds.top, bounds.right, bounds.bottom))
        if (freeform) context.sendBroadcast(Intent("action.hcn.launcher.freeform.start"))
        val outcome = startIt(context, intent, if (denied) null else options?.toBundle())
        if (freeform && outcome == "ok") {
            context.sendBroadcast(Intent("action.hcn.launcher.freeform.move"))
        }
        return "probe pane $pkg mode=$name why=$verdictWhy bounds=$rect start=$outcome"
    }

    private fun startIt(context: Context, intent: Intent, options: Bundle?): String = try {
        context.startActivity(intent, options)
        "ok"
    } catch (e: Throwable) {
        "${e.javaClass.simpleName}: ${e.message}"
    }
}
