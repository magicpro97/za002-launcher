package com.magicpro97.za002launcher.domain.engine

import java.util.concurrent.atomic.AtomicLong

/**
 * Existing warning owner publishes an in-memory veto before attempting audio.
 * Odd generation = active, even = inactive; any transition invalidates a captured preview.
 * This does not by itself prove hardware mixing, OEM warning priority or atomic PCM routing.
 * One writer (AlertSounds main thread); arbitrary readers.
 */
internal class EngineWarningVeto {
    private val epoch = AtomicLong(0)
    val generation get() = epoch.get()
    fun begin() {
        val old = epoch.get()
        epoch.set(old + if (old and 1L == 0L) 1L else 2L)
    }
    fun finish() {
        val old = epoch.get()
        if (old and 1L != 0L) epoch.set(old + 1)
    }
    fun permits(captured: Long) = captured >= 0 && captured and 1L == 0L && epoch.get() == captured
}
