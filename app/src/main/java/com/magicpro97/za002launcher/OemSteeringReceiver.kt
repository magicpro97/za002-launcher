package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.gear.GearSource
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.magicpro97.za002launcher.domain.ACTION_MCU_ACC
import com.magicpro97.za002launcher.domain.EXTRA_ACC_STATUS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.json.JSONTokener

/** Mechanical lock is about 540 (the log peaks at 530). Past that is overshoot; past this, garbage. */
private const val STEERING_GARBAGE = 1_080

internal data class SteeringPacket(val rawAngle: Int, val speed: Int) {
    companion object {
        fun parse(payload: String?): SteeringPacket? = runCatching { read(payload) }.getOrNull()

        /** The exception message is the reject reason written to the probe log. */
        fun read(payload: String?): SteeringPacket {
            requireNotNull(payload) { "no-payload" }
            require(payload.length <= 256) { "too-long" }
            val tokens = JSONTokener(payload)
            val json = requireNotNull(tokens.nextValue() as? JSONObject) { "not-json" }
            require(tokens.nextClean() == '\u0000') { "trailing-data" }
            val angle = requireNotNull(json.opt("angle") as? Int) { "angle-type" }
            val speed = requireNotNull(json.opt("speed") as? Int) { "speed-type" }
            // ReverseGuidelineMath clamps to full lock, so an overshoot still draws the right curve.
            require(angle in -STEERING_GARBAGE..STEERING_GARBAGE) { "angle-range" }
            require(speed in 0..300) { "speed-range" }
            return SteeringPacket(angle, speed)
        }
    }
}

internal data class SteeringSample(val packet: SteeringPacket, val receivedAtMs: Long)

/**
 * Last known steering angle. The OEM app only broadcasts changes, so the angle seen while driving is
 * still the angle when R is selected. It does not depend on reverse, which flickers between sources.
 * Unknown only before the first packet and after [forget].
 */
internal class ReverseSteeringSession {
    private val _sample = MutableStateFlow<SteeringSample?>(null)
    val sample = _sample.asStateFlow()

    /** A bad packet (null) says nothing about the wheel, so it leaves the last angle alone. */
    fun accept(packet: SteeringPacket?, now: Long) {
        if (packet != null) _sample.value = SteeringSample(packet, now)
    }

    /** The wheel may move unseen from here on. Returns the angle that was dropped, if any. */
    fun forget(): Int? = _sample.value?.packet?.rawAngle.also { _sample.value = null }
}

/** At most one line per [gapMs], carrying how many were swallowed since the previous one. */
internal class LogBudget(private val gapMs: Long) {
    private var lastMs: Long? = null
    private var count = 0

    /** Events since the last line including this one, or null to stay quiet. */
    fun hit(now: Long): Int? {
        count++
        val last = lastMs
        if (last != null && now - last < gapMs) return null
        lastMs = now
        return count.also { count = 0 }
    }
}

/** Lives as long as the process: a replaced activity must not lose the angle or register twice. */
internal class OemSteeringReceiver(
    context: Context,
    private val appLog: AppLog,
    private val session: ReverseSteeringSession,
    private val gearSource: GearSource,
) {
    private val context = context.applicationContext
    private var lastLogMs: Long? = null
    private val rejects = LogBudget(10_000L)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION || isInitialStickyBroadcast) return
            val now = SystemClock.elapsedRealtime()
            val payload = runCatching { intent.getStringExtra(EXTRA) }.getOrNull()
            val packet = runCatching { SteeringPacket.read(payload) }.getOrElse { bad ->
                rejects.hit(now)?.let {
                    appLog.writeProbe("steer reject why=${bad.message} count=$it kept=${session.sample.value?.packet?.rawAngle} " +
                        "payload=${payload?.take(80)?.replace('\n', ' ')}")
                }
                return
            }
            session.accept(packet, now)
            val previous = lastLogMs
            if (previous == null || now - previous >= 1_000) {
                lastLogMs = now
                appLog.writeProbe("steer rx rawAngle=${packet.rawAngle} speed=${packet.speed} gear=${if (gearSource.reversing) "R" else gearSource.gear}")
            }
        }
    }

    /** Ignition off or CAN adapter unplugged. Both are rare and log only when an angle was dropped. */
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_MCU_ACC -> if (!intent.getBooleanExtra(EXTRA_ACC_STATUS, true)) forget("acc-off")
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    @Suppress("DEPRECATION")
                    val vendor = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)?.vendorId
                    if (vendor == VID_FTDI || vendor == VID_PROLIFIC) forget("usb-can-detached")
                }
            }
        }
    }

    private fun forget(why: String) {
        session.forget()?.let { appLog.writeProbe("steer angle cleared why=$why was=$it") }
    }

    fun start() {
        runCatching {
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(ACTION), "android.permission.WRITE_SECURE_SETTINGS",
                null, ContextCompat.RECEIVER_EXPORTED,
            )
            ContextCompat.registerReceiver(
                context, powerReceiver,
                IntentFilter(ACTION_MCU_ACC).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) },
                ContextCompat.RECEIVER_EXPORTED,
            )
        }.onFailure { appLog.writeProbe("steer receiver registration failed: ${it.javaClass.simpleName}") }
    }

    companion object {
        const val ACTION = "com.percherry.roundadas.LOOK_AROUND_360_CAN_DataEvent"
        const val EXTRA = "steering_wheel"
    }
}
