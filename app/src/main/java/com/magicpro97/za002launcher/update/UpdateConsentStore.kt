package com.magicpro97.za002launcher.update

import android.system.Os
import android.system.OsConstants
import com.magicpro97.za002launcher.domain.update.UpdateConsent
import com.magicpro97.za002launcher.domain.update.UpdateRecovery
import com.magicpro97.za002launcher.domain.update.ReadyUpdateProof
import com.magicpro97.za002launcher.domain.update.UpdateHandoff
import com.magicpro97.za002launcher.domain.update.HandoffPhase
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

internal fun syncUpdaterDirectory(directory: File) {
    val descriptor = Os.open(directory.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
    try {
        check(OsConstants.S_ISDIR(Os.fstat(descriptor).st_mode))
        Os.fsync(descriptor)
    } finally { Os.close(descriptor) }
}

/** Local private state only. Pending/corrupt read is not permission to start or borrow a grant. */
internal class UpdateConsentStore(
    private val directory: File,
    private val syncDirectory: (File) -> Unit = ::syncUpdaterDirectory,
) {
    private val file = File(directory, "update-consent-v1.bin")
    private val temporary = File(directory, "update-consent-v1.pending")
    private fun attributes(target: File): BasicFileAttributes? = try {
        Files.readAttributes(target.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) { null }

    fun load(): UpdateConsent {
        val folder = attributes(directory) ?: return UpdateConsent()
        check(folder.isDirectory)
        check(attributes(temporary) == null)
        val info = attributes(file) ?: return UpdateConsent().also { check(attributes(temporary) == null) }
        check(info.isRegularFile && info.size() in 1..65536)
        return DataInputStream(Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS)).use { input ->
            val schema = input.readInt()
            check(schema in 4..6)
            val value = UpdateConsent(input.readBoolean(), input.readLong(), input.readBoolean(),
                input.readUTF().takeIf { it.isNotEmpty() }, input.readBoolean(),
                input.readLong().takeIf { it >= 0 }, input.readLong(), input.readUTF().takeIf { it.isNotEmpty() },
                input.readLong(), input.readLong(), input.readBoolean(), input.readLong().takeIf { it >= 0 },
                input.readInt().takeIf { it >= 0 }, if (input.readBoolean())
                    ReadyUpdateProof(input.readLong(), input.readUTF(), input.readUTF()) else null,
                if (input.readBoolean()) UpdateHandoff(HandoffPhase.valueOf(input.readUTF()), input.readLong(),
                    input.readLong(), input.readUTF(), input.readUTF()) else null, input.readBoolean(),
                if (schema >= 5) input.readUTF().takeIf { it.isNotEmpty() } else null,
                if (schema >= 6) UpdateRecovery.entries[input.readUnsignedByte()] else UpdateRecovery.AVAILABLE)
            check(input.read() == -1 && value.generation >= 0 && value.acceptedSequence >= 0 && value.attemptedSequence >= 0 && value.attemptedVersion >= 0 &&
                (value.readyProof == null || value.readyProof.generation == value.generation) &&
                (value.handoff == null || value.readyProof != null) &&
                (value.lastAttemptedHash == null || Regex("[a-f0-9]{64}").matches(value.lastAttemptedHash)) &&
                (!value.enabled || value.source != null) && (value.source?.length ?: 0) <= 4096 &&
                (value.authorizedPublisher == null || Regex("[a-f0-9]{64}").matches(value.authorizedPublisher)))
            check(attributes(temporary) == null)
            // 464 used the Wi-Fi-only schedule. First durable admission writes v6 before any read.
            if (schema == 5 && value.usable && value.ownedRead && value.authorizedPublisher != null &&
                value.readyProof == null && !value.handoffPending)
                value.copy(lastCheckMs = null, lastCheckWallMs = null, lastBootCount = null)
            else value
        }
    }

    fun save(value: UpdateConsent): Boolean = try {
        require(value.generation >= 0 && value.acceptedSequence >= 0 && value.attemptedSequence >= 0 && value.attemptedVersion >= 0 &&
                (value.readyProof == null || value.readyProof.generation == value.generation) &&
                (value.handoff == null || value.readyProof != null) && (value.source?.length ?: 0) <= 4096 &&
                (value.authorizedPublisher == null || Regex("[a-f0-9]{64}").matches(value.authorizedPublisher)))
        val parent = requireNotNull(directory.parentFile)
        check(attributes(parent)?.isDirectory == true)
        if (attributes(directory) == null) {
            Files.createDirectory(directory.toPath())
            syncDirectory(parent)
        }
        check(attributes(directory)?.isDirectory == true)
        val old = attributes(file)
        check(old == null || old.isRegularFile)
        check(attributes(temporary) == null)
        // Exclusive creation: an interrupted transaction or an unexpected link is
        // evidence of uncertainty, never an invitation to truncate the target.
        FileChannel.open(temporary.toPath(), StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
            val data = DataOutputStream(Channels.newOutputStream(channel))
            data.writeInt(6); data.writeBoolean(value.enabled); data.writeLong(value.generation)
            data.writeBoolean(value.guard); data.writeUTF(value.source ?: ""); data.writeBoolean(value.ownedRead)
            data.writeLong(value.lastCheckMs ?: -1); data.writeLong(value.acceptedSequence)
            data.writeUTF(value.lastAttemptedHash ?: "")
            data.writeLong(value.attemptedSequence); data.writeLong(value.attemptedVersion)
            data.writeBoolean(value.attemptRetryable); data.writeLong(value.lastCheckWallMs ?: -1)
            data.writeInt(value.lastBootCount ?: -1); data.writeBoolean(value.readyProof != null)
            value.readyProof?.let { proof ->
                data.writeLong(proof.generation); data.writeUTF(proof.metadata); data.writeUTF(proof.signatureBase64)
            }
            data.writeBoolean(value.handoff != null)
            value.handoff?.let { h ->
                data.writeUTF(h.phase.name); data.writeLong(h.verifiedAtSeconds); data.writeLong(h.priorVersion)
                data.writeUTF(h.priorSigner); data.writeUTF(h.candidateHash)
            }
            data.writeBoolean(value.ledgerUnknown)
            data.writeUTF(value.authorizedPublisher ?: "")
            data.writeByte(value.recovery.ordinal)
            data.flush(); channel.force(true)
        }
        val pending = requireNotNull(attributes(temporary))
        check(pending.isRegularFile && pending.size() in 1..65536)
        check(attributes(directory)?.isDirectory == true)
        syncDirectory(directory)
        val current = attributes(file)
        check((old == null && current == null) ||
            (old != null && current?.isRegularFile == true && old.fileKey() == current.fileKey()))
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        syncDirectory(directory)
        load() == value
    } catch (_: Exception) { false }
}
