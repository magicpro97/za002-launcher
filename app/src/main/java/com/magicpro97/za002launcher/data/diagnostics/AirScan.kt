package com.magicpro97.za002launcher.data.diagnostics

import com.magicpro97.za002launcher.data.listenBroadcasts
import com.magicpro97.za002launcher.data.climate.airBroadcastFields
import com.magicpro97.za002launcher.data.readSettingsInt
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.LOG_RESULT_MAX
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import com.hcn.autocan.hiworld.gm.air.AIR
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.util.concurrent.ConcurrentHashMap

/** One summary line a minute: a 5 s cadence would bury the channel that actually moves. */
internal const val AIR_SCAN_MS = 60_000L

/** Fifteen rounds then stop, so a forgotten scan cannot keep waking the unit. */
internal const val AIR_SCAN_ROUNDS = 15


/**
 * Every action the vendor code can put climate on, taken from AutoCan's own strings:
 * `ACTION_AIR_INFO` (`Util.sendAirInfo`), `action.hcn.air.control` (`CanService.dealAirCtrl`),
 * `hcn.air.outdoor_temp`, `ACTION_OUTDOOR_TEMP_DATA`, and the MCU's action family (§
 * `android/carstatus/CarStatus`). There is no wildcard registration on Android, so each is listed.
 */
internal val AIR_SCAN_ACTIONS = listOf(
    "ACTION_AIR_INFO",
    "action.hcn.air.control",
    "hcn.air.outdoor_temp",
    "ACTION_OUTDOOR_TEMP_DATA",
    "android.mcu.device.action.ACC",
    "android.mcu.device.action.REVSTATUS",
    "android.mcu.device.action.GSENSOR",
    "android.mcu.device.action.PARKING",
    "android.mcu.device.action.TELMUTE",
    "android.mcu.device.action.LOWBATTERY",
    "android.mcu.device.action.SILENCE_BUTTON",
)

/** The settings the vendor code reads around air, polled so a panel change shows up without a frame. */
internal val AIR_SCAN_KEYS = listOf("air_navigationbar_data", "air_temp_reverse_flag", "outdoor_temp_show")

/** Which counter an action belongs to, so the summary line names the channel that moved. */
internal fun airScanChannel(action: String?): String? = when {
    action == null -> null
    action == "ACTION_AIR_INFO" -> "airinfo"
    action == "action.hcn.air.control" -> "airctrl"
    action == "hcn.air.outdoor_temp" -> "outdoortemp"
    action == "ACTION_OUTDOOR_TEMP_DATA" -> "outdoortempshow"
    action.startsWith("android.mcu.device.action.") -> "mcu"
    else -> "other"
}

/** One AIR frame as `ac= left= right= fan= flow=`, null fields kept as `null` (the empty frame). */
internal fun airText(air: AIR?): String {
    if (air == null) return "air=null"
    return "ac=${air.powerFlag} left=${air.leftTempNum} right=${air.rightTempNum} " +
        "fan=${air.windLevel} flow=${air.windMode}"
}

/**
 * `air-scan`: with zero trusted frames the only honest answer is a measurement of every channel the
 * vendor code leaves open. Observes the known broadcast actions and polls
 * the settings mirrors, counts what arrives, and writes one `tag=carprobe` summary line a minute.
 * The owner changes the AC on the car's own panel while it runs; whichever counter moves is the
 * channel the unit's own screen is reading. Duplicate AIDL registration is retired: the normal
 * climate owner is the sole vendor callback source; scan reports aidl=unavailable.
 */
