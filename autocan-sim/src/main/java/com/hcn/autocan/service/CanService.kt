package com.hcn.autocan.service

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.hcn.autocan.aidl.IAirCallBack
import com.hcn.autocan.aidl.IAirCtrlServices
import com.hcn.autocan.hiworld.gm.air.AIR
import java.util.Locale

/** Logcat tag for every push, so `adb logcat -s SimAutoCan` shows the stream the launcher receives. */
const val SIM_TAG = "SimAutoCan"

/**
 * The climate the sim is standing in for. A process-singleton so the activity edits it and the bound
 * service can replay it when the launcher registers before the activity has touched anything.
 */
object Sim {
    @Volatile var callback: IAirCallBack? = null
    // Demo defaults reproduce the acceptance screenshot on the first push (AC on, L22.5, R24.0,
    // fan 3, Gió 2). The panel sliders then drive any value; nothing here is car-specific.
    @Volatile var acOn: Boolean = true
    @Volatile var fan: Int = 3
    @Volatile var windMode: Int = 2
    @Volatile var leftTemp: Float = 22.5f
    @Volatile var rightTemp: Float = 24.0f

    private val main = Handler(Looper.getMainLooper())

    fun air(): AIR = AIR(
        powerFlag = if (acOn) 1 else 0,
        windLevel = fan,
        windMode = windMode,
        leftTempNum = tempText(leftTemp),
        rightTempNum = tempText(rightTemp),
        leftTempValue = leftTemp,
        rightTempValue = rightTemp,
    )

    /** Push the current state to the launcher's registered callback; a no-op until it registers. */
    fun push() {
        val cb = callback ?: run {
            Log.i(SIM_TAG, "push skipped: no callback registered")
            return
        }
        val air = air()
        try {
            cb.CallBackEvent(air)
            Log.i(
                SIM_TAG,
                "push powerFlag=${air.powerFlag} fan=${air.windLevel} windMode=${air.windMode} " +
                    "L=${air.leftTempNum} R=${air.rightTempNum}",
            )
        } catch (e: Exception) {
            Log.w(SIM_TAG, "push failed: $e")
        }
    }

    /** Re-push on the main thread once the binder call that registered the callback has returned. */
    fun pushAfterRegister() = main.post { push() }

    private fun tempText(t: Float): String = String.format(Locale.US, "%.1f", t)
}

/**
 * Test-only replacement for the vendor's `com.hcn.autocan` `CanService`. It hands back an
 * [IAirCtrlServices] binder and holds the launcher's callback; `airCtrl` is ignored because the
 * launcher only ever listens. Never installed on the car — the real APK is vendor-signed and wins.
 */
class CanService : Service() {

    private val binder = object : IAirCtrlServices.Stub() {
        override fun airCtrl(ctrlId: Int, action: Int) {
            Log.i(SIM_TAG, "airCtrl($ctrlId,$action) ignored")
        }

        override fun registerCallBack(cb: IAirCallBack?) {
            Sim.callback = cb
            Log.i(SIM_TAG, "registerCallBack stored=${cb != null}")
            // Deferred: pushing synchronously here would block on the launcher's own binder thread
            // (it is still inside registerCallBack), a self-deadlock.
            Sim.pushAfterRegister()
        }

        override fun unRegisterCallBack(cb: IAirCallBack?) {
            if (Sim.callback === cb) Sim.callback = null
            Log.i(SIM_TAG, "unRegisterCallBack")
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
