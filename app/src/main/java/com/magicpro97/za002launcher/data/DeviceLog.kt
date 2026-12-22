package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.CAR_LOG
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The launcher's own log file, under the app's private files dir; path is printed with each line. */
internal const val LAUNCHER_LOG_FILE = "launcher.log"

/**
 * Records whether this ROM really exposes Picture-in-Picture, with the numbers needed to read the
 * answer: hasSystemFeature(FEATURE_PICTURE_IN_PICTURE), smallestWidthDp and density. Written to
 * logcat and appended to files/launcher.log so the next install on the car can be checked without
 * trusting anyone's memory of what the ROM does.
 */
internal fun logPipCapability(context: Context) {
    val pip = context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    val config = context.resources.configuration
    val density = context.resources.displayMetrics.densityDpi
    val line = "pip=$pip smallestWidthDp=${config.smallestScreenWidthDp} densityDpi=$density " +
        "sdk=${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER} ${Build.MODEL} " +
        "at=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}"
    Log.i(CAR_LOG, line)
    val file = File(context.filesDir, LAUNCHER_LOG_FILE)
    runCatching { file.appendText(line + "\n") }
        .onFailure { Log.w(CAR_LOG, "cannot append to ${file.absolutePath}: ${it.message}") }
    Log.i(CAR_LOG, "capabilities logged to ${file.absolutePath}")
}
