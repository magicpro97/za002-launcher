package com.magicpro97.za002launcher.domain.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Existing warning owner publishes an in-memory veto before attempting audio.
 * Odd generation = active, even = inactive; any transition invalidates a captured preview.
 * This does not by itself prove hardware mixing, OEM warning priority or atomic PCM routing.
 * One writer (AlertSounds main thread); arbitrary readers.
 */
internal class EngineWarningVeto {
    private val epoch = MutableStateFlow(0L)
    val changes: StateFlow<Long> = epoch
    val generation get() = epoch.value
    fun begin() {
        val old = epoch.value
        epoch.value = old + if (old and 1L == 0L) 1L else 2L
    }
    fun finish() {
        val old = epoch.value
        if (old and 1L != 0L) epoch.value = old + 1
    }
    fun permits(captured: Long) = captured >= 0 && captured and 1L == 0L && epoch.value == captured
}
