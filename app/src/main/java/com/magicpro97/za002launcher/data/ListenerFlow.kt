package com.magicpro97.za002launcher.data

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Callback listener (e.g. `LocationManager.requestLocationUpdates`) as a cold [Flow]. [register]
 * hooks the sink up and returns its unregister, or null when nothing was registered: the flow then
 * completes empty, as it does when [register] throws [SecurityException] (permission revoked) or
 * [IllegalArgumentException] (no such provider). Cancelling the collector unregisters once.
 */
internal fun <T> listenerFlow(register: (sink: (T) -> Unit) -> (() -> Unit)?): Flow<T> = callbackFlow {
    val unregister = try {
        register { trySend(it) }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
    if (unregister == null) {
        close()
        return@callbackFlow
    }
    awaitClose(unregister)
}
