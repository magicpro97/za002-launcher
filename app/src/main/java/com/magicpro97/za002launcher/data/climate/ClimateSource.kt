package com.magicpro97.za002launcher.data.climate

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.util.Log
import com.magicpro97.za002launcher.data.CAR_LOG
import com.magicpro97.za002launcher.data.binderCallLine
import com.magicpro97.za002launcher.data.readClimateFrame
import com.magicpro97.za002launcher.data.saveClimateFrame
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.climate.CanField
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.climate.RANK_POLL
import com.magicpro97.za002launcher.domain.climate.RANK_PUSH
import com.magicpro97.za002launcher.domain.climate.applyCanField
import com.magicpro97.za002launcher.domain.climate.canField
import com.magicpro97.za002launcher.domain.climate.decodeClimate
import com.magicpro97.za002launcher.domain.climate.encodeClimate
import com.magicpro97.za002launcher.domain.climate.tempText
import com.hcn.autocan.hiworld.gm.air.AIR
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
internal const val ACTION_AIR_INFO = "ACTION_AIR_INFO"

/** Climate without the USB bus: AutoCan's pushes, the values polled off its AIDL, the scraped screen and the last frame. */
internal class ClimateSource(
    private val context: Context,
    private val handler: Handler,
    private val probe: (String) -> Unit,
) {
    private val _reading = MutableStateFlow(Reading<ClimateState>(null, null))
    val reading: StateFlow<Reading<ClimateState>> = _reading.asStateFlow()
    private val state = Any() // memory-only critical section; no IPC or preferences under this lock
    private val fieldRank = mutableMapOf<CanField, Int>()
    private fun current() = _reading.value.value ?: ClimateState()
    @Volatile private var accepting = false
    private var pendingCache: ClimateState? = null
    private var cachePosted = false
    private val cacheTask = Runnable {
        val frame = synchronized(state) {
            cachePosted = false
            pendingCache.also { pendingCache = null }
        }
        // A snapshot admitted before loss remains historical cache, not live telemetry.
        // One serial writer; no old completion can overwrite a newer queued frame.
        if (frame != null && accepting)
            runCatching { context.saveClimateFrame(encodeClimate(frame)) }
                .onFailure { probe(binderCallLine("air cache", it)) }
    }
    private fun queueCache(next: ClimateState) {
        pendingCache = next
        if (!cachePosted) {
            cachePosted = handler.post(cacheTask)
            if (!cachePosted) pendingCache = null
        }
    }
    private val link = AutoCanLink(context, handler, probe)
    private var lastLogged: ClimateState? = null
    private var airReported = false

    fun activate() = synchronized(state) { accepting = true }

    fun start() {
        if (!accepting) return
        val cached = runCatching { decodeClimate(context.readClimateFrame()) }.getOrNull()
        synchronized(state) {
            if (!accepting) return
            if (cached != null && !cached.isEmpty()) {
                val old = _reading.value
                val merged = cached.mergeWith(current())
                _reading.value = Reading(merged, old.source ?: Source.CACHE)
            }
        }
        link.start({ accepting }) { try { onAirEvent(it) } catch (e: Exception) { probe(binderCallLine("air event", e)) } }
    }

    fun deactivate() {
        synchronized(state) {
            accepting = false
            clearLocked(keepRanks = false)
            cachePosted = false
        }
        handler.removeCallbacks(cacheTask)
        link.cancelRetry()
    }

    fun unlink() = link.stop()

    private fun onAirEvent(value: AirEvent) {
        when (value) {
            is AirEvent.Linked -> return
            AirEvent.Lost -> synchronized(state) { if (accepting) clearLocked(keepRanks = true) }
            is AirEvent.Frame -> {
                val air = value.air
                val next = air.climate()
                val blankReset = air.powerFlag == 0 && air.acFlag == 0 && air.windLevel == 0 &&
                    air.windMode == 0 && air.leftTempNum.isNullOrBlank() && air.rightTempNum.isNullOrBlank() &&
                    air.leftTempValue == 0f && air.rightTempValue == 0f
                var first = false
                var changed = false
                var blankIgnored = false
                synchronized(state) {
                    if (!accepting || !value.current()) return
                    if (blankReset && !current().isEmpty()) {
                        blankIgnored = true
                    } else {
                        first = !airReported
                        airReported = true
                        changed = next != lastLogged
                        lastLogged = next
                        CanField.entries.forEach { fieldRank[it] = RANK_PUSH }
                        _reading.value = Reading(next, Source.AIDL)
                        queueCache(next)
                    }
                }
                if (blankIgnored) probe("air blank reset frame ignored")
                if (changed) Log.i(CAR_LOG, "air $next")
                if (first) probe("air first callback ac=${next.acOn} left=${next.leftTemp} right=${next.rightTemp} fan=${next.fanLevel} flow=${next.airFlow}")
            }
        }
    }

    fun fillFrom(scraped: ClimateState) {
      synchronized(state) {
        if (!accepting) return@synchronized
        val merged = current().mergeWith(scraped)
        if (merged != current()) {
            _reading.value = Reading(merged, Source.ACCESSIBILITY)
            queueCache(merged)
        }
      }
    }

    fun onBroadcast(intent: Intent) {
        val fields = airBroadcastFields(intent)
        if (fields.isEmpty()) return
        probe("air broadcast ${fields.entries.joinToString(" ") { "${it.key}=${it.value}" }}")
        for ((name, value) in fields) absorb(name, value, RANK_PUSH)
    }

    fun absorb(name: String, value: String, rank: Int, sourceCurrent: () -> Boolean = { true }) {
      synchronized(state) {
        if (!accepting || !sourceCurrent()) return@synchronized
        val field = canField(name) ?: return@synchronized
        val old = current()
        val authority = fieldRank[field]
        if (authority != null && authority < rank) return@synchronized
        val next = applyCanField(old, field, value)
        if (next != old) {
            fieldRank[field] = rank
            _reading.value = Reading(next, if (rank == RANK_PUSH) Source.BROADCAST else Source.POLL)
            queueCache(next)
        }
      }
    }

    private fun clearLocked(keepRanks: Boolean) {
        if (!keepRanks) fieldRank.clear()
        pendingCache = null
        _reading.value = Reading(null, null)
    }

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

/** Only the values the car pane prints; the vendor sends every field on each callback. */
private fun AIR.climate() = ClimateState(
    acOn = acFlag != 0 || powerFlag != 0,
    leftTemp = tempText(leftTempNum, leftTempValue),
    rightTemp = tempText(rightTempNum, rightTempValue),
    fanLevel = windLevel,
    airFlow = windMode,
)
