package com.magicpro97.za002launcher.thermal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal const val OPTIONAL_QUALIFICATION_LIMIT_MS = 210_000L
internal const val OPTIONAL_MONITOR_SESSION_LIMIT_MS = 360_000L
internal const val OPTIONAL_MONITOR_COOLDOWN_MS = 900_000L

internal enum class ThermalDemand { CAMERA, LOG, UPDATE, ENGINE_DIAGNOSTIC }

/** Registration uncertainty is distinct from unproven actual worker quiescence. */
internal enum class ThermalCleanup { JOINED_REMOVED, JOINED_LISTENER_UNKNOWN, JOIN_UNKNOWN }

internal interface ThermalWorker {
    fun start()
    /** Reuse exact prior instance without registering, only after joined quiescence. */
    fun startLegacy(scope: CoroutineScope, onTier: (ThermalTier) -> Unit): Boolean = false
    suspend fun awaitStopped() { awaitCancellation() }
    /** Legacy reuse is permitted only for explicitly joined listener uncertainty. */
    suspend fun stopAndJoin(): ThermalCleanup
}

/** One process owner of the existing monitor. Demand updates are tiny in-memory transactions:
 * no registration, disk, Binder or worker join on the caller (including camera main thread). */
internal class ThermalDemandOwner(
    private val scope: CoroutineScope,
    private val evidence: OptionalThermalEvidence,
    private val clock: () -> Long,
    private val create: ((ThermalTier) -> Unit, (ThermalTier?, Long, Long?) -> Unit, (Long) -> Unit, CoroutineScope) -> ThermalWorker,
    private val log: (String) -> Unit,
) {
    private val lock = Any()
    private val slots = arrayOfNulls<Handle>(ThermalDemand.entries.size)
    private val _heat = MutableStateFlow(ThermalTier.NORMAL)
    val heat = _heat.asStateFlow()
    private val _cameraAwaitingWorker = MutableStateFlow(false)
    val cameraAwaitingWorker = _cameraAwaitingWorker.asStateFlow()
    private var session: Session? = null
    private var cooldownUntil = 0L
    private var cleanupUnknown = false
    private var joinUnknown = false
    private var retainedWorker: ThermalWorker? = null
    private var cameraPreviously = false
    private var failed = false

    private inner class Session(val owner: OptionalThermalEvidence.Owner?, var optionalStart: Long?,
        val legacyWorker: ThermalWorker? = null) {
        lateinit var job: Job
        var lastNormalAt: Long? = null
        var stopping = false
        var cleanup = if (legacyWorker == null) ThermalCleanup.JOINED_REMOVED else ThermalCleanup.JOINED_LISTENER_UNKNOWN
        var unexpectedFailure = false
        var reportedTier = false
        var started = false
        var worker: ThermalWorker? = legacyWorker
    }

    internal inner class Handle internal constructor(val kind: ThermalDemand, internal var wanted: Boolean) : AutoCloseable {
        fun set(value: Boolean) { change(this, value, false) }
        override fun close() { change(this, false, true) }
    }

    fun open(kind: ThermalDemand, initial: Boolean = false): Handle {
        val handle = Handle(kind, initial)
        synchronized(lock) {
            slots[kind.ordinal] = handle
            if (kind == ThermalDemand.CAMERA) failed = false
        }
        reconcile()
        return handle
    }

    private fun change(handle: Handle, wanted: Boolean, close: Boolean) {
        synchronized(lock) {
            if (slots[handle.kind.ordinal] !== handle) return
            handle.wanted = wanted
            if (close) slots[handle.kind.ordinal] = null
        }
        reconcile()
    }

    private fun cameraWanted() = slots[ThermalDemand.CAMERA.ordinal]?.wanted == true
    private fun anyWanted() = slots.any { it?.wanted == true }

    private fun reconcile() {
        var cancel: Job? = null
        var start: Job? = null
        var waiting = false
        var limited = false
        synchronized(lock) {
            val camera = cameraWanted()
            val wanted = anyWanted()
            val now = clock()
            val current = session
            if (camera && !cameraPreviously && current?.stopping == true) waiting = true
            if (current != null && !current.stopping) {
                if (!wanted || (current.legacyWorker != null && !camera)) {
                    current.stopping = true
                    current.owner?.close() // synchronously fence old callbacks, no platform operation
                    cancel = current.job
                } else if (camera) {
                    current.optionalStart = null
                    current.lastNormalAt = null
                } else if (current.optionalStart == null) {
                    current.optionalStart = now
                    current.lastNormalAt = now.takeIf { evidence.normalAt(now) }
                } else if (optionalLimitReached(current, now)) {
                    stopOptionalLocked(current, now)
                    cancel = current.job
                    limited = true
                }
            }
            if (!wanted) {
                failed = false
                _heat.value = ThermalTier.NORMAL
            } else if (current == null && scope.coroutineContext[Job]?.isActive != false && !failed &&
                ((!cleanupUnknown && !joinUnknown && (camera || now >= cooldownUntil)) ||
                    (cleanupUnknown && !joinUnknown && camera && retainedWorker != null))) {
                // Registration uncertainty: only the exact joined worker may be reused for CAMERA,
                // with no fresh listener or optional evidence owner.
                val legacy = retainedWorker.takeIf { cleanupUnknown }
                val next = Session(if (legacy == null) evidence.begin() else null,
                    now.takeUnless { camera || legacy != null }, legacy)
                session = next
                _heat.value = ThermalTier.SUSPENDED // conservative until actual monitor start, camera-only use
                next.job = scope.launch(start = CoroutineStart.LAZY) { runSession(next) }
                next.job.invokeOnCompletion { completed(next) }
                start = next.job
            } else if (camera && (current == null || current.stopping)) {
                _heat.value = ThermalTier.SUSPENDED
            }
            _cameraAwaitingWorker.value = camera && (session?.started != true || session?.stopping == true)
            cameraPreviously = camera
        }
        if (limited) log("thermal optional qualification ended; cooldown, no provider admission")
        if (waiting) log("thermal camera waiting for previous monitor quiescence; inference suspended")
        cancel?.cancel()
        start?.start()
    }

    private fun optionalLimitReached(owner: Session, at: Long): Boolean {
        val start = owner.optionalStart ?: return false
        return !cameraWanted() && (at - (owner.lastNormalAt ?: start) >= OPTIONAL_QUALIFICATION_LIMIT_MS ||
            at - start >= OPTIONAL_MONITOR_SESSION_LIMIT_MS)
    }

    private fun stopOptionalLocked(owner: Session, at: Long) {
        cooldownUntil = at + OPTIONAL_MONITOR_COOLDOWN_MS
        owner.stopping = true
        owner.owner?.close()
    }

    /** Reuse the monitor's own tick even when its fallback read is blocked. */
    private fun deadline(owner: Session, at: Long) {
        val cancel = synchronized(lock) {
            if (session !== owner || owner.stopping || !optionalLimitReached(owner, at)) null
            else { stopOptionalLocked(owner, at); owner.job }
        }
        if (cancel != null) {
            log("thermal optional qualification ended; cooldown, no provider admission")
            cancel.cancel()
        }
    }

    private fun publish(owner: Session, tier: ThermalTier?, at: Long, fallbackAt: Long?) {
        synchronized(lock) {
            if (session !== owner || owner.stopping) return
            owner.owner?.publish(tier, at, fallbackAt)
            if (evidence.normalAt(at)) owner.lastNormalAt = at
        }
        deadline(owner, at)
    }

    private suspend fun runSession(owner: Session) {
        var worker: ThermalWorker? = null
        try {
            val tierSink: (ThermalTier) -> Unit = { tier -> synchronized(lock) {
                if (session === owner && !owner.stopping) { owner.reportedTier = true; _heat.value = tier }
            } }
            val legacy = owner.legacyWorker
            val currentWorker = legacy ?: create(tierSink,
                { tier, at, fallback -> publish(owner, tier, at, fallback) },
                { at -> deadline(owner, at) }, CoroutineScope(coroutineContext))
            worker = currentWorker
            owner.worker = currentWorker
            if (legacy != null) {
                log("thermal camera reuses joined legacy monitor; listener uncertain, optional unavailable")
                check(currentWorker.startLegacy(CoroutineScope(coroutineContext), tierSink))
            } else currentWorker.start()
            synchronized(lock) {
                // Monitor starts with legacy NORMAL fallback; only optional true evidence is strict.
                if (session === owner && !owner.stopping) {
                    owner.started = true
                    _cameraAwaitingWorker.value = false
                    if (!owner.reportedTier) _heat.value = ThermalTier.NORMAL
                }
            }
            currentWorker.awaitStopped()
            synchronized(lock) { if (!owner.stopping) owner.unexpectedFailure = true }
        } catch (cancelled: CancellationException) {
            synchronized(lock) {
                if (!owner.stopping && scope.coroutineContext[Job]?.isActive != false)
                    owner.unexpectedFailure = true
            }
            throw cancelled
        }
        catch (_: Exception) { synchronized(lock) { owner.unexpectedFailure = true } }
        finally {
            synchronized(lock) { owner.stopping = true; owner.owner?.close() }
            owner.cleanup = withContext(NonCancellable) {
                try { worker?.stopAndJoin() ?: owner.cleanup }
                catch (_: Exception) { ThermalCleanup.JOIN_UNKNOWN }
            }
        }
    }

    private fun completed(owner: Session) {
        var blocked = false
        synchronized(lock) {
            if (session !== owner) return
            owner.owner?.close()
            session = null
            when (owner.cleanup) {
                ThermalCleanup.JOINED_REMOVED -> {
                    cleanupUnknown = false; joinUnknown = false; retainedWorker = null
                }
                ThermalCleanup.JOINED_LISTENER_UNKNOWN -> {
                    cleanupUnknown = true; joinUnknown = false; retainedWorker = owner.worker; blocked = true
                }
                ThermalCleanup.JOIN_UNKNOWN -> {
                    cleanupUnknown = true; joinUnknown = true; retainedWorker = owner.worker; blocked = true
                }
            }
            if (owner.unexpectedFailure) { failed = true; blocked = true }
            _cameraAwaitingWorker.value = cameraWanted()
            _heat.value = if (cameraWanted()) ThermalTier.SUSPENDED else ThermalTier.NORMAL
        }
        if (blocked) log(if (owner.cleanup == ThermalCleanup.JOIN_UNKNOWN)
            "thermal actual worker quiescence unknown; no successor or legacy restart"
        else "thermal monitor cleanup or worker unavailable; optional denied, camera legacy reuse when joined")
        reconcile()
    }
}
