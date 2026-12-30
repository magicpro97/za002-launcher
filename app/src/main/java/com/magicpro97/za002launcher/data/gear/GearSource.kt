package com.magicpro97.za002launcher.data.gear

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.SourceLog
import com.magicpro97.za002launcher.data.OnDeliveringThread
import com.magicpro97.za002launcher.data.broadcastFlow
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.gear.ReverseInputs
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent

internal const val ACTION_MCU_REVSTATUS = "android.mcu.device.action.REVSTATUS"

/** The one writer of gear and reverse. Reverse opens the camera, so every input change is applied on the caller's thread. */
@Singleton
internal class GearSource(private val probe: (String) -> Unit) {
    @Inject constructor(appLog: AppLog) : this(appLog::writeProbe)

    private data class ReverseState(val inputs: ReverseInputs = ReverseInputs(), val generation: Long = 0L)

    private val log = SourceLog(probe)
    private val reverseState = MutableStateFlow(ReverseState())
    private val nextReverse = java.util.concurrent.atomic.AtomicLong()
    val reversing: Boolean get() = reverseState.value.inputs.active
    val reverseGeneration get() = reverseState.value.generation
    val mcuReversing: Boolean get() = reverseState.value.inputs.mcuReverse
    val reverseChanges = reverseState.map { it.inputs.active }.distinctUntilChanged()
    /** Includes a complete reverse ON/OFF interruption even when the final boolean is unchanged. */
    val reverseEpochChanges = reverseState.map { it.generation }.distinctUntilChanged()
    val gearChanges = reverseState.map { it.inputs.usbGear }.distinctUntilChanged()
    var gear: String?
        get() = reverseState.value.inputs.usbGear
        set(value) = update { if (it.usbGear == value) it else it.copy(usbGear = value) }

    /**
     * The MCU's own reverse line, for the life of the process. An event is applied before onReceive returns, and
     * every reader runs as if onReceive itself had written the value: with Dispatchers.Unconfined they are queued,
     * and MainActivity then decides on a gear the ViewModel has not updated yet. A refused registration is thrown to the caller as it always was: running
     * on without this signal would leave the reverse camera shut and say nothing.
     */
    fun listenForReverse(context: Context) {
        var refused: Throwable? = null
        CoroutineScope(OnDeliveringThread).launch {
            context.broadcastFlow(ACTION_MCU_REVSTATUS) { refused = it }.collect(::onReverseBroadcast)
        }
        refused?.let { throw it }
    }

    private fun onReverseBroadcast(intent: Intent) {
        if (intent.action != ACTION_MCU_REVSTATUS) return
        if (!intent.hasExtra("REVSTATUS")) return
        val reverse = intent.getBooleanExtra("REVSTATUS", mcuReversing)
        setMcuReverse(reverse)
        probe("mcu rev=$reverse")
    }

    fun setMcuReverse(active: Boolean) = update { it.copy(mcuReverse = active) }

    fun setMirroredGear(gear: String?) = update { it.copy(mirroredGear = gear) }

    /** Reverse is logged as a value of its own, so entering R shows up even when the source of the gear stays the same. */
    private fun update(change: (ReverseInputs) -> ReverseInputs) {
        val now = reverseState.updateAndGet { prev ->
            val next = change(prev.inputs)
            val generation = if (next.active || prev.inputs.active) nextReverse.incrementAndGet() else prev.generation
            ReverseState(next, generation)
        }.inputs
        log.update("gear", now.reading, "$now")
        log.update("reverse", Reading(now.active, now.reading.source.takeIf { now.active }), "$now")
    }
}
