package com.magicpro97.za002launcher.data.climate

import android.content.Context
import android.content.Intent
import com.magicpro97.za002launcher.data.AUTOCAN_PACKAGE

internal const val ACTION_START_AIR = "StartAirCondition"

/**
 * Opens the vendor's car screen (and triggers stock HLauncher's `StartAirCondition` broadcast).
 */
internal fun openVendorCanScreen(context: Context): String {
    try { context.sendBroadcast(Intent(ACTION_START_AIR)) } catch (_: Throwable) {}
    val intent = context.packageManager.getLaunchIntentForPackage(AUTOCAN_PACKAGE)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ?: return "no CanActivity on this build"
    return try {
        context.startActivity(intent)
        "start CanActivity ok"
    } catch (e: Throwable) {
        "start CanActivity ${e.javaClass.simpleName}: ${e.message}"
    }
}
