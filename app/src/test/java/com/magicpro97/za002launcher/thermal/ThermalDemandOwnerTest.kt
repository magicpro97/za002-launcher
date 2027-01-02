package com.magicpro97.za002launcher.thermal

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThermalDemandOwnerTest {
    @Test fun noDemandNoWorkerConcurrentOwnersShareAndCameraHandoffRetainsMonitor() = runTest {
        var starts = 0
        var stops = 0
        val evidence = OptionalThermalEvidence()
        val owner = ThermalDemandOwner(backgroundScope, evidence, { currentTime }, { _, _, _, _ ->
            starts++
            object : ThermalWorker {
                override fun start() {}
                override suspend fun stopAndJoin(): ThermalCleanup { stops++; return ThermalCleanup.JOINED_REMOVED }
            }
        }, {})
        runCurrent()
        assertEquals(0, starts)
        val log = owner.open(ThermalDemand.LOG)
        val update = owner.open(ThermalDemand.UPDATE)
        log.set(true); log.set(true); update.set(true)
        runCurrent()
        assertEquals(1, starts)
        val camera = owner.open(ThermalDemand.CAMERA, true)
        runCurrent()
        assertEquals(1, starts)
        camera.close(); log.close()
        runCurrent()
        assertEquals(0, stops)
        update.close()
        runCurrent()
        assertEquals(1, stops)
        assertNull(evidence.changes.value.owner)
    }

    @Test fun blockedStopFencesOldEvidenceAndNeverStartsDuplicateCameraWorker() = runTest {
        var starts = 0
        val release = CompletableDeferred<Boolean>()
        var oldEvidence: ((ThermalTier?, Long, Long?) -> Unit)? = null
        val evidence = OptionalThermalEvidence()
        val owner = ThermalDemandOwner(backgroundScope, evidence, { currentTime }, { _, publish, _, _ ->
            starts++
            if (starts == 1) oldEvidence = publish
            object : ThermalWorker {
                override fun start() {}
                override suspend fun stopAndJoin(): ThermalCleanup { release.await(); return ThermalCleanup.JOINED_REMOVED }
            }
        }, {})
        val log = owner.open(ThermalDemand.LOG, true)
        runCurrent()
        oldEvidence?.invoke(ThermalTier.NORMAL, currentTime, null)
        assertNotNull(evidence.changes.value.owner)
        log.close()
        runCurrent()
        val camera = owner.open(ThermalDemand.CAMERA, true)
        runCurrent()
        assertEquals(1, starts)
        assertEquals(ThermalTier.SUSPENDED, owner.heat.value)
        assertTrue(owner.cameraAwaitingWorker.value)
        oldEvidence?.invoke(ThermalTier.NORMAL, currentTime, null)
        assertNull(evidence.changes.value.owner)
        release.complete(true)
        runCurrent()
        assertEquals(2, starts)
        assertNotNull(evidence.changes.value.owner)
        camera.close(); runCurrent()
    }

    @Test fun optionalQualificationExpiresAndCannotRestartPerSampleButCameraOverridesCooldown() = runTest {
        var now = 0L
        var starts = 0
        var publish: ((ThermalTier?, Long, Long?) -> Unit)? = null
        val evidence = OptionalThermalEvidence()
        val owner = ThermalDemandOwner(backgroundScope, evidence, { now }, { _, observe, _, _ ->
            starts++; publish = observe
            object : ThermalWorker {
                override fun start() {}
                override suspend fun stopAndJoin() = ThermalCleanup.JOINED_REMOVED
            }
        }, {})
        val log = owner.open(ThermalDemand.LOG, true)
        runCurrent()
        now = OPTIONAL_QUALIFICATION_LIMIT_MS
        publish?.invoke(null, now, null)
        runCurrent()
        assertNull(evidence.changes.value.owner)
        repeat(4) { log.set(true); runCurrent() }
        assertEquals(1, starts)
        val camera = owner.open(ThermalDemand.CAMERA, true)
        runCurrent()
        assertEquals(2, starts)
        camera.close(); log.close(); runCurrent()
    }
    @Test fun unknownUnregisterReusesSameReadOnlyWorkerForCameraWithoutOptionalProof() = runTest {
        var starts = 0
        var legacyStarts = 0
        var removals = 0
        val messages = mutableListOf<String>()
        val evidence = OptionalThermalEvidence()
        var oldPublish: ((ThermalTier?, Long, Long?) -> Unit)? = null
        val owner = ThermalDemandOwner(backgroundScope, evidence, { currentTime }, { _, publish, _, _ ->
            starts++; oldPublish = publish
            object : ThermalWorker {
                override fun start() {}
                override fun startLegacy(scope: kotlinx.coroutines.CoroutineScope, onTier: (ThermalTier) -> Unit): Boolean {
                    legacyStarts++
                    onTier(ThermalTier.REDUCED)
                    return true
                }
                override suspend fun stopAndJoin(): ThermalCleanup { removals++; return if (removals >= 2) ThermalCleanup.JOINED_REMOVED else ThermalCleanup.JOINED_LISTENER_UNKNOWN }
            }
        }, { messages += it })
        val update = owner.open(ThermalDemand.UPDATE, true)
        runCurrent()
        update.close(); runCurrent()
        assertEquals(1, starts)
        assertEquals(1, removals)
        assertNull(evidence.changes.value.owner)
        val camera = owner.open(ThermalDemand.CAMERA, true)
        runCurrent()
        assertEquals(1, starts)
        assertEquals(1, legacyStarts)
        assertEquals(ThermalTier.REDUCED, owner.heat.value)
        assertFalse(owner.cameraAwaitingWorker.value)
        oldPublish?.invoke(ThermalTier.NORMAL, currentTime, null)
        assertNull(evidence.changes.value.owner)
        assertTrue(messages.any { it.contains("legacy") })
        val log = owner.open(ThermalDemand.LOG, true)
        camera.close(); runCurrent()
        assertEquals(2, removals)
        assertEquals(2, starts) // only after confirmed removal, clean new instance
        assertNotNull(evidence.changes.value.owner)
        log.close(); runCurrent()
    }

    @Test fun oldCameraHandleCannotReleaseSuccessorAndOptionalTickCanCancelBlockedQualification() = runTest {
        var now = 0L
        var starts = 0
        var tick: ((Long) -> Unit)? = null
        val evidence = OptionalThermalEvidence()
        val owner = ThermalDemandOwner(backgroundScope, evidence, { now }, { _, _, deadline, _ ->
            starts++; tick = deadline
            object : ThermalWorker {
                override fun start() {}
                override suspend fun stopAndJoin() = ThermalCleanup.JOINED_REMOVED
            }
        }, {})
        val old = owner.open(ThermalDemand.CAMERA, true)
        runCurrent()
        val current = owner.open(ThermalDemand.CAMERA, true)
        old.close(); runCurrent()
        assertEquals(1, starts)
        val update = owner.open(ThermalDemand.UPDATE, true)
        current.close(); runCurrent()
        now = OPTIONAL_QUALIFICATION_LIMIT_MS
        tick?.invoke(now); runCurrent() // no thermal sample callback
        assertNull(evidence.changes.value.owner)
        update.set(true); runCurrent(); assertEquals(1, starts)
        now += OPTIONAL_MONITOR_COOLDOWN_MS
        update.set(true); runCurrent(); assertEquals(2, starts)
        update.close(); runCurrent()
    }

    @Test fun thrownBeforeActualJoinCannotAuthorizeLegacyOrNewWorker() = runTest {
        var starts = 0
        var legacyStarts = 0
        val evidence = OptionalThermalEvidence()
        val owner = ThermalDemandOwner(backgroundScope, evidence, { currentTime }, { _, _, _, _ ->
            starts++
            object : ThermalWorker {
                override fun start() {}
                override fun startLegacy(scope: kotlinx.coroutines.CoroutineScope, onTier: (ThermalTier) -> Unit): Boolean {
                    legacyStarts++; return true
                }
                override suspend fun stopAndJoin(): ThermalCleanup = error("fixture before actual join")
            }
        }, {})
        val log = owner.open(ThermalDemand.LOG, true)
        runCurrent()
        log.close(); runCurrent()
        owner.open(ThermalDemand.CAMERA, true)
        runCurrent()
        assertEquals(1, starts)
        assertEquals(0, legacyStarts)
        assertTrue(owner.cameraAwaitingWorker.value)
        assertEquals(ThermalTier.SUSPENDED, owner.heat.value)
        assertNull(evidence.changes.value.owner)
    }

}
