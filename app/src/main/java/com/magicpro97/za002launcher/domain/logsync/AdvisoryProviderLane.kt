package com.magicpro97.za002launcher.domain.logsync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** One provider owner, no queued work. A timeout discards the result, not the underlying call. */
internal class AdvisoryProviderLane(private val scope: CoroutineScope) {
    private val reserved = AtomicBoolean(false)
    val busy: Boolean get() = reserved.get()
    fun tryAcquire(): Boolean = reserved.compareAndSet(false, true)
    fun release() { reserved.set(false) }

    fun <T> exclusive(action: () -> T): T? {
        if (!tryAcquire()) return null
        return try { action() } finally { release() }
    }

    suspend fun read(timeoutMs: Long, query: suspend () -> Boolean): Boolean =
        readAdmitted(timeoutMs, {}, query) == true

    /** null is pre-admission contention; false is failure of an admitted attempt. */
    suspend fun readAdmitted(timeoutMs: Long, onComplete: () -> Unit, query: suspend () -> Boolean): Boolean? {
        if (!tryAcquire()) return null
        val operation = scope.async(start = CoroutineStart.LAZY) { query() }
        operation.invokeOnCompletion { try { release() } finally { onComplete() } }
        operation.start()
        return withTimeoutOrNull(timeoutMs) { operation.await() } == true
    }
}

/** An advisory result cannot authorize a policy after an explicit action, even if its save failed. */
internal fun canApplyDiagnosticAdvisory(sameSnapshot: Boolean, observedEpoch: Long, currentEpoch: Long,
    mutationActive: Boolean, mutationUnconfirmed: Boolean): Boolean =
    sameSnapshot && observedEpoch == currentEpoch && !mutationActive && !mutationUnconfirmed
