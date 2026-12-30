package com.magicpro97.za002launcher.logsync

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import java.util.concurrent.atomic.AtomicReference

/** Two fixed, event-only emitters. At most eight attempts per foreground/capture, no queued retry. */
internal class NetworkAvailabilityReporter(private val log: AppLog) {
    private data class Stamp(val owner: Any, val marker: DiagnosticMarker?, val capture: Any?, val attempts: Int)
    private val last = AtomicReference<Stamp?>()
    fun newForeground(owner: Any) { last.set(Stamp(owner, null, null, 0)) }
    fun stopForeground(owner: Any) {
        last.updateAndGet { previous -> if (previous?.owner === owner) null else previous }
    }
    fun report(owner: Any, marker: DiagnosticMarker, evidenceCurrent: () -> Boolean = { true }) {
        val capture = log.diagnosticCaptureIdentity()
        val previous = last.get() ?: return
        if (previous.owner !== owner || !evidenceCurrent()) return
        val sameCapture = previous.capture === capture
        val attempts = if (sameCapture) previous.attempts else 0
        if (attempts >= 8 || (sameCapture && previous.marker == marker)) return
        val pending = Stamp(owner, marker, capture, attempts + 1)
        if (!last.compareAndSet(previous, pending)) return
        // A stale immutable snapshot may not consume this foreground's attempt budget.
        if (!evidenceCurrent()) {
            last.compareAndSet(pending, previous)
            return
        }
        // A busy optional lane is not delivery. A later real event may make a new bounded attempt.
        if (!log.tryWriteOptionalDiagnostic(marker, capture) { last.get()?.owner === owner && evidenceCurrent() }) {
            if (!evidenceCurrent()) last.compareAndSet(pending, previous)
            else last.compareAndSet(pending, pending.copy(marker = null))
        }
    }
}
