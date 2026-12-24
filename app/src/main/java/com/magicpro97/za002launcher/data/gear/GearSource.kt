package com.magicpro97.za002launcher.data.gear

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.SourceLog
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.gear.ReverseInputs
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet

/** The one writer of gear and reverse. Reverse opens the camera, so every input change is applied on the caller's thread. */
@Singleton
internal class GearSource(private val probe: (String) -> Unit) {
    @Inject constructor(appLog: AppLog) : this(appLog::writeProbe)

    private val log = SourceLog(probe)
    private val reverseInputs = MutableStateFlow(ReverseInputs())
    val reversing: Boolean get() = reverseInputs.value.active
    val mcuReversing: Boolean get() = reverseInputs.value.mcuReverse
    val reverseChanges = reverseInputs.map { it.active }.distinctUntilChanged()
    var gear: String?
        get() = reverseInputs.value.usbGear
        set(value) = update { if (it.usbGear == value) it else it.copy(usbGear = value) }

    fun setMcuReverse(active: Boolean) = update { it.copy(mcuReverse = active) }

    fun setMirroredGear(gear: String?) = update { it.copy(mirroredGear = gear) }

    /** Reverse is logged as a value of its own, so entering R shows up even when the source of the gear stays the same. */
    private fun update(change: (ReverseInputs) -> ReverseInputs) {
        val now = reverseInputs.updateAndGet(change)
        log.update("gear", now.reading, "$now")
        log.update("reverse", Reading(now.active, now.reading.source.takeIf { now.active }), "$now")
    }
}
