package com.magicpro97.za002launcher.data.signals

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Turn signals of the last confirmed USB frame, off while the bus is silent or the hazards blink. */
@Singleton
internal class TurnSignals @Inject constructor() {
    private val _left = MutableStateFlow(false)
    val left: StateFlow<Boolean> = _left.asStateFlow()
    private val _right = MutableStateFlow(false)
    val right: StateFlow<Boolean> = _right.asStateFlow()

    fun update(left: Boolean, right: Boolean) {
        _left.value = left
        _right.value = right
    }
}
