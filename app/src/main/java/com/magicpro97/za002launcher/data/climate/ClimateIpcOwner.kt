package com.magicpro97.za002launcher.data.climate

import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-lifetime optional IPC lane. One current source plus latest desired source, one
 * reconciliation runnable. A non-returning OEM call cannot create a replacement worker on
 * each HOME recreation. No polling while idle; retired source immediately stops publishing.
 */
internal class ClimateIpcOwner(val handler: Handler) {
    private val desired = AtomicReference<ClimateSource?>(null)
    private val pending = AtomicBoolean(false)
    private var current: ClimateSource? = null // worker only

    private val reconcile = Runnable {
        try {
            val old = current
            if (old !== desired.get()) {
                old?.unlink()
                current = null
                val next = desired.get()
                if (next != null) {
                    current = next
                    next.start()
                }
            }
        } finally {
            pending.set(false)
            if (current !== desired.get()) schedule()
        }
    }

    private fun schedule() {
        if (pending.compareAndSet(false, true) && !handler.post(reconcile)) pending.set(false)
    }

    fun start(source: ClimateSource) {
        desired.getAndSet(source)?.takeIf { it !== source }?.deactivate()
        schedule()
    }

    fun stop(source: ClimateSource) {
        source.deactivate()
        if (desired.compareAndSet(source, null)) schedule()
    }

    companion object {
        val process by lazy {
            ClimateIpcOwner(Handler(HandlerThread("car-climate-ipc").apply { start() }.looper))
        }
    }
}
