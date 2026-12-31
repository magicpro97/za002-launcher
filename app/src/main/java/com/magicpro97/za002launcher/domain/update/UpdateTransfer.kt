package com.magicpro97.za002launcher.domain.update

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal const val UPDATE_BUFFER_BYTES = 16 * 1024

internal enum class UpdateTransferResult { VERIFIED, TRANSIENT, REJECTED }

/** Exact length/hash mismatch is permanent; a known eligibility loss is transient. */
internal fun copyUpdateResult(
    input: InputStream, output: OutputStream, expectedBytes: Long, expectedSha256: String,
    allowed: () -> Boolean, onPercent: (Int) -> Unit,
    onReadInterrupted: () -> Unit = {},
): UpdateTransferResult {
    if (expectedBytes !in 1..UPDATE_APK_MAX_BYTES || !Regex("[a-f0-9]{64}").matches(expectedSha256))
        return UpdateTransferResult.REJECTED
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(UPDATE_BUFFER_BYTES)
    var accepted = 0L
    var previous = -1
    fun interrupted(): UpdateTransferResult {
        onReadInterrupted()
        return UpdateTransferResult.TRANSIENT
    }
    try {
        while (accepted < expectedBytes) {
            if (!allowed()) return interrupted()
            val requested = minOf(buffer.size.toLong(), expectedBytes - accepted).toInt()
            val count = input.read(buffer, 0, requested)
            if (!allowed()) return interrupted()
            if (count <= 0 || count > requested) return UpdateTransferResult.REJECTED
            try { output.write(buffer, 0, count) }
            catch (_: java.io.IOException) { return UpdateTransferResult.TRANSIENT }
            digest.update(buffer, 0, count)
            accepted += count
            val percent = (accepted * 100 / expectedBytes).toInt()
            if (percent != previous) { previous = percent; onPercent(percent) }
        }
        if (!allowed()) return interrupted()
        if (input.read() != -1) return UpdateTransferResult.REJECTED
        if (digest.digest().joinToString("") { "%02x".format(it) } != expectedSha256)
            return UpdateTransferResult.REJECTED
        return if (allowed()) UpdateTransferResult.VERIFIED else interrupted()
    } catch (_: java.io.IOException) {
        return interrupted()
    }
}

internal fun copyVerifiedUpdate(
    input: InputStream, output: OutputStream, expectedBytes: Long, expectedSha256: String,
    allowed: () -> Boolean, onPercent: (Int) -> Unit,
): Boolean = copyUpdateResult(input, output, expectedBytes, expectedSha256, allowed, onPercent) == UpdateTransferResult.VERIFIED

internal enum class UpdateHomeState { HIDDEN, PROGRESS, VERIFYING, READY }
internal fun updateHomeState(
    enabled: Boolean, eligible: Boolean, fitsAndUncovered: Boolean, percent: Int?,
    signedDigestVerified: Boolean, fullPackageVerified: Boolean, installerConfirmed: Boolean,
): UpdateHomeState = when {
    !enabled || !eligible || !fitsAndUncovered || !installerConfirmed || percent == null || percent !in 0..100 -> UpdateHomeState.HIDDEN
    percent < 100 -> UpdateHomeState.PROGRESS
    signedDigestVerified && fullPackageVerified && installerConfirmed -> UpdateHomeState.READY
    else -> UpdateHomeState.VERIFYING
}
