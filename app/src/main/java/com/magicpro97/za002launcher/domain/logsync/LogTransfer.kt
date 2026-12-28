package com.magicpro97.za002launcher.domain.logsync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

internal enum class TransferOutcome { NOT_ELIGIBLE, UNCONFIRMED, PROVIDER_ACCEPTED }

/** One attempt only. A persisted attempted marker makes any interrupted write ambiguous on restart. */
internal suspend fun exportDiagnosticChunk(
    chunk: DiagnosticChunk,
    attempted: Boolean,
    eligible: () -> Boolean,
    persistAttempted: suspend () -> Boolean,
    writeNew: suspend (DiagnosticChunk, () -> Boolean) -> DiagnosticReceipt?,
): TransferOutcome {
    val context = currentCoroutineContext()
    val guard = { context.isActive && eligible() }
    if (attempted) return TransferOutcome.UNCONFIRMED
    if (!guard()) return TransferOutcome.NOT_ELIGIBLE
    if (!persistAttempted()) return TransferOutcome.NOT_ELIGIBLE
    if (!guard()) return TransferOutcome.UNCONFIRMED
    return try {
        val receipt = writeNew(chunk, guard)
        context.ensureActive()
        if (guard() && receipt == DiagnosticReceipt(chunk.id, chunk.payloadSha256)) {
            TransferOutcome.PROVIDER_ACCEPTED
        } else TransferOutcome.UNCONFIRMED
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        TransferOutcome.UNCONFIRMED
    } catch (_: java.io.IOException) {
        TransferOutcome.UNCONFIRMED
    }
}
