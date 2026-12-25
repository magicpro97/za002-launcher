package com.magicpro97.za002launcher.data.signals

import com.magicpro97.za002launcher.detect.TURN_SIGNAL_CAMERA_HOLD_MS
import com.magicpro97.za002launcher.detect.TurnSignalCameraController
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The camera listens on the main thread, which may be busy while the USB reader turns a signal on and off. */
@OptIn(ExperimentalCoroutinesApi::class)
class TurnSignalsTest {
    private val signals = TurnSignals()
    private val seen = mutableListOf<TurnSignal>()
    private val left = TurnSignal(left = true)
    private val right = TurnSignal(right = true)
    private val off = TurnSignal()

    @Test fun aBlinkShorterThanTheListenersPauseStillOpensAndClosesTheSideCamera() = runTest {
        for ((blink, side) in listOf(left to SideCamOverlay.LEFT, right to SideCamOverlay.RIGHT)) {
            val signals = TurnSignals()
            val camera = TurnSignalCameraController()
            val shown = mutableListOf<SideCamOverlay>()
            fun see(s: TurnSignal, at: Long) =
                camera.update(s.left, s.right, s.hazard, turnSignalCamEnabled = true, fullScreen360Open = false, nowMs = at)
            backgroundScope.launch { signals.changes.collect { shown += see(it, 1_000) } }
            runCurrent()
            signals.update(blink.left, blink.right)
            signals.update(left = false, right = false)
            runCurrent()
            assertEquals("held through the off pulse", side, shown.last())
            assertEquals(SideCamOverlay.NONE, see(off, 1_000 + TURN_SIGNAL_CAMERA_HOLD_MS))
        }
    }

    @Test fun everyChangeArrivesInOrderAndRepeatedFramesAreNoChange() = runTest {
        backgroundScope.launch { signals.changes.collect { seen += it } }
        runCurrent()
        seen.clear()
        repeat(100) { signals.update(left = true, right = false) }
        repeat(100) { signals.update(left = false, right = false) }
        signals.update(left = false, right = true)
        signals.update(left = true, right = true, hazard = true)
        signals.update(left = false, right = false)
        runCurrent()
        assertEquals(listOf(left, off, right, TurnSignal(left = true, right = true, hazard = true), off), seen)
    }

    @Test fun aLateListenerStartsWithTheCurrentSignal() = runTest {
        signals.update(left = true, right = false)
        signals.update(left = false, right = true)
        backgroundScope.launch { signals.changes.collect { seen += it } }
        runCurrent()
        assertEquals(listOf(right), seen)
    }
}
