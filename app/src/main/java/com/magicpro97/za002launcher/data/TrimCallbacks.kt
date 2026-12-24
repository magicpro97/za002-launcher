package com.magicpro97.za002launcher.data

import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

/** In-memory caches that [com.magicpro97.za002launcher.Za002App] empties under memory pressure. */
@Singleton
internal class TrimCallbacks @Inject constructor() {
    private val callbacks = CopyOnWriteArrayList<() -> Unit>()

    fun register(callback: () -> Unit) { callbacks.addIfAbsent(callback) }

    fun unregister(callback: () -> Unit) { callbacks.remove(callback) }

    fun runAll() = callbacks.forEach { callback ->
        try {
            callback()
        } catch (_: Throwable) {
        }
    }
}
