package com.magicpro97.za002launcher.data

import android.content.Context
import android.os.Handler
import com.magicpro97.za002launcher.data.battery.BatterySource
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.speed.readMirroredSpeed
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.gearText
import com.magicpro97.za002launcher.domain.mirrorPollMs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val MIRROR_GEAR_KEY = "key_can_gear"

/**
 * Settings mirror sampling and publication. One handler owned by CarSignals, one scheduled poll.
 * Read outside the lifecycle lock; check active at each memory-only publication. Gear refresh
 * stays independent of USB fallback suppression and optional OEM IPC. Claim, release and clear happen
 * inside the caller's lifecycle transaction, on the same lock as the refresh commits.
 */
internal class VehicleMirror(
    private val context: Context,
    private val handler: Handler,
    private val lifecycle: Any,
    private val owner: Any,
    private val gearSource: GearSource,
    private val isActive: () -> Boolean,
    private val usbLive: () -> Boolean,
    private val fillFallbackClimate: () -> Unit,
) {
    private val _canSpeed = MutableStateFlow<Int?>(null)
    val canSpeed = _canSpeed.asStateFlow()
    private val _gear = MutableStateFlow<String?>(null)
    val gear = _gear.asStateFlow()
    private val batterySource = BatterySource(context)
    private val _battery = MutableStateFlow(Reading<Int>(null, null))
    val battery = _battery.asStateFlow()

    private val poll = Runnable { refresh() }

    fun claim() {
        gearSource.claimMirror(owner)
    }

    fun release() {
        gearSource.releaseMirror(owner)
    }

    fun clear() {
        _canSpeed.value = null
        _gear.value = null
        _battery.value = Reading(null, null)
    }

    fun cancelPoll() = handler.removeCallbacks(poll)

    fun refresh() {
        if (!isActive()) return
        val sysGear = context.readSettingsInt(MIRROR_GEAR_KEY)?.let(::gearText)
        synchronized(lifecycle) {
            if (!isActive()) return
            gearSource.publishMirror(owner, sysGear)
            _gear.value = sysGear
        }
        val live = usbLive()
        if (!live) {
            val speed = context.readMirroredSpeed()
            val battery = batterySource.read()
            synchronized(lifecycle) {
                if (!isActive()) return
                _canSpeed.value = speed
                _battery.value = battery
            }
            fillFallbackClimate()
        }
        synchronized(lifecycle) {
            if (!isActive()) return
            handler.removeCallbacks(poll)
            handler.postDelayed(poll, mirrorPollMs(usbLive = live))
        }
    }
}
