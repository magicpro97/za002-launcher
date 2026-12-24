package com.magicpro97.za002launcher.data.climate

import android.content.Context
import android.content.Intent
import com.magicpro97.za002launcher.data.readClimateFrame
import com.magicpro97.za002launcher.data.saveClimateFrame
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.climate.CanField
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.climate.RANK_PUSH
import com.magicpro97.za002launcher.domain.climate.applyCanField
import com.magicpro97.za002launcher.domain.climate.canField
import com.magicpro97.za002launcher.domain.climate.decodeClimate
import com.magicpro97.za002launcher.domain.climate.encodeClimate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
/** Climate without the USB bus: AutoCan's pushes, the values polled off its AIDL, the scraped screen and the last frame. */
internal class ClimateSource(private val context: Context, private val probe: (String) -> Unit) {
    private val _reading = MutableStateFlow(Reading<ClimateState>(null, null))
    val reading: StateFlow<Reading<ClimateState>> = _reading.asStateFlow()

    /** Which source last set each climate field, so a poll never overwrites a fresher push. */
    private val fieldRank = java.util.concurrent.ConcurrentHashMap<CanField, Int>()

    private fun current() = _reading.value.value ?: ClimateState()

    fun isEmpty() = current().isEmpty()

    /** The last frame before this start; a live value is never replaced by it. */
    fun restore() {
        if (!isEmpty()) return
        val cached = decodeClimate(context.readClimateFrame())
        if (!cached.isEmpty()) _reading.value = Reading(cached, Source.CACHE)
    }

    /** One whole AIDL frame. */
    fun push(next: ClimateState) {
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
