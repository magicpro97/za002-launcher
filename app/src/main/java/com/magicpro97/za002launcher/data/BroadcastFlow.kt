package com.magicpro97.za002launcher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer

/** Runs a collector inside the callback that delivers the event, outside the queue Dispatchers.Unconfined keeps. */
internal object OnDeliveringThread : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
}

/**
 * Exported broadcasts for [actions] as a cold flow, received on the main thread. A registration the
 * platform refuses goes to [onRefused] and completes the flow empty. The buffer is unlimited because
 * [listenerFlow] drops what does not fit, and a parking or climate event must never be dropped.
 */
internal fun Context.broadcastFlow(vararg actions: String, onRefused: (Throwable) -> Unit): Flow<Intent> =
    listenerFlow<Intent> { sink ->
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { intent?.let(sink) }
        }
        val filter = IntentFilter().apply { actions.forEach(::addAction) }
        runCatching {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }.onFailure(onRefused).map { { try { unregisterReceiver(receiver) } catch (_: Throwable) {} } }.getOrNull()
    }.buffer(Channel.UNLIMITED)
