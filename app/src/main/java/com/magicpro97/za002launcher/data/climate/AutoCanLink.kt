package com.magicpro97.za002launcher.data.climate

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.util.Log
import com.hcn.autocan.aidl.IAirCallBack
import com.hcn.autocan.aidl.IAirCtrlServices
import com.hcn.autocan.hiworld.gm.air.AIR
import com.magicpro97.za002launcher.data.AIR_IFACE
import com.magicpro97.za002launcher.data.AUTOCAN_PACKAGE
import com.magicpro97.za002launcher.data.AUTOCAN_SERVICE
import com.magicpro97.za002launcher.data.CAR_LOG
import com.magicpro97.za002launcher.data.binderCall
import com.magicpro97.za002launcher.data.binderCallLine
import com.magicpro97.za002launcher.data.binderMatches
import com.magicpro97.za002launcher.data.procGroupsLine

private const val AUTOCAN_ACTION = "com.hcn.autocan.CanService"
private const val RETRY_MIN_MS = 1_000L
private const val RETRY_MAX_MS = 30_000L

internal sealed interface AirEvent {
    class Frame(val air: AIR, val current: () -> Boolean = { true }) : AirEvent
    class Linked(val binder: IBinder, val remote: IAirCtrlServices) : AirEvent
    data object Lost : AirEvent
}

/** Optional climate IPC is serial on the process IPC owner. The platform delivers lifecycle
 * callbacks on main; those only retire the old token/clear state and update a one-slot typed
 * mailbox. Never enqueue/drop opaque Android framework executor runnables. */
internal class AutoCanLink(
    private val context: Context,
    private val handler: Handler,
    private val probe: (String) -> Unit,
) {
    private var bound = false
    private var retryMs = RETRY_MIN_MS
    private var service: IAirCtrlServices? = null
    private var callback: IAirCallBack? = null
    @Volatile private var connection: Binding? = null
    @Volatile private var running = false
    @Volatile private var ownerCurrent: () -> Boolean = { true }
    @Volatile private var emit: (AirEvent) -> Unit = {}
    private fun live() = running && ownerCurrent()

    private sealed interface Change {
        class Connected(val binder: IBinder?, val token: Any) : Change
        data object Lost : Change
    }

    /** One running + one pending typed service state for the single current binding.
     * The lock protects metadata/queue admission only, never an IPC operation. */
    private inner class Binding : ServiceConnection {
        private val lock = Any()
        @Volatile private var retired = false
        @Volatile private var token: Any? = null
        private var pending: Change? = null
        private var posted = false
        private val drain = Runnable {
            val change = synchronized(lock) {
                posted = false
                pending.also { pending = null }
            }
            if (!retired && live() && connection === this) when (change) {
                is Change.Connected -> register(this, change)
                Change.Lost -> retryLater()
                null -> Unit
            }
        }

        fun current(expected: Any) = !retired && live() && connection === this && token === expected

        private fun submit(change: Change) {
          synchronized(lock) {
            if (retired || !live() || connection !== this) return@synchronized
            val hadToken = token != null
            token = (change as? Change.Connected)?.token
            // Immediately clear old live state before any new registration can publish.
            if (hadToken || change === Change.Lost) emit(AirEvent.Lost)
            pending = change
            if (!posted) {
                posted = handler.post(drain)
                if (!posted) pending = null
            }
          }
        }

        fun retire() = synchronized(lock) {
            retired = true
            token = null
            pending = null
            handler.removeCallbacks(drain)
            posted = false
        }

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) =
            submit(Change.Connected(binder, Any()))
        override fun onServiceDisconnected(name: ComponentName?) = submit(Change.Lost)
        override fun onBindingDied(name: ComponentName?) = submit(Change.Lost)
        override fun onNullBinding(name: ComponentName?) = submit(Change.Lost)
    }

    private val retry = Runnable { if (live()) { unbind(); bind() } }

    fun start(ownerCurrent: () -> Boolean = { true }, sink: (AirEvent) -> Unit) {
        if (running || !ownerCurrent()) return
        this.ownerCurrent = ownerCurrent
        emit = sink
        running = true
        bind()
    }

    fun cancelRetry() {
        running = false
        connection?.retire()
        handler.removeCallbacks(retry)
    }

    fun stop() {
        cancelRetry()
        unbind()
        emit = {}
    }

    private fun bind() {
        if (!live() || bound) return
        val intent = Intent(AUTOCAN_ACTION).setComponent(ComponentName(AUTOCAN_PACKAGE, AUTOCAN_SERVICE))
        if (context.packageManager.resolveService(intent, 0) == null) {
            Log.i(CAR_LOG, "no AutoCan CanService on this build")
            probe("air no CanService on this build")
            return
        }
        val binding = Binding()
        connection = binding
        bound = try {
            probe(procGroupsLine("$AUTOCAN_PACKAGE/$AUTOCAN_SERVICE air"))
            context.bindService(intent, binding, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(CAR_LOG, "bindService refused", e)
            probe("air bind refused ${e.javaClass.name}: ${e.message}")
            false
        }
        if (!bound) retryLater()
    }

    private fun releaseCallback() {
        val cb = callback
        val remote = service
        callback = null
        service = null
        if (cb != null) binderCall("unRegisterCallBack", probe) { remote?.unRegisterCallBack(cb) }
    }

    private fun register(binding: Binding, change: Change.Connected) {
        if (!binding.current(change.token)) return
        // Retain old registration for cleanup even if intermediate disconnect was coalesced.
        releaseCallback()
        if (!binding.current(change.token)) return
        try {
            val binder = change.binder
            if (binder == null || !binderMatches(binder, AIR_IFACE, probe)) {
                retryLater(); return
            }
            val remote = IAirCtrlServices.Stub.asInterface(binder)
            if (remote == null || !binding.current(change.token)) {
                retryLater(); return
            }
            val cb = object : IAirCallBack.Stub() {
                override fun CallBackEvent(air: AIR?) {
                    if (air != null && binding.current(change.token))
                        emit(AirEvent.Frame(air) { binding.current(change.token) })
                }
            }
            // Retain even on a partial/throwing registration, so retirement attempts cleanup.
            callback = cb
            service = remote
            remote.registerCallBack(cb)
            if (binding.current(change.token)) {
                retryMs = RETRY_MIN_MS
                handler.removeCallbacks(retry)
                probe("air bound, callback registered")
                emit(AirEvent.Linked(binder, remote))
            } else releaseCallback()
        } catch (e: Exception) {
            probe(binderCallLine("air onServiceConnected", e))
            binding.retire()
            emit(AirEvent.Lost)
            retryLater()
        }
    }

    private fun unbind() {
        val old = connection
        connection = null
        old?.retire()
        releaseCallback()
        if (bound) {
            try { if (old != null) context.unbindService(old) } catch (_: IllegalArgumentException) {}
        }
        bound = false
    }

    private fun retryLater() {
        if (!live()) return
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, retryMs)
        retryMs = (retryMs * 2).coerceAtMost(RETRY_MAX_MS)
    }
}
