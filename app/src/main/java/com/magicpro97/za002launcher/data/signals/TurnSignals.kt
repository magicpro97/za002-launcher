package com.magicpro97.za002launcher.data.signals

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** The raw bits of one frame: while the hazards blink, [left] and [right] may be set as well. */
internal data class TurnSignal(val left: Boolean = false, val right: Boolean = false, val hazard: Boolean = false)

/** Turn signals of the last confirmed USB frame, off while the bus is silent or the hazards blink. */
@Singleton
internal class TurnSignals @Inject constructor() {
    private val _left = MutableStateFlow(false)
    val left: StateFlow<Boolean> = _left.asStateFlow()
    private val _right = MutableStateFlow(false)
    val right: StateFlow<Boolean> = _right.asStateFlow()

    // ponytail: 64 changes is over ten seconds of blinking; a main thread stuck for longer has already been killed.
    private val _changes = MutableSharedFlow<TurnSignal>(replay = 1, extraBufferCapacity = 63, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Every change in order, the current state first. Unlike [left] and [right], a slow reader misses no short blink. */
    val changes: SharedFlow<TurnSignal> = _changes.asSharedFlow()
    private var last: TurnSignal? = null

    @Synchronized
    fun update(left: Boolean, right: Boolean, hazard: Boolean = false) {
        _left.value = left && !hazard
        _right.value = right && !hazard
        val now = TurnSignal(left, right, hazard)
        if (now == last) return
        last = now
        _changes.tryEmit(now)
    }
}
