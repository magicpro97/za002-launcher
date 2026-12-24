package com.magicpro97.za002launcher.data.battery

import com.magicpro97.za002launcher.data.MCU_IFACE
import com.magicpro97.za002launcher.data.binderCallLine
import com.magicpro97.za002launcher.data.binderMatches
import com.magicpro97.za002launcher.data.canLayerLine
import com.magicpro97.za002launcher.data.procGroupsLine
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.carsource.IMcuManager

/** The traction battery without the USB bus. */
internal class BatterySource(private val context: Context, private val probe: (String) -> Unit, private val onConnected: () -> Unit) {
    // The vendor MCU battery service. Bound best-effort; a normal app's call fails (uid system is
    // required), and the emulator has no such service, so both paths fall back to the settings key.
    private var mcuBound = false
    var mcu: IMcuManager? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            try {
                val b = binder
                if (b == null || !binderMatches(b, MCU_IFACE, { probe(it) })) return
                mcu = IMcuManager.Stub.asInterface(b)
                onConnected()
            } catch (e: Exception) {
                probe(binderCallLine("mcu onServiceConnected", e))
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            mcu = null
        }
    }

    /**
     * Best-effort bind to a manifest-declared MCU battery service.
     *
     * Do NOT bind `ServiceManager.getService("mcu_service")` here: on ZA002 (`ivicar.apk`),
     * `android.carsource.IMcuManager` transaction 1 is `setcallback(IMcuListener, int)` (calling our
     * 1-method stub throws remote `NullPointerException` on the main thread), and transaction 8
     * `getBattery()` returns 12V accessory voltage (`12.0f` V), not EV battery percent.
     */
    fun bind() {
        if (mcu != null || mcuBound) return
        val query = Intent(MCU_IFACE)
        val resolved = context.packageManager.resolveService(query, 0)?.serviceInfo
        if (resolved == null) {
            probe(canLayerLine("mcu", "empty"))
            return
        }
        val explicit = Intent(MCU_IFACE).setComponent(ComponentName(resolved.packageName, resolved.name))
        probe(procGroupsLine("$MCU_IFACE mcu"))
        mcuBound = try {
            context.bindService(explicit, connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            probe(binderCallLine("mcu bindService", e))
            false
        }
    }

    fun unbind() {
        if (!mcuBound) return
        try {
            context.unbindService(connection)
        } catch (e: IllegalArgumentException) {
            // Not registered: nothing to release.
        }
        mcuBound = false
        mcu = null
    }
}
