package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AIR_IFACE
import com.magicpro97.za002launcher.data.AUTOCAN_PACKAGE
import com.magicpro97.za002launcher.data.AUTOCAN_SERVICE
import com.magicpro97.za002launcher.data.binderMatches
import com.magicpro97.za002launcher.data.readSettingsInt
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.LOG_RESULT_MAX
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.hcn.autocan.aidl.IAirCallBack
import com.hcn.autocan.aidl.IAirCtrlServices
import com.hcn.autocan.hiworld.gm.air.AIR
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.util.concurrent.ConcurrentHashMap

/** One summary line a minute: a 5 s cadence would bury the channel that actually moves. */
internal const val AIR_SCAN_MS = 60_000L

/** Fifteen rounds then stop, so a forgotten scan cannot keep waking the unit. */
internal const val AIR_SCAN_ROUNDS = 15

/** The bind action `CanService.onBind` reads to hand back `IAirCtrlServices` (same as CarSignals). */
private const val SCAN_ACTION = "com.hcn.autocan.CanService"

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

/** The readings an `ACTION_AIR_INFO` intent carries, as the vendor named them. Pure, for the test. */
internal fun airBroadcastFields(intent: Intent?): Map<String, String> {
    val e = intent?.extras ?: return emptyMap()
    val out = LinkedHashMap<String, String>()
    e.getString("KEY_VALUE_LEFT_TEMP")?.let { out["leftTemp"] = it }
    e.getString("KEY_VALUE_RIGHT_TEMP")?.let { out["rightTemp"] = it }
    if (e.containsKey("KEY_VALUE_WIND_LEVEL")) out["windLevel"] = e.getInt("KEY_VALUE_WIND_LEVEL").toString()
    if (e.containsKey("KEY_VALUE_WINDMODE")) out["windMode"] = e.getInt("KEY_VALUE_WINDMODE").toString()
    if (e.containsKey("KEY_VALUE_ACFLAG")) out["acFlag"] = e.getInt("KEY_VALUE_ACFLAG").toString()
    return out
}

/** One AIR frame as `ac= left= right= fan= flow=`, null fields kept as `null` (the empty frame). */
internal fun airText(air: AIR?): String {
    if (air == null) return "air=null"
    return "ac=${air.powerFlag} left=${air.leftTempNum} right=${air.rightTempNum} " +
        "fan=${air.windLevel} flow=${air.windMode}"
}

/**
 * `air-scan`: with zero trusted frames the only honest answer is a measurement of every channel the
 * vendor code leaves open. Registers the AutoCan AIDL callback, each climate action above and polls
 * the settings mirrors, counts what arrives, and writes one `tag=carprobe` summary line a minute.
 * The owner changes the AC on the car's own panel while it runs; whichever counter moves is the
 * channel the unit's own screen is reading.
 */
@Singleton
internal class AirScan @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val appLog: AppLog,
) {

    private var log: AppLog? = null
    private var handler: Handler? = null
    private val hits = ConcurrentHashMap<String, Int>()
    private val last = ConcurrentHashMap<String, String>()
    private val rounds = AirScanRounds()
    private var running = false
    private var bound = false
    private var receiverOn = false
    private var service: IAirCtrlServices? = null

    private val callback = object : IAirCallBack.Stub() {
        override fun CallBackEvent(air: AIR?) = note("aidl", airText(air))
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val channel = airScanChannel(intent?.action) ?: return
            val fields = airBroadcastFields(intent)
            note(channel, fields.entries.joinToString(" ") { "${it.key}=${it.value}" })
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val b = binder ?: return
            if (!binderMatches(b, AIR_IFACE, { log?.writeProbe(it) })) return
            val remote = IAirCtrlServices.Stub.asInterface(b) ?: return
            runCatching {
                remote.registerCallBack(callback)
                service = remote
            }.onFailure { note("aidl-err", it.javaClass.simpleName) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            emit()
            if (rounds.advance()) {
                stop()
            } else {
                handler?.postDelayed(this, AIR_SCAN_MS)
            }
        }
    }

    /** Starts (or restarts) the scan; returns a line for the probe reply. */
    fun start(rounds: Int = AIR_SCAN_ROUNDS): String {
        if (running) stop()
        hits.clear()
        last.clear()
        log = appLog
        this.rounds.reset(rounds)
        this.running = true
        handler = Handler(Looper.getMainLooper()).also {
            it.postDelayed(tick, AIR_SCAN_MS)
        }
        receiverOn = runCatching {
            val filter = IntentFilter()
            AIR_SCAN_ACTIONS.forEach { filter.addAction(it) }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
            true
        }.getOrElse {
            note("airinfo-err", it.javaClass.simpleName)
            false
        }
        bound = runCatching {
            appContext.bindService(
                Intent(SCAN_ACTION).setComponent(ComponentName(AUTOCAN_PACKAGE, AUTOCAN_SERVICE)),
                connection,
                Context.BIND_AUTO_CREATE,
            )
        }.getOrElse {
            note("aidl-bind-err", it.javaClass.simpleName)
            false
        }
        note("scan", "start actions=${AIR_SCAN_ACTIONS.size} aidl=$bound receiver=$receiverOn rounds=${this.rounds.limit}")
        return "air-scan started actions=${AIR_SCAN_ACTIONS.size} aidl=$bound receiver=$receiverOn"
    }

    /** Stops the scan and writes the final tally; safe to call when it is not running. */
    fun stop(): String {
        val wasRunning = running
        running = false
        handler?.removeCallbacks(tick)
        handler = null
        if (receiverOn) {
            try { appContext.unregisterReceiver(receiver) } catch (_: Throwable) {}
            receiverOn = false
        }
        if (bound) {
            try { service?.unRegisterCallBack(callback) } catch (_: Throwable) {}
            try { appContext.unbindService(connection) } catch (_: Throwable) {}
        }
        bound = false
        service = null
        if (wasRunning) emit()
        hits.clear()
        last.clear()
        log = null
        return "air-scan stopped"
    }

    private fun note(channel: String, payload: String) {
        val count = hits.merge(channel, 1, Int::plus) ?: 1
        if (payload.isNotEmpty()) last[channel] = payload
        log?.writeProbe("air-scan hit channel=$channel n=$count $payload".trim())
    }

    /** The one line the owner reads: every channel's count, then what that channel last carried. */
    private fun emit() {
        val counts = listOf("aidl", "airinfo", "airctrl", "outdoortemp", "outdoortempshow", "mcu", "other")
            .joinToString(" ") { "$it=${hits[it] ?: 0}" }
        val settings = AIR_SCAN_KEYS.joinToString(",") { "$it=${appContext.readSettingsInt(it) ?: "unset"}" }
        val lastText = last.entries.joinToString(" | ") { "${it.key}: ${it.value}" }.take(LOG_RESULT_MAX)
        val round = "round=${rounds.current}/${rounds.limit}"
        log?.writeProbe("air-scan $round $counts settings[$settings] last[$lastText]")
    }
}

internal class AirScanRounds {
    private var completed = 0
    var limit = AIR_SCAN_ROUNDS
        private set
    val current: Int get() = (completed + 1).coerceAtMost(limit)

    fun reset(rounds: Int) {
        completed = 0
        limit = rounds.coerceAtLeast(1)
    }

    fun advance(): Boolean = ++completed >= limit
}
