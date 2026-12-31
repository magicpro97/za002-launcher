package com.magicpro97.za002launcher.domain.update

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class UpdateTransferTest {
    private val payload = ByteArray(40_000) { (it % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

    @Test fun actualBytesAndHashOnlyBoundedPassiveProgress() {
        val progress = mutableListOf<Int>()
        val output = ByteArrayOutputStream()
        assertTrue(copyVerifiedUpdate(ByteArrayInputStream(payload), output, payload.size.toLong(), hash, { true }, progress::add))
        assertArrayEquals(payload, output.toByteArray())
        assertEquals(100, progress.last())
        assertEquals(progress.distinct(), progress)
        assertFalse(copyVerifiedUpdate(ByteArrayInputStream(payload + 1.toByte()), ByteArrayOutputStream(), payload.size.toLong(), hash, { true }, {}))
        assertFalse(copyVerifiedUpdate(ByteArrayInputStream(payload), ByteArrayOutputStream(), payload.size.toLong(), "f".repeat(64), { true }, {}))
    }

    @Test fun failedDiskWriteCannotSignalSourceInterruption() {
        val disk = object : java.io.OutputStream() {
            override fun write(value: Int) = throw java.io.IOException("disk full")
        }
        assertEquals(UpdateTransferResult.TRANSIENT, copyUpdateResult(payload.inputStream(), disk,
            payload.size.toLong(), hash, { true }, {}, { fail("disk error signalled network interruption") }))
    }

    @Test fun conditionLossAfterOneChunkCannotVerify() {
        var allowed = true
        val output = ByteArrayOutputStream()
        assertFalse(copyVerifiedUpdate(ByteArrayInputStream(payload), output, payload.size.toLong(), hash, { allowed }, { allowed = false }))
        assertTrue(output.size() <= UPDATE_BUFFER_BYTES)
    }

    @Test fun iconMustNotBeGreenBeforeIndependentPackageAndInstallerEvidence() {
        assertEquals(UpdateHomeState.HIDDEN, updateHomeState(false, true, true, 100, true, true, true))
        assertEquals(UpdateHomeState.PROGRESS, updateHomeState(true, true, true, 38, false, false, true))
        assertEquals(UpdateHomeState.VERIFYING, updateHomeState(true, true, true, 100, true, false, true))
        assertEquals(UpdateHomeState.HIDDEN, updateHomeState(true, true, true, 100, true, true, false))
        assertEquals(UpdateHomeState.READY, updateHomeState(true, true, true, 100, true, true, true))
        assertEquals(UpdateHomeState.HIDDEN, updateHomeState(true, false, true, 100, true, true, true))
        assertEquals(UpdateHomeState.HIDDEN, updateHomeState(true, true, false, 100, true, true, true))
    }
}
