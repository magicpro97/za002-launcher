package com.magicpro97.za002launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.util.Log
import com.hcn.autocan.aidl.IAirCallBack
import com.hcn.autocan.aidl.IAirCtrlServices
import com.magicpro97.za002launcher.AUTOCAN_PACKAGE
import com.magicpro97.za002launcher.AUTOCAN_SERVICE
import com.magicpro97.za002launcher.CAR_LOG
import com.magicpro97.za002launcher.binderCall
import com.magicpro97.za002launcher.procGroupsLine

private const val AUTOCAN_ACTION = "com.hcn.autocan.CanService"
private const val RETRY_MIN_MS = 1_000L
private const val RETRY_MAX_MS = 30_000L

/** Binds AutoCan's climate service and binds it again, 1 s to 30 s apart, whenever it is lost. */
internal class AutoCanLink(
    private val context: Context,
    private val handler: Handler,
    private val connection: ServiceConnection,
    private val callback: IAirCallBack,
    private val probe: (String) -> Unit,
) {
    private var bound = false
    private var retryMs = RETRY_MIN_MS
    var service: IAirCtrlServices? = null

    /** Unbind first: a dead AutoCan keeps the old ServiceConnection, so a plain bind is a no-op. */
    private val retry = Runnable { unbind(); bind() }

    fun registered(remote: IAirCtrlServices) { service = remote; retryMs = RETRY_MIN_MS }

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

    fun unbind() {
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

    fun retryLater() {
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, retryMs)
        retryMs = (retryMs * 2).coerceAtMost(RETRY_MAX_MS)
    }
}
