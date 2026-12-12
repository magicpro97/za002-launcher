package com.magicpro97.za002launcher.detect

import android.content.Context
import android.content.Intent

/**
 * What the screen-capture overlay is allowed to do, remembered across activity and service alike.
 *
 * [enabled] is the owner's standing choice: only the detect screen's own start/stop sets it, and it
 * survives a reboot. [consent] is the MediaProjection grant, which the platform only hands out from
 * a foreground dialog - so it lives in the process only and is never re-asked behind the owner's
 * back. [live] is the service actually capturing right now.
 *
 * The old launcher asked for projection on every resume and restarted the overlay on every resume,
 * which is why the warnings appeared over the 360 app while the launcher was hidden.
 */
internal object DetectGate {

    @Volatile
    var consent: Intent? = null

    @Volatile
    var live = false

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "detect"

    /** Off by default: a fresh install never draws an overlay until the owner turns detection on. */
    private const val KEY_ENABLED = "capture_enabled"
}