@Singleton
internal class AirScan @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val appLog: AppLog,
) {

    // One lazy process diagnostic owner, not a second vendor Binder link.
    private val workerOwner = lazy { HandlerThread("air-scan").apply { start() } }
    private val handler by lazy { Handler(workerOwner.value.looper) }

    private class Session(requestedRounds: Int) {
        val rounds = AirScanRounds().apply { reset(requestedRounds) }
        val hits = ConcurrentHashMap<String, Int>()
        val last = ConcurrentHashMap<String, String>()
        var unregister: (() -> Unit)? = null // worker only
        var activated = false
    }
    private val desired = AtomicReference<Session?>(null)
    private val admission = Any() // admission and observation commit only, never I/O
    private var current: Session? = null // worker only
    private val posted = AtomicBoolean(false)
    private val reconcile = Runnable {
        try {
            val old = current
            if (old !== desired.get()) {
                old?.let(::stopOnWorker)
                current = null
                val next = desired.get()
                if (next != null) {
                    current = next
                    startOnWorker(next)
                }
            }
        } finally {
            posted.set(false)
            if (current !== desired.get()) schedule()
        }
    }
    private fun schedule() {
        if (posted.compareAndSet(false, true) && !handler.post(reconcile)) posted.set(false)
    }

    /** Caller admission installs the token; the worker can never recreate a retired session. */
    fun start(rounds: Int = AIR_SCAN_ROUNDS): String {
        synchronized(admission) { desired.set(Session(rounds)) }
        schedule()
        return "air-scan start scheduled"
    }

    fun stop(): String {
        synchronized(admission) { desired.set(null) }
        if (!workerOwner.isInitialized()) return "air-scan stopped"
        schedule()
        return "air-scan stop scheduled"
    }

    private fun startOnWorker(scan: Session) {
        if (desired.get() !== scan) return
        val receiverOn = runCatching {
            scan.unregister = appContext.listenBroadcasts(*AIR_SCAN_ACTIONS.toTypedArray()) { intent ->
                val channel = airScanChannel(intent.action)
                if (channel != null) note(scan, channel, airBroadcastFields(intent).entries
                    .joinToString(" ") { "${it.key}=${it.value}" }.take(LOG_RESULT_MAX))
            }
            true
        }.getOrElse {
            note(scan, "airinfo-err", it.javaClass.simpleName)
            false
        }
        synchronized(admission) {
            if (desired.get() !== scan) return
            scan.activated = true
            handler.postDelayed(tick, AIR_SCAN_MS)
        }
        note(scan, "scan", "start actions=${AIR_SCAN_ACTIONS.size} aidl=unavailable receiver=$receiverOn rounds=${scan.rounds.limit}")
    }

    private val tick = object : Runnable {
        override fun run() {
            val scan = current ?: return
            if (desired.get() !== scan) return
            emit(scan)
            if (scan.rounds.advance()) {
                synchronized(admission) { desired.compareAndSet(scan, null) }
                schedule()
            } else synchronized(admission) {
                if (desired.get() === scan) handler.postDelayed(this, AIR_SCAN_MS)
            }
        }
    }

    private fun stopOnWorker(scan: Session) {
        handler.removeCallbacks(tick)
        scan.unregister?.invoke()
        scan.unregister = null
        if (scan.activated) emit(scan)
    }

    private fun note(scan: Session, channel: String, payload: String) {
        val bounded = payload.take(LOG_RESULT_MAX)
        val count = synchronized(admission) {
            if (desired.get() !== scan) return
            val next = scan.hits.merge(channel, 1) { old, _ -> if (old == Int.MAX_VALUE) old else old + 1 } ?: 1
            if (bounded.isNotEmpty()) scan.last[channel] = bounded
            next
        }
        // Admitted observations are historical; never hold the lock across logging. No
        // retired callback can mutate a new session (maps belong to the admitted token).
        if (desired.get() === scan)
            appLog.writeProbe("air-scan hit channel=$channel n=$count $bounded".trim())
    }

    private fun emit(scan: Session) {
        val counts = listOf("airinfo", "airctrl", "outdoortemp", "outdoortempshow", "mcu", "other")
            .joinToString(" ") { "$it=${scan.hits[it] ?: 0}" }
        val settings = AIR_SCAN_KEYS.joinToString(",") { "$it=${appContext.readSettingsInt(it) ?: "unset"}" }
        val lastText = scan.last.entries.joinToString(" | ") { "${it.key}: ${it.value}" }.take(LOG_RESULT_MAX)
        val round = "round=${scan.rounds.current}/${scan.rounds.limit}"
        appLog.writeProbe("air-scan $round aidl=unavailable $counts settings[$settings] last[$lastText]")
    }

}

internal class AirScanRounds {
    private var completed = 0
    var limit = AIR_SCAN_ROUNDS
        private set
    val current: Int get() = (completed + 1).coerceAtMost(limit)

    fun reset(rounds: Int) {
        completed = 0
        limit = rounds.coerceIn(1, AIR_SCAN_ROUNDS)
    }

    fun advance(): Boolean = ++completed >= limit
}
