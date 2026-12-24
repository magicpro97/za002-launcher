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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import com.magicpro97.za002launcher.data.AIR_IFACE
import com.magicpro97.za002launcher.data.AUTOCAN_PACKAGE
import com.magicpro97.za002launcher.data.AUTOCAN_SERVICE
import com.magicpro97.za002launcher.data.CAR_LOG
import com.magicpro97.za002launcher.data.binderCall
import com.magicpro97.za002launcher.data.binderCallLine
import com.magicpro97.za002launcher.data.binderMatches
import com.magicpro97.za002launcher.data.listenerFlow
import com.magicpro97.za002launcher.data.procGroupsLine

private const val AUTOCAN_ACTION = "com.hcn.autocan.CanService"
private const val RETRY_MIN_MS = 1_000L
private const val RETRY_MAX_MS = 30_000L

internal sealed interface AirEvent {
    class Frame(val air: AIR) : AirEvent
    class Linked(val binder: IBinder, val remote: IAirCtrlServices) : AirEvent
    data object Lost : AirEvent
}

/** Binds AutoCan's climate service and binds it again, 1 s to 30 s apart, whenever it is lost. */
internal class AutoCanLink(
    private val context: Context,
    private val handler: Handler,
    private val probe: (String) -> Unit,
) {
    private var bound = false
    private var retryMs = RETRY_MIN_MS
    private var service: IAirCtrlServices? = null

    /** Unbind first: a dead AutoCan keeps the old ServiceConnection, so a plain bind is a no-op. */
    private val retry = Runnable { unbind(); bind() }

    @Volatile private var emit: (AirEvent) -> Unit = {}

    private val callback = object : IAirCallBack.Stub() {
        override fun CallBackEvent(air: AIR?) { if (air != null) emit(AirEvent.Frame(air)) }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            try {
                val b = binder
                if (b == null || !binderMatches(b, AIR_IFACE, { probe(it) })) {
                    retryLater()
                    return
                }
                val remote = IAirCtrlServices.Stub.asInterface(b)
                if (remote == null) {
                    Log.w(CAR_LOG, "AutoCan bound but returned no IAirCtrlServices binder")
                    probe("air bound but no IAirCtrlServices binder")
                    retryLater()
                    return
                }
                binderCall("registerCallBack", { probe(it) }) {
                    remote.registerCallBack(callback)
                    service = remote
                    retryMs = RETRY_MIN_MS
                    Log.i(CAR_LOG, "AutoCan bound, air callback registered")
                    probe("air bound, callback registered")
                }
                if (service == null) {
                    retryLater()
                    return
                }
                emit(AirEvent.Linked(b, remote))
            } catch (e: Exception) {
                probe(binderCallLine("air onServiceConnected", e))
                retryLater()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            emit(AirEvent.Lost)
            retryLater()
        }
    }

    /** Collecting binds, cancelling unbinds. Unlimited, because [listenerFlow] drops what does not fit. */
    val events: Flow<AirEvent> = listenerFlow<AirEvent> { sink ->
        emit = sink
        bind()
        ::unbind
    }.buffer(Channel.UNLIMITED)

    fun cancelRetry() = handler.removeCallbacks(retry)

    fun bind() {
        if (bound) return
        // Explicit component, and the action kept: CanService.onBind reads getAction() to decide
        // which binder it hands back (DATA_CTRL_SERVICE, or IAirCtrlServices for anything else).
        val intent = Intent(AUTOCAN_ACTION).setComponent(ComponentName(AUTOCAN_PACKAGE, AUTOCAN_SERVICE))
        if (context.packageManager.resolveService(intent, 0) == null) {
            Log.i(CAR_LOG, "no AutoCan CanService on this build")
            probe("air no CanService on this build")
            return
        }
        bound = try {
            probe(procGroupsLine("$AUTOCAN_PACKAGE/$AUTOCAN_SERVICE air"))
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(CAR_LOG, "bindService refused", e)
            probe("air bind refused ${e.javaClass.name}: ${e.message}")
            false
        }
        if (!bound) retryLater()
    }

    private fun unbind() {
        if (!bound) return
        binderCall("unRegisterCallBack", { probe(it) }) { service?.unRegisterCallBack(callback) }
        try {
            context.unbindService(connection)
        } catch (e: IllegalArgumentException) {
            // Not registered (the bind failed): nothing to release.
        }
        bound = false
        service = null
    }

    private fun retryLater() {
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, retryMs)
        retryMs = (retryMs * 2).coerceAtMost(RETRY_MAX_MS)
    }
}
