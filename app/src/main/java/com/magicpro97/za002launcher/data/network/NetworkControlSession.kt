package com.magicpro97.za002launcher.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val NETWORK_CONFIRMATION_MS = 5_000L

internal enum class NetworkCommandOutcome {
    CONFIRMED, ALREADY_TARGET_NO_WRITE, REQUEST_REJECTED_OR_UNAVAILABLE, UNKNOWN,
    DENIED, TIMEOUT, CANCELLED_PARK_LOST, CANCELLED_FOREGROUND, BINDING_CHANGED, OBSERVATION_FAILED,
}

/** Fixed categorical terminal marker; no target, binding, subscriber or platform error text. */
internal data class NetworkCommandDiagnostic(
    val control: NetworkControlId,
    val outcome: NetworkCommandOutcome,
    val requestAcceptanceObserved: Boolean,
) {
    fun logLine() = "networkCommand control=$control outcome=$outcome requestAcceptanceObserved=$requestAcceptanceObserved"
}

/** Single foreground owner. Public methods and state mutations confined to caller's main scope. */
internal class NetworkControlSession(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val events: () -> Flow<Unit>,
    private val observe: () -> NetworkCommandState,
    private val request: (PendingNetworkCommand, () -> Boolean) -> Boolean,
    private val parkedNow: () -> Boolean,
    private val onTerminal: (NetworkCommandDiagnostic) -> Unit = {},
    private val eventsForOwner: (Job) -> Flow<Unit> = { events() },
    private val observeForOwner: (Job) -> NetworkCommandState = { observe() },
    private val ownerChanged: (Job?) -> Unit = {},
) {
    private val mutex = Mutex() // across successive foreground sessions, even if Binder is slow
    private val _state = MutableStateFlow(NetworkCommandState())
    val state = _state.asStateFlow()
    private var owner: Job? = null
    private var deadline: Job? = null
    private var commandJob: Job? = null
    private val failed = mutableSetOf<NetworkControlId>()
    private var acceptedCommand: PendingNetworkCommand? = null

    fun start() {
        if (owner?.isActive == true) return
        val token = Job(scope.coroutineContext[Job])
        owner = token
        ownerChanged(token)
        failed.clear()
        acceptedCommand = null
        val session = CoroutineScope(scope.coroutineContext + token)
        session.launch {
            try {
                refresh(token)
                eventsForOwner(token).collect { refresh(token) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                if (owner === token) {
                    terminal(NetworkCommandOutcome.OBSERVATION_FAILED)
                    deadline?.cancel()
                    deadline = null
                    commandJob?.cancel()
                    _state.value = NetworkCommandState()
                }
            }
        }
    }

    fun stop() {
        terminal(NetworkCommandOutcome.CANCELLED_FOREGROUND)
        deadline?.cancel()
        deadline = null
        commandJob?.cancel()
        owner?.cancel()
        owner = null
        ownerChanged(null)
        _state.value = NetworkCommandState()
    }

    fun onParkLost() {
        if (_state.value.pending == null) return
        terminal(NetworkCommandOutcome.CANCELLED_PARK_LOST)
        _state.value = _state.value.fail()
        deadline?.cancel()
        deadline = null
        commandJob?.cancel()
    }

    fun tap(id: NetworkControlId) {
        val token = owner?.takeIf { it.isActive } ?: return
        if (commandJob?.isCompleted == false) return
        val admitted = _state.value.admit(id, parkedNow()) ?: return
        val command = admitted.pending ?: return
        acceptedCommand = null
        _state.value = admitted
        val session = CoroutineScope(scope.coroutineContext + token)
        deadline = session.launch {
            delay(NETWORK_CONFIRMATION_MS)
            if (_state.value.pending === command) {
                terminal(NetworkCommandOutcome.TIMEOUT)
                failed += command.id
                _state.value = _state.value.fail()
                commandJob?.cancel()
            }
        }
        commandJob = session.launch {
            mutex.withLock {
                if (_state.value.pending !== command) return@withLock
                var noWriteObservation: NetworkCommandState? = null
                val accepted = try {
                    withContext(io) {
                        ensureActive()
                        val current = observeForOwner(token)
                        val currentState = current.state(command.id)
                        if (current.identity(command.id) !== command.identity ||
                            (currentState != AuditState.ON && currentState != AuditState.OFF) ||
                            currentState == command.target) {
                            noWriteObservation = current
                            false
                        } else request(command) { token.isActive && _state.value.pending === command && parkedNow() }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    false
                }
                if (owner !== token || _state.value.pending !== command) return@withLock
                if (!accepted) {
                    val observed = noWriteObservation
                    if (observed != null) {
                        // Replacement or external transition is not a rejected write; drop the
                        // old intent and publish the new independent actual observation.
                        terminal(observationOutcome(command, observed))
                        _state.value = _state.value.copy(pending = null)
                        applyObservation(observed)
                    } else {
                        terminal(NetworkCommandOutcome.REQUEST_REJECTED_OR_UNAVAILABLE)
                        failed += command.id
                        _state.value = _state.value.fail()
                    }
                    deadline?.cancel()
                    deadline = null
                    return@withLock
                }
                acceptedCommand = command
                // Confirmation only from a current read, then platform events; never from setter.
                try {
                    applyObservation(withContext(io) { observeForOwner(token) })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    terminal(NetworkCommandOutcome.OBSERVATION_FAILED)
                    failed += command.id
                    _state.value = _state.value.fail()
                    deadline?.cancel()
                    deadline = null
                }
            }
        }
    }

    private suspend fun refresh(token: Job) = mutex.withLock {
        val result = withContext(io) { observeForOwner(token) }
        if (owner === token && token.isActive) applyObservation(result)
    }

    private fun applyObservation(observation: NetworkCommandState) {
        val result = observation.copy(
            wifi = if (NetworkControlId.WIFI in failed) AuditState.UNKNOWN else observation.wifi,
            mobile = if (NetworkControlId.MOBILE in failed) AuditState.UNKNOWN else observation.mobile,
        )
        val old = _state.value
        val pending = old.pending
        // Unknown can also be a legitimate radio transition; hide until confirmed but keep
        // the sole pending slot/deadline. Denied or confirmed target finishes it.
        val next = if (pending != null && result.identity(pending.id) === pending.identity &&
            result.state(pending.id) == AuditState.UNKNOWN) {
            result.copy(pending = pending)
        } else old.observe(result)
        if (pending != null && next.pending == null) {
            terminal(observationOutcome(pending, result))
            if (result.identity(pending.id) !== pending.identity) commandJob?.cancel()
        }
        _state.value = next
        if (next.pending == null) {
            deadline?.cancel()
            deadline = null
        }
    }

    private fun observationOutcome(command: PendingNetworkCommand, observed: NetworkCommandState): NetworkCommandOutcome =
        when {
            observed.identity(command.id) !== command.identity -> NetworkCommandOutcome.BINDING_CHANGED
            observed.state(command.id) == AuditState.DENIED -> NetworkCommandOutcome.DENIED
            observed.state(command.id) == command.target &&
                acceptedCommand === command -> NetworkCommandOutcome.CONFIRMED
            observed.state(command.id) == command.target -> NetworkCommandOutcome.ALREADY_TARGET_NO_WRITE
            else -> NetworkCommandOutcome.UNKNOWN
        }

    /** Main-confined, exactly once before the caller clears the single pending command. */
    private fun terminal(outcome: NetworkCommandOutcome) {
        val command = _state.value.pending ?: return
        val accepted = acceptedCommand === command
        acceptedCommand = null
        // Existing production AppLog sink only enqueues to its IO owner. No new jobs/queue.
        // Diagnostics are best-effort and must never interfere with command cleanup.
        try { onTerminal(NetworkCommandDiagnostic(command.id, outcome, accepted)) }
        catch (_: RuntimeException) { /* Optional diagnostic failure. */ }
    }

}
