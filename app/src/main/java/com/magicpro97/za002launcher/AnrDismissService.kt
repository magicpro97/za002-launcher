package com.magicpro97.za002launcher

import android.accessibilityservice.AccessibilityService
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.magicpro97.za002launcher.domain.AnrDialogPolicy

/** Opt-in dismissal of framework ANRs. Never use dialog text as a click target. */
class AnrDismissService : AccessibilityService() {
    private var lastClickMs: Long? = null

    override fun onInterrupt() = Unit

    @Suppress("DEPRECATION") // Nodes are pooled through API 32.
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != "android") return
        val root = rootInActiveWindow ?: return
        val nodes = mutableListOf(root)
        try {
            if (root.packageName?.toString() != "android" || root.windowId != event.windowId) return
            var index = 0
            while (index < nodes.size) {
                val node = nodes[index++]
                if (nodes.size + node.childCount > 128) return
                repeat(node.childCount) { i -> node.getChild(i)?.let(nodes::add) }
            }
            fun matches(id: String) = nodes.filter {
                it.isVisibleToUser && it.packageName?.toString() == "android" &&
                    it.viewIdResourceName?.endsWith("/$id") == true
            }
            val close = matches("aerr_close")
            val wait = matches("aerr_wait")
            if (close.isEmpty() && wait.isEmpty()) return
            val title = matches("alertTitle").singleOrNull()?.text?.toString()
            val now = SystemClock.elapsedRealtime()
            val reason = AnrDialogPolicy.skipReason(
                close.size == 1, wait.size == 1, title, now, lastClickMs, protectedLabels(),
            )
            if (reason != null) return skip(reason)
            val button = close.single()
            if (!button.refresh() || !button.isVisibleToUser || !button.isEnabled || !button.isClickable ||
                button.viewIdResourceName?.endsWith("/aerr_close") != true
            ) return skip("close_unavailable")
            lastClickMs = now
            if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Log.i(TAG, "anr auto-close window=${event.windowId}")
            } else skip("click_failed")
        } finally {
            nodes.forEach { it.recycle() }
        }
    }

    // OEM and localized labels (e.g. AVM) may bear no resemblance to the package name.
    private fun protectedLabels() = AnrDialogPolicy.protectedPackages.mapNotNull { name ->
        try {
            packageManager.getApplicationInfo(name, 0).loadLabel(packageManager).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }.toSet()

    private fun skip(reason: String) {
        Log.i(TAG, "anr skip reason=$reason")
    }

    private companion object {
        const val TAG = "AnrDismissService"
    }
}
