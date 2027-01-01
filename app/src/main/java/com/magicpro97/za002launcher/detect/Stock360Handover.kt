package com.magicpro97.za002launcher.detect

import javax.inject.Inject
import javax.inject.Singleton

/** Camera ownership spans a submitted open through the matching device's onClosed. */
@Singleton
internal class Stock360Handover @Inject constructor() {
    private var nextToken = 0L
    @Volatile private var token: Long? = null
    val pendingOrActive get() = token != null
    private var active = false
    private var owners = 0
    private var onIdle: (() -> Unit)? = null

    private val _changes = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val changes: kotlinx.coroutines.flow.StateFlow<Long> = _changes

    @Synchronized fun blocked() = token != null

    @Synchronized fun begin(): Long? {
        if (blocked()) return null
        return (++nextToken).also { token = it; _changes.value++ }
    }

    @Synchronized fun cameraIdle() = owners == 0

    @Synchronized fun isPending(request: Long) = token == request && !active

    @Synchronized fun acquireCamera(): Boolean {
        if (blocked() || owners != 0) return false
        owners++
        return true
    }

    @Synchronized fun releaseCamera() {
        check(owners == 1)
        owners--
        onIdle?.also { onIdle = null }?.invoke()
    }

    @Synchronized fun awaitIdle(request: Long, callback: () -> Unit) {
        if (token != request || active) return
        if (cameraIdle()) callback() else onIdle = callback
    }

    @Synchronized fun activate(request: Long): Boolean {
        if (token != request || active || !cameraIdle()) return false
        active = true
        return true
    }

    @Synchronized fun returnToHome(): Boolean {
        val request = token ?: return false
        if (!active) return false
        return cancel(request)
    }

    @Synchronized fun cancel(request: Long): Boolean {
        if (token != request) return false
        token = null
        _changes.value++
        active = false
        onIdle = null
        return true
    }
}
