package com.magicpro97.za002launcher

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView

// Android 10 RecentTasks.isVisibleRecentTask filters out ACTIVITY_TYPE_HOME. Keep
// MainActivity in the home stack for bounded panes and publish a standard document.
internal fun MainActivity.syncLauncherRecents(defaultHome: Boolean) {
    val manager = getSystemService(ActivityManager::class.java) ?: return
    val card = Intent(this, LauncherRecentsActivity::class.java)
    val tasks = manager.appTasks.associateWith { it.taskInfo?.baseIntent }
    val existing = tasks.filterValues { it?.component == card.component }
    // A normal app launch may already have a visible MainActivity task.
    val normalLaunch = tasks.values.filterNotNull().any {
        it.component == componentName && !it.hasCategory(Intent.CATEGORY_HOME)
    }
    if (!defaultHome || normalLaunch) {
        existing.keys.forEach { it.finishAndRemoveTask() }
        return
    }
    if (existing.isNotEmpty() || !intent.hasCategory(Intent.CATEGORY_HOME)) return

    card.addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
            Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS or Intent.FLAG_ACTIVITY_NO_USER_ACTION,
    )
    // No source activity token, so the card isn't affiliated with the hidden HOME task.
    applicationContext.startActivity(card, ActivityOptions.makeTaskLaunchBehind().toBundle())
}

class LauncherRecentsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(R.drawable.ic_launcher)
        })
    }

    // Ignore Back during the handoff. Window focus already forwards the card to HOME.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() = Unit

    // Launch-behind creates a preview without focus. Only forward when selected.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || isFinishing) return
        if (!isDefaultHome(this)) {
            finishAndRemoveTask()
            return
        }
        startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }
}
