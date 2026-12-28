package com.magicpro97.za002launcher.update

import android.system.Os
import android.system.OsConstants
import com.magicpro97.za002launcher.domain.update.UpdateConsent
import com.magicpro97.za002launcher.domain.update.ReadyUpdateProof
import com.magicpro97.za002launcher.domain.update.UpdateHandoff
import com.magicpro97.za002launcher.domain.update.HandoffPhase
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun syncUpdaterDirectory(directory: File) {
    val descriptor = Os.open(directory.path, OsConstants.O_RDONLY, 0)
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
    fun load(): UpdateConsent {
        check(!temporary.exists())
        if (!file.exists()) return UpdateConsent()
        check(file.length() in 1..65536)
        return DataInputStream(file.inputStream()).use { input ->
            check(input.readInt() == 4)
            val value = UpdateConsent(input.readBoolean(), input.readLong(), input.readBoolean(),
                input.readUTF().takeIf { it.isNotEmpty() }, input.readBoolean(),
                input.readLong().takeIf { it >= 0 }, input.readLong(), input.readUTF().takeIf { it.isNotEmpty() },
                input.readLong(), input.readLong(), input.readBoolean(), input.readLong().takeIf { it >= 0 },
                input.readInt().takeIf { it >= 0 }, if (input.readBoolean())
                    ReadyUpdateProof(input.readLong(), input.readUTF(), input.readUTF()) else null,
                if (input.readBoolean()) UpdateHandoff(HandoffPhase.valueOf(input.readUTF()), input.readLong(),
                    input.readLong(), input.readUTF(), input.readUTF()) else null, input.readBoolean())
            check(input.read() == -1 && value.generation >= 0 && value.acceptedSequence >= 0 && value.attemptedSequence >= 0 && value.attemptedVersion >= 0 &&
                (value.readyProof == null || value.readyProof.generation == value.generation) &&
                (value.handoff == null || value.readyProof != null) &&
                (value.lastAttemptedHash == null || Regex("[a-f0-9]{64}").matches(value.lastAttemptedHash)) &&
                (!value.enabled || value.source != null) && (value.source?.length ?: 0) <= 4096)
            value
        }
    }

    fun save(value: UpdateConsent): Boolean = try {
        require(value.generation >= 0 && value.acceptedSequence >= 0 && value.attemptedSequence >= 0 && value.attemptedVersion >= 0 &&
                (value.readyProof == null || value.readyProof.generation == value.generation) &&
                (value.handoff == null || value.readyProof != null) && (value.source?.length ?: 0) <= 4096)
        if (!directory.isDirectory) { check(directory.mkdirs()); directory.parentFile?.let(syncDirectory) }
        FileOutputStream(temporary).use { raw ->
            val data = DataOutputStream(raw)
            data.writeInt(4); data.writeBoolean(value.enabled); data.writeLong(value.generation)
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
            data.flush(); raw.fd.sync()
        }
        check(temporary.length() <= 65536)
        syncDirectory(directory)
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        syncDirectory(directory)
        load() == value
    } catch (_: Exception) { false }
}
