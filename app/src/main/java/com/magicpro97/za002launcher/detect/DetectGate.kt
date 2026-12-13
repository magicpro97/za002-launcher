package com.magicpro97.za002launcher.detect

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the screen-capture overlay is allowed to do, remembered across activity and service alike.
 *
 * [enabled] is the owner's standing choice: only the detect start/stop controls set it, and it
 * survives a reboot. [consent] is the MediaProjection grant, which the platform only hands out from
 * a foreground dialog - so it lives in the process only and is never re-asked behind the owner's
 * back. [live] / [liveFlow] report whether the service is actually capturing right now.
 */
internal object DetectGate {

    @Volatile
    var consent: Intent? = null

    private val _live = MutableStateFlow(false)
    val liveFlow: StateFlow<Boolean> = _live.asStateFlow()

    var live: Boolean
        get() = _live.value
        set(value) {
            _live.value = value
        }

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
