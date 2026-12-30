package com.magicpro97.za002launcher.resource

import android.content.Context
import com.magicpro97.za002launcher.logsync.DiagnosticSyncStore
import com.magicpro97.za002launcher.update.UpdateConsentStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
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
                ?: if (state.ownedModes != 0 || state.acquisitionPending || state.enabled || state.consentMutation != null) PersistedGrantClaim.Unknown
                else PersistedGrantClaim.Absent
        },
        readUpdaterClaim = {
            updaterClaim(File(context.filesDir, "app-updater"))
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


// Before updater code is merged, prior test APKs may nevertheless have left its
// ledger/grant. Only definite absence permits mutation; present or unreadable is
// unknown. The updater integration must replace this with strict ledger parsing.
internal fun priorUpdaterClaim(path: File, read: (File) -> Unit = {
    Files.readAttributes(it.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
}): PersistedGrantClaim = try {
    read(path)
    PersistedGrantClaim.Unknown
} catch (_: NoSuchFileException) {
    PersistedGrantClaim.Absent
} catch (_: Exception) {
    PersistedGrantClaim.Unknown
}

internal fun updaterClaim(directory: File): PersistedGrantClaim = try {
    val state = UpdateConsentStore(directory).load()
    when {
        state.ledgerUnknown -> PersistedGrantClaim.Unknown
        state.source != null && state.source.isNotBlank() -> PersistedGrantClaim.Reserved(state.source)
        state.source != null || state.enabled || state.ownedRead || state.guard || state.handoffPending ||
            state.readyProof != null -> PersistedGrantClaim.Unknown
        else -> PersistedGrantClaim.Absent
    }
} catch (_: Exception) { PersistedGrantClaim.Unknown }
