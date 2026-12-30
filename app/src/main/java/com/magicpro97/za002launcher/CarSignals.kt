package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.CAR_LOG
import com.magicpro97.za002launcher.data.battery.BatterySource
import com.magicpro97.za002launcher.data.binderCallLine
import com.magicpro97.za002launcher.data.climate.ACTION_AIR_INFO
import com.magicpro97.za002launcher.data.climate.ClimateSource
import com.magicpro97.za002launcher.data.climate.ClimateIpcOwner
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.parking.ACTION_MCU_PARKING
import com.magicpro97.za002launcher.data.parking.ParkingSource
import com.magicpro97.za002launcher.data.speed.readMirroredSpeed
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import com.magicpro97.za002launcher.data.listenBroadcasts
import com.magicpro97.za002launcher.data.readSettingsInt
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.drivingState
import com.magicpro97.za002launcher.domain.gearText
import com.magicpro97.za002launcher.domain.mirrorPollMs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val GEAR_KEY = "key_can_gear"
/**
 * Read-only vehicle signals: climate over AutoCan's exported AIDL service, the values AutoCan
 * mirrors into Settings.System (speed, gear, battery), and GPS as the speed fallback.
 *
 * Listens only. Nothing here writes to the car - airCtrl is never sent - the service is bound when
 * the home starts and released on destroy. A build without AutoCan (the emulator) resolves no
 * service: the pane keeps its dashes and the reason goes to logcat under [CAR_LOG].
 *
 * ponytail: gear, doors, trunk, outdoor temperature and every light but the headlight have no
 * broadcast, provider or AIDL on this unit - they live only inside AutoCan's own CAN decoder - so
 * they are not modelled here.
 */
class CarSignals internal constructor(
    context: Context,
    private val a11y: CanAccessibilityBridge,
    private val gearSource: GearSource,
    private val drivingLock: DrivingLock,
    private val usbCan: Vf3UsbCan,
    private val climateOwner: ClimateIpcOwner = ClimateIpcOwner.process,
    /** Same file probe as [CarProbe]: a bind that never delivers must be visible off-device. */
    private val probe: (String) -> Unit = {},
) {

    /** Speed AutoCan mirrors from the CAN bus, null when the key is absent (the pane falls back to GPS). */
    private val _canSpeed = MutableStateFlow<Int?>(null)
    val canSpeed: StateFlow<Int?> = _canSpeed.asStateFlow()

    /** Gear as the vendor's own Util.setGear prints it, null for its "invaluable" (-1). */
    private val _gear = MutableStateFlow<String?>(null)
    val gear: StateFlow<String?> = _gear.asStateFlow()

    private val parkingSource = ParkingSource(probe)
    val parking: StateFlow<Reading<Boolean>> = parkingSource.reading

    private val appContext: Context = context.applicationContext

    /** Live VF3 CAN frame from the ZA002 internal USB-Serial adapter (19200 8N1), null if absent. */
    val usbFrame: StateFlow<Vf3CanFrame?> = usbCan.frame

    /** Live diagnostic status of the VF3 USB-Serial CAN connection. */
    val usbStatus: StateFlow<UsbCanStatus> = usbCan.status

    /** Wakes the USB-CAN reader and optionally re-prompts for USB host permission. */
    fun reconnectUsbCan(forcePermissionPrompt: Boolean = false) {
        usbCan.requestReconnect(forcePermissionPrompt)
    }
    private val workerThread = HandlerThread("car-signals").apply { start() }
    private val handler = Handler(workerThread.looper)
    private val lifecycle = Any() // protects only state publication; never hold across IPC or I/O
    @Volatile private var active = false
    private var closed = false
    private val poll = Runnable { readMirrors() }

    internal val climateSource = ClimateSource(appContext, climateOwner.handler, probe)
    val climate: StateFlow<Reading<ClimateState>> = climateSource.reading

    private val batterySource = BatterySource(appContext)
    private val _battery = MutableStateFlow(Reading<Int>(null, null))
    val battery: StateFlow<Reading<Int>> = _battery.asStateFlow()

    private fun onVendorBroadcast(intent: Intent) {
        when (intent.action) {
            ACTION_AIR_INFO -> climateSource.onBroadcast(intent)
            ACTION_MCU_PARKING -> synchronized(lifecycle) {
                if (active) parkingSource.onBroadcast(intent)
            }
        }
    }

    private var unregisterBroadcast: (() -> Unit)? = null

    private val startTask = Runnable {
        if (!active) return@Runnable
        readMirrors()
        if (unregisterBroadcast == null) {
            unregisterBroadcast = runCatching {
                appContext.listenBroadcasts(ACTION_AIR_INFO, ACTION_MCU_PARKING) { if (active) onVendorBroadcast(it) }
            }.onFailure { probe(binderCallLine("air broadcast register", it)) }.getOrNull()
        }
    }

    fun start() {
        synchronized(lifecycle) {
            if (closed) return
            if (active) {
                handler.removeCallbacks(startTask)
                handler.post(startTask)
                return
            }
            active = true
            gearSource.claimMirror(this)
            climateSource.activate()
        }
        usbCan.start(this)
        handler.post(startTask)
        climateOwner.start(climateSource)
    }

    fun stop() {
        synchronized(lifecycle) {
            if (closed) return
            closed = true
            active = false
            gearSource.releaseMirror(this)
            parkingSource.clear()
            _canSpeed.value = null
            _gear.value = null
            _battery.value = Reading(null, null)
        }
        climateOwner.stop(climateSource)
        usbCan.stop(this)
        handler.removeCallbacks(startTask)
        handler.removeCallbacks(poll)
        handler.post {
            unregisterBroadcast?.invoke()
            unregisterBroadcast = null
            workerThread.quitSafely()
        }
    }

    internal fun drivingState(now: Long): DrivingState =
        drivingLock.driving.value.drivingState(now, gearSource.reversing, _canSpeed.value)

    /**
     * Settings.System is where AutoCan puts speed, gear and battery (`Settings$System.putInt` in its
     * CanService and decoders), so a plain read needs no permission and no AIDL. Polled because the
     * mirror has no change notification. No undocumented MCU traction battery call is admitted.
     */
    private fun readMirrors() {
        if (!active) return
        val sysGear = appContext.readSettingsInt(GEAR_KEY)?.let(::gearText)
        synchronized(lifecycle) {
            if (!active) return
            gearSource.publishMirror(this, sysGear)
            _gear.value = sysGear
        }
        val usbLive = usbFrame.value != null
        if (!usbLive) {
            val speed = appContext.readMirroredSpeed()
            val battery = batterySource.read()
            synchronized(lifecycle) {
                if (!active) return
                _canSpeed.value = speed
                _battery.value = battery
            }
            a11y.climate.value?.let(climateSource::fillFrom)
        }
        synchronized(lifecycle) {
            if (!active) return
            handler.removeCallbacks(poll)
            handler.postDelayed(poll, mirrorPollMs(usbLive = usbLive))
        }
    }
}
