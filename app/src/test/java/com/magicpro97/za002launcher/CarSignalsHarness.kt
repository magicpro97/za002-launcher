package com.magicpro97.za002launcher

import android.carsource.IMcuManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.provider.Settings
import com.hcn.autocan.aidl.IAirCallBack
import com.hcn.autocan.aidl.IAirCtrlServices
import com.magicpro97.za002launcher.data.AIR_IFACE
import com.magicpro97.za002launcher.data.MCU_IFACE
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import java.lang.reflect.Proxy
import java.util.Collections
import kotlinx.coroutines.flow.MutableStateFlow

/** The real [CarSignals] on a virtual clock, with the platform it binds, listens to and polls faked. */
internal class CarSignalsHarness : AutoCloseable {
    val clock = Handler.Clock().also { Handler.clock = it }
    val probes: MutableList<String> = Collections.synchronizedList(mutableListOf<String>())
    private val threads: MutableMap<String, Thread> = Collections.synchronizedMap(mutableMapOf<String, Thread>())
    val prefs = mutableMapOf<String, String>()
    var prefsFailure: RuntimeException? = null
    var beforeCacheWrite: (() -> Unit)? = null
    val bus = TestBus()
    val a11y = CanAccessibilityBridge()

    var autoCanInstalled = true
    var mcuInstalled = false
    var bindResult: () -> Boolean = { true }
    val airBinds = mutableListOf<ServiceConnection>()
    val mcuBinds = mutableListOf<ServiceConnection>()
    var unbinds = 0

    var registerResult: () -> Unit = {}
    val receivers = mutableListOf<BroadcastReceiver>()
    var registrations = 0
    var unregistrations = 0

    val air = FakeAir()
    val context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getPackageManager() = object : PackageManager() {
            override fun resolveService(intent: Intent, flags: Int): ResolveInfo? =
                ResolveInfo().takeIf { if (intent.isMcu()) mcuInstalled else autoCanInstalled }?.apply {
                    serviceInfo = ServiceInfo().apply { packageName = "vendor"; name = "vendor.Service" }
                }
        }

        override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
            (if (service.isMcu()) mcuBinds else airBinds) += conn
            return service.isMcu() || bindResult()
        }

        override fun unbindService(conn: ServiceConnection) { unbinds++ }

        override fun registerReceiver(
            receiver: BroadcastReceiver?, filter: IntentFilter?, permission: String?, scheduler: Handler?,
        ): Intent? {
            // Vf3UsbCan registers its own receiver from the same context; only CarSignals' one counts.
            if (receiver!!.javaClass.name.contains("Vf3UsbCan")) return null
            registrations++
            check(scheduler == null) { "climate and parking must stay on the main thread" }
            registerResult()
            receivers += receiver
            return null
        }

        override fun unregisterReceiver(receiver: BroadcastReceiver?) {
            if (receivers.remove(receiver)) unregistrations++
        }

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            prefsFailure?.let { throw it }
            return prefsFile(name)
        }
    }

    val signals: CarSignals = CarSignals(context, a11y, bus.gears, bus.lock, Vf3UsbCan(context, bus.router), com.magicpro97.za002launcher.data.climate.ClimateIpcOwner(Handler())) {
        probes += it
        threads["${probes.size} $it"] = Thread.currentThread()
    }

    /** Runs what start() posted, without letting the 1 s poll come round again. */
    fun start() { signals.start(); clock.advance(0) }

    fun setting(key: String, value: Int?) {
        if (value == null) Settings.System.values.remove(key) else Settings.System.values[key] = value
    }

    @Suppress("UNCHECKED_CAST")
    fun usbFrame(frame: Vf3CanFrame?) {
        val usb = CarSignals::class.java.getDeclaredField("usbCan").apply { isAccessible = true }.get(signals)
        val flow = Vf3UsbCan::class.java.getDeclaredField("_frame").apply { isAccessible = true }.get(usb)
        (flow as MutableStateFlow<Vf3CanFrame?>).value = frame
    }

    fun broadcast(action: String, vararg extras: Pair<String, Any?>) {
        val bundle = Bundle().apply { extras.forEach { (k, v) -> put(k, v) } }
        val intent = Intent(action).withExtras(bundle)
        receivers.toList().forEach { it.onReceive(context, intent) }
    }

    fun connectMcu(battery: () -> Int) = mcuBinds.last().onServiceConnected(
        null,
        binder(MCU_IFACE, object : IMcuManager {
            override fun getBattery() = battery()
            override fun asBinder(): IBinder? = null
        }),
    )

    fun scheduleAir(iface: String = AIR_IFACE) {
        val connection = airBinds.last()
        connection.onServiceConnected(null, binder(iface, air))
    }

    fun connectAir(iface: String = AIR_IFACE) { scheduleAir(iface); clock.advance(0) }

    fun disconnectAir() {
        val connection = airBinds.last()
        connection.onServiceDisconnected(null)
        clock.advance(0)
    }

    fun probed(prefix: String) = synchronized(probes) { probes.filter { it.startsWith(prefix) } }

    fun probeThreads(prefix: String) = synchronized(threads) {
        threads.filterKeys { it.substringAfter(' ').startsWith(prefix) }.values.toSet()
    }

    override fun close() {
        signals.stop()
        clock.advance(0)
        Handler.clock = null
        Settings.System.values.clear()
        Settings.System.beforeRead = null
    }

    private fun Intent.isMcu() = action == MCU_IFACE

    private fun binder(iface: String, local: Any) = fake<IBinder> { _, method, _ ->
        when (method) {
            "getInterfaceDescriptor" -> iface
            "queryLocalInterface" -> local
            else -> null
        }
    }

    private fun prefsFile(name: String): SharedPreferences = fake { _, method, args ->
        when (method) {
            "getString" -> prefs["$name/${args[0]}"] ?: args[1]
            "edit" -> fake<SharedPreferences.Editor> { self, call, values ->
                if (call == "putString") self.also { beforeCacheWrite?.invoke(); prefs["$name/${values[0]}"] = values[1] as String } else null
            }
            else -> error("unexpected $method")
        }
    }

    class FakeAir : IAirCtrlServices {
        var onRegister: () -> Unit = {}
        var callback: IAirCallBack? = null
        var registers = 0
        var unregisters = 0
        override fun airCtrl(ctrlId: Int, action: Int) = error("the launcher only listens")
        override fun registerCallBack(callback: IAirCallBack?) {
            registers++
            onRegister()
            this.callback = callback
        }
        override fun unRegisterCallBack(callback: IAirCallBack?) {
            unregisters++
            if (this.callback === callback) this.callback = null
        }
        override fun asBinder(): IBinder? = null
    }

    private inline fun <reified T> fake(crossinline call: (Any, String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, args ->
            call(self, method.name, args ?: emptyArray())
        } as T
}
