package com.magicpro97.za002launcher.engine

import com.magicpro97.za002launcher.domain.engine.EngineWarningVeto
import com.magicpro97.za002launcher.domain.engine.EngineSynth
import com.magicpro97.za002launcher.domain.engine.EnginePcmSink
import com.magicpro97.za002launcher.domain.engine.PreviewTerminal

import kotlinx.coroutines.CancellationException

/** One attempt, supplied one lane by future owner. Never constructs Android audio itself. */
internal class EnginePreviewWorker(
    private val lease: EnginePreviewLease,
    private val warning: EngineWarningVeto,
    private val warningGeneration: Long,
    private val sink: EnginePcmSink,
    private val diagnostic: (PreviewTerminal) -> Unit,
) : AutoCloseable {
    private val synth = EngineSynth()
    private val buffer = ShortArray(EngineSynth.CHUNK_SAMPLES)
    private var attemptedOpen = false
    private var opening = false
    private var closed = false
    private var chunks = 0

    /** Max 150 nonblocking writes; external one-lane owner paces at 20ms and controls wall deadline. */
    fun step(read: () -> PreviewReadiness): Boolean {
        if (closed) return false
        try {
            if (!warning.permits(warningGeneration)) return stop(PreviewTerminal.WARNING)
            if (chunks >= 150) return stop(PreviewTerminal.COMPLETED_OR_REVOKED)
            if (lease.next(read()) == null) return stop(PreviewTerminal.COMPLETED_OR_REVOKED)
            if (closed) return false
            if (!warning.permits(warningGeneration)) return stop(PreviewTerminal.WARNING)
            if (!attemptedOpen) {
                attemptedOpen = true
                opening = true
                val opened = try { sink.open() } finally {
                    opening = false
                    if (closed) releaseSink()
                }
                if (closed) return false
                if (!opened) return stop(PreviewTerminal.SINK_FAILED)
            }
            val target = lease.next(read()) ?: return stop(PreviewTerminal.COMPLETED_OR_REVOKED)
            if (closed) return false
            if (!warning.permits(warningGeneration)) return stop(PreviewTerminal.WARNING)
            synth.fill(buffer, target)
            if (lease.next(read()) == null) return stop(PreviewTerminal.COMPLETED_OR_REVOKED)
            if (closed) return false
            if (!warning.permits(warningGeneration)) return stop(PreviewTerminal.WARNING)
            val written = sink.write(buffer)
            if (closed) return false
            if (!written) return stop(PreviewTerminal.SINK_FAILED)
            chunks++
            return true
        } catch (cancelled: CancellationException) {
            stop(PreviewTerminal.CANCELLED)
            throw cancelled
        } catch (_: Exception) {
            return stop(PreviewTerminal.OBSERVATION_FAILED)
        }
    }

    private fun stop(reason: PreviewTerminal): Boolean {
        if (closed) return false
        closed = true
        lease.close()
        var terminal = reason
        try {
            if (!opening) releaseSink()
        } catch (cancelled: CancellationException) {
            terminal = PreviewTerminal.CANCELLED
            throw cancelled
        } finally {
            buffer.fill(0)
            synth.reset()
            // Non-cancellation logging failure is terminal too; never re-enter or retry.
            try {
                diagnostic(terminal)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { }
        }
        return false
    }
    private fun releaseSink() {
        if (!attemptedOpen) return
        attemptedOpen = false
        try {
            sink.release()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { /* no retry */ }
    }

    override fun close() { stop(PreviewTerminal.CANCELLED) }
}
