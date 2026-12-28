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

/** Single foreground owner. Public methods and state mutations confined to caller's main scope. */
internal class NetworkControlSession(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val events: () -> Flow<Unit>,
    private val observe: () -> NetworkCommandState,
    private val request: (PendingNetworkCommand, () -> Boolean) -> Boolean,
    private val parkedNow: () -> Boolean,
) {
    private val mutex = Mutex() // across successive foreground sessions, even if Binder is slow
    private val _state = MutableStateFlow(NetworkCommandState())
    val state = _state.asStateFlow()
    private var owner: Job? = null
    private var deadline: Job? = null
    private var commandJob: Job? = null
    private val failed = mutableSetOf<NetworkControlId>()

    fun start() {
        if (owner?.isActive == true) return
        val token = Job(scope.coroutineContext[Job])
        owner = token
        failed.clear()
        val session = CoroutineScope(scope.coroutineContext + token)
        session.launch {
            try {
                refresh(token)
                events().collect { refresh(token) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                if (owner === token) _state.value = NetworkCommandState()
            }
        }
    }

    fun stop() {
        deadline?.cancel()
        deadline = null
        commandJob?.cancel()
        owner?.cancel()
        owner = null
        _state.value = NetworkCommandState()
    }

    fun onParkLost() {
        if (_state.value.pending == null) return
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
        _state.value = admitted
        val session = CoroutineScope(scope.coroutineContext + token)
        deadline = session.launch {
            delay(NETWORK_CONFIRMATION_MS)
            if (_state.value.pending === command) {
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
                        val current = observe()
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
                        _state.value = _state.value.copy(pending = null)
                        applyObservation(observed)
                    } else {
                        failed += command.id
                        _state.value = _state.value.fail()
                    }
                    deadline?.cancel()
                    deadline = null
                    return@withLock
                }
                // Confirmation only from a current read, then platform events; never from setter.
                applyObservation(withContext(io) { observe() })
            }
        }
    }

    private suspend fun refresh(token: Job) = mutex.withLock {
        val result = withContext(io) { observe() }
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
        if (pending != null && result.identity(pending.id) !== pending.identity) {
            commandJob?.cancel()
        }
        _state.value = next
        if (next.pending == null) {
            deadline?.cancel()
            deadline = null
        }
    }
}
