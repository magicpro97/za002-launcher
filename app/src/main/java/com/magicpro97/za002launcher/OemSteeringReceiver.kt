package com.magicpro97.za002launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.json.JSONTokener

internal data class SteeringPacket(val rawAngle: Int, val speed: Int) {
    companion object {
        fun parse(payload: String?): SteeringPacket? {
            if (payload == null || payload.length > 256) return null
            return runCatching {
                val tokens = JSONTokener(payload)
                val json = tokens.nextValue() as? JSONObject ?: return null
                if (tokens.nextClean() != '\u0000') return null
                val angle = json.opt("angle") as? Int ?: return null
                val speed = json.opt("speed") as? Int ?: return null
                if (angle !in -540..540 || speed !in 0..300) return null
                SteeringPacket(angle, speed)
            }.getOrNull()
        }
    }
}

internal data class SteeringSample(val packet: SteeringPacket, val receivedAtMs: Long)

internal class ReverseSteeringSession {
    private var reversing = false
    private var enteredAtMs = 0L
    private val _sample = MutableStateFlow<SteeringSample?>(null)
    val sample = _sample.asStateFlow()

    fun updateReverse(active: Boolean, now: Long) {
        if (active == reversing) return
        reversing = active
        enteredAtMs = now
        _sample.value = null
    }

    fun accept(packet: SteeringPacket?, now: Long) {
        if (!reversing || now < enteredAtMs) return
        // OEM reports changes. Keep a valid sample through the current maneuver.
        _sample.value = packet?.let { SteeringSample(it, now) }
    }
}

internal class OemSteeringReceiver(context: Context) : AutoCloseable {
    private val context = context.applicationContext
    private var registered = false
    private var lastLogMs: Long? = null

    // The current firmware rebroadcasts OEM test events through the same privileged sender.
    // Capture samples for diagnostics until hardware provenance and camera projection are verified.
    private val session = ReverseSteeringSession()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION || isInitialStickyBroadcast) return
            val now = SystemClock.elapsedRealtime()
            val packet = SteeringPacket.parse(runCatching { intent.getStringExtra(EXTRA) }.getOrNull())
            val reversing = LiveCanBus.reversing
            session.updateReverse(reversing, now)
            session.accept(packet, now)
            val previous = lastLogMs
            if (packet != null && (previous == null || now - previous >= 1_000)) {
                lastLogMs = now
                AppLog.shared(this@OemSteeringReceiver.context).writeProbe("steer rx rawAngle=${packet.rawAngle} speed=${packet.speed} gear=${if (reversing) "R" else LiveCanBus.gear}")
            }
        }
    }

    fun start() {
        if (registered) return
        runCatching {
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(ACTION), "android.permission.WRITE_SECURE_SETTINGS",
                null, ContextCompat.RECEIVER_EXPORTED,
            )
        }.onSuccess { registered = true }
            .onFailure { AppLog.shared(this@OemSteeringReceiver.context).writeProbe("steer receiver registration failed: ${it.javaClass.simpleName}") }
    }

    fun updateReverse(active: Boolean) = session.updateReverse(active, SystemClock.elapsedRealtime())

    override fun close() {
        if (!registered) return
        context.unregisterReceiver(receiver)
        registered = false
        updateReverse(false)
    }

    companion object {
        const val ACTION = "com.percherry.roundadas.LOOK_AROUND_360_CAN_DataEvent"
        const val EXTRA = "steering_wheel"
    }
}
