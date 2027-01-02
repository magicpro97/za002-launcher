package com.magicpro97.za002launcher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/** Critical runtime receiver: no mailbox between the delivered event and state application. */
internal fun Context.listenBroadcasts(vararg actions: String, sink: (Intent) -> Unit): () -> Unit {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { intent?.let(sink) }
    }
    ContextCompat.registerReceiver(this, receiver, IntentFilter().apply { actions.forEach(::addAction) },
        ContextCompat.RECEIVER_EXPORTED)
    return { try { unregisterReceiver(receiver) } catch (_: IllegalArgumentException) {} }
}
