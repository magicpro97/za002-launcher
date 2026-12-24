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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.FlowCollector
internal const val ACTION_AIR_INFO = "ACTION_AIR_INFO"

/** Climate without the USB bus: AutoCan's pushes, the values polled off its AIDL, the scraped screen and the last frame. */
internal class ClimateSource(
    private val context: Context,
    handler: Handler,
    private val probe: (String) -> Unit,
    /** Reads the getters of a fresh link; every answer comes back as a polled value. */
    private val inspect: (AirEvent.Linked, (String, String) -> Unit) -> Unit,
) {
    private val _reading = MutableStateFlow(Reading<ClimateState>(null, null))
    val reading: StateFlow<Reading<ClimateState>> = _reading.asStateFlow()

    /** Which source last set each climate field, so a poll never overwrites a fresher push. */
    private val fieldRank = java.util.concurrent.ConcurrentHashMap<CanField, Int>()

    private fun current() = _reading.value.value ?: ClimateState()

    private fun isEmpty() = current().isEmpty()

    private val link = AutoCanLink(context, handler, probe)
    private var airJob: Job? = null
    @Volatile private var lastLogged: ClimateState? = null
    @Volatile private var airReported = false

    fun start(scope: CoroutineScope) {
        restore()
        if (airJob?.isActive == true) link.bind() else airJob = scope.launch {
            // Binder used to hand a failed callback back to the vendor; it must not crash the launcher.
            link.events.collect { try { airEvents.emit(it) } catch (e: Exception) { probe(binderCallLine("air event", e)) } }
        }
    }

    fun cancelRetry() = link.cancelRetry()

    fun unlink() { airJob?.cancel() }

    private val airEvents = object : FlowCollector<AirEvent> {
        override suspend fun emit(value: AirEvent) {
            val air = when (value) {
                is AirEvent.Frame -> value.air
                is AirEvent.Linked -> return inspect(value) { k, v -> absorb(k, v, RANK_POLL) }
                AirEvent.Lost -> { clear(keepRanks = true); return }
            }
            // CansetActivity.clearStatus() sends a blank `new AIR()` with every field zero/null.
            // Ignore empty reset frames so a cached or live climate state is not wiped.
            val blankReset = air.powerFlag == 0 && air.acFlag == 0 && air.windLevel == 0 &&
                air.windMode == 0 && air.leftTempNum.isNullOrBlank() && air.rightTempNum.isNullOrBlank() &&
                air.leftTempValue == 0f && air.rightTempValue == 0f
            if (blankReset && !isEmpty()) {
                probe("air blank reset frame ignored")
                return
            }
            val next = air.climate()
            if (next != lastLogged) Log.i(CAR_LOG, "air $next")
            if (!airReported) {
                airReported = true
                probe(
                    "air first callback ac=${next.acOn} left=${next.leftTemp} right=${next.rightTemp} " +
                        "fan=${next.fanLevel} flow=${next.airFlow}",
                )
            }
            lastLogged = next
            push(next)
        }
    }

    /** The last frame before this start; a live value is never replaced by it. */
    private fun restore() {
        if (!isEmpty()) return
        val cached = decodeClimate(context.readClimateFrame())
        if (!cached.isEmpty()) _reading.value = Reading(cached, Source.CACHE)
    }

    /** One whole AIDL frame. */
    private fun push(next: ClimateState) {
        CanField.entries.forEach { fieldRank[it] = RANK_PUSH }
        _reading.value = Reading(next, Source.AIDL)
        context.saveClimateFrame(encodeClimate(next))
    }

    /** Absorb any climate reading published by CanAccessibilityService on VF3 builds. */
    fun fillFrom(scraped: ClimateState) {
        val merged = current().mergeWith(scraped)
        if (merged != current()) {
            _reading.value = Reading(merged, Source.ACCESSIBILITY)
            context.saveClimateFrame(encodeClimate(merged))
        }
    }

    /**
     * The vendor's climate broadcast, the one channel that needs no binder and no signature. AutoCan
     * only sends it under `Util.isPort()` (`Util.java:301,393`), so this landscape build never sees
     * one - a unit whose car model is wired portrait does, and then this reads climate without AIDL.
     */
    fun onBroadcast(intent: Intent) {
        val fields = airBroadcastFields(intent)
        if (fields.isEmpty()) return
        probe("air broadcast ${fields.entries.joinToString(" ") { "${it.key}=${it.value}" }}")
        for ((name, value) in fields) absorb(name, value, RANK_PUSH)
    }

    /**
     * One value the probe read off the vendor AIDL or a pushed key: a name that matches a climate
     * key updates the pane unless a higher-ranked source set that field last ([RANK_PUSH] beats
     * [RANK_POLL]). A name that is not a climate key, or a value that cannot be read, changes
     * nothing. Called from the probe thread, so the state flow is updated atomically.
     */
    fun absorb(name: String, value: String, rank: Int) {
        val field = canField(name) ?: return
        var updated = false
        _reading.update { old ->
            val state = old.value ?: ClimateState()
            val current = fieldRank[field]
            if (current != null && current < rank) return@update old
            val next = applyCanField(state, field, value)
            if (next != state) {
                fieldRank[field] = rank
                updated = true
            }
            if (next != state) Reading(next, if (rank == RANK_PUSH) Source.BROADCAST else Source.POLL) else old
        }
        if (updated) {
            context.saveClimateFrame(encodeClimate(current()))
        }
    }

    fun clear(keepRanks: Boolean = false) {
        if (!keepRanks) fieldRank.clear()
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
