package com.magicpro97.za002launcher.resource

import android.content.Context
import com.magicpro97.za002launcher.logsync.DiagnosticSyncStore
import com.magicpro97.za002launcher.update.UpdateConsentStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

internal enum class GrantOwner { LOG_SYNC, UPDATER }
internal sealed interface PersistedGrantClaim {
    data object Absent : PersistedGrantClaim
    data object Unknown : PersistedGrantClaim
    // Exact URI is private in-memory ownership evidence, never a diagnostic field.
    data class Reserved(val uri: String) : PersistedGrantClaim
}

/** Serializes explicit app-level persisted grant ownership transactions, independent of bulk IO. */
@Singleton
internal class PersistedGrantTransactions(
    private val readLogClaim: () -> PersistedGrantClaim,
    private val readUpdaterClaim: () -> PersistedGrantClaim,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        readLogClaim = {
            val state = DiagnosticSyncStore(context.filesDir).load()
            state.destination?.let { PersistedGrantClaim.Reserved(it) }
                ?: if (state.ownedModes != 0 || state.acquisitionPending) PersistedGrantClaim.Unknown
                else PersistedGrantClaim.Absent
        },
        readUpdaterClaim = {
            val state = UpdateConsentStore(File(context.filesDir, "app-updater")).load()
            if (state.ledgerUnknown) PersistedGrantClaim.Unknown
            else state.source?.let { PersistedGrantClaim.Reserved(it) }
                ?: if (state.ownedRead || state.enabled) PersistedGrantClaim.Unknown
                else PersistedGrantClaim.Absent
        },
    )

    private val active = AtomicReference<Transaction?>()
    fun tryAcquire(owner: GrantOwner): Transaction? {
        val token = Transaction(owner)
        return token.takeIf { active.compareAndSet(null, it) }
    }

    internal inner class Transaction(private val owner: GrantOwner) : Closeable {
        /** A stale/ambiguous other durable reservation vetoes even when the OS grant is absent. */
        fun canTouch(uri: String): Boolean {
            if (active.get() !== this || uri.isBlank()) return false
            val other = try {
                if (owner == GrantOwner.LOG_SYNC) readUpdaterClaim() else readLogClaim()
            } catch (_: Exception) { PersistedGrantClaim.Unknown }
            return active.get() === this && when (other) {
                PersistedGrantClaim.Absent -> true
                PersistedGrantClaim.Unknown -> false
                is PersistedGrantClaim.Reserved -> other.uri != uri
            }
        }

        override fun close() { active.compareAndSet(this, null) }
    }
}
