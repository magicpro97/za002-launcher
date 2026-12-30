package com.magicpro97.za002launcher.logsync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.PowerManager
import android.os.Build
import android.os.ext.SdkExtensions
import android.os.CancellationSignal
import android.os.StatFs
import android.os.SystemClock
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.resource.OptionalIoLease
import com.magicpro97.za002launcher.resource.PersistedGrantTransactions
import com.magicpro97.za002launcher.resource.GrantOwner
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.DiagnosticCapture
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.domain.drivingState
import com.magicpro97.za002launcher.domain.logsync.*
import com.magicpro97.za002launcher.thermal.ThermalTier
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

private const val STABLE_MS = 60_000L
private const val DEADLINE_MS = 30_000L

internal data class DiagnosticSyncUi(
    val enabled: Boolean = false, val paused: Boolean = false, val pending: Int = 0,
    val acceptedAt: Long? = null, val busy: Boolean = false, val hasDestination: Boolean = false,
    val gaps: Int = 0, val revokeIncomplete: Boolean = false, val pickerAvailable: Boolean = false,
    val settingsReady: Boolean = false, val mutationUnconfirmed: Boolean = false, val ambiguousPackage: Boolean = false,
    val resumeAvailable: Boolean = false, val resumeAwaitingExit: Boolean = false,
    val localReady: Boolean = false,
)

/** Process-owned optional event-driven export; no wakeups while the app is dead or OFF. */
@Singleton
internal class DiagnosticSyncCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scope: CoroutineScope,
    private val driving: DrivingLock,
    private val gear: GearSource,
    private val resources: ResourceManager,
    private val detection: DetectGate,
    private val camera: CameraPreviewBridge,
    private val stock: Stock360Handover,
    private val appLog: AppLog,
    private val optionalIo: OptionalIoLease,
    private val grantTransactions: PersistedGrantTransactions,
    private val processThermal: com.magicpro97.za002launcher.thermal.ProcessThermalMonitor,
) {
    private val store by lazy { DiagnosticSyncStore(context.filesDir) }
    private val source by lazy { DiagnosticLogSource(File(context.filesDir, "diagnostic-sync-records")) }
    private val destination by lazy { SafDiagnosticDestination(context) }
    private val lock = Mutex()
    private val started = AtomicBoolean(false)
    private val ready = AtomicBoolean(false)
    private val settingsToken = AtomicReference<String?>()
    private val allowSettingsClear = AtomicBoolean(false)
    @Volatile private var settingsReady = false
    @Volatile private var settingsPersistenceFailed = false
    @Volatile private var interruptedConsent = false
    @Volatile private var resumeGrantKnown = false
    private val enabled = AtomicBoolean(false)
    private val choosing = AtomicBoolean(false)
    private val selectionValid = AtomicBoolean(false)
    private val controlBusy = AtomicBoolean(false)
    private val mutationEpoch = AtomicLong(0L)
    private val pickerChecking = AtomicBoolean(false)
    private val settingsValidating = AtomicBoolean(false)
    private val advisory = AdvisoryProviderLane(scope)
    private enum class WritableObservation { AVAILABLE, UNAVAILABLE, CONTENDED }

    private suspend fun observeWritable(uri: Uri): WritableObservation {
        // Neither lease queues. An admitted operation owns the token through its actual completion.
        val token = optionalIo.tryAcquire() ?: return WritableObservation.CONTENDED
        val result = advisory.readAdmitted(1_000L, token::close) { destination.writable(uri) }
        return when (result) {
            null -> { token.close(); WritableObservation.CONTENDED }
            true -> WritableObservation.AVAILABLE
            false -> WritableObservation.UNAVAILABLE
        }
    }

    private suspend fun validateWritable(uri: Uri): Boolean = observeWritable(uri) == WritableObservation.AVAILABLE
    @Volatile private var stored = SyncStored()
    @Volatile private var watcher: Job? = null
    @Volatile private var worker: Job? = null
    private val activeSignal = AtomicReference<CancellationSignal?>()
    @Volatile private var cancellationTask: Job? = null
    private val cancellationLock = Any()
    private fun cancelWorker() {
        worker?.cancel()
        // A remote provider cancellation callback itself may block. Never call it on UI,
        // and at most one cancellation task exists for the single in-flight worker.
        synchronized(cancellationLock) {
            activeSignal.getAndSet(null)?.let { signal -> cancellationTask = scope.launch { runCatching { signal.cancel() } } }
        }
    }
    private suspend fun quiescent(): Boolean {
        watcher?.cancel()
        cancelWorker()
        return withTimeoutOrNull(1_000L) {
            watcher?.join()
            worker?.join()
            cancellationTask?.join()
            !advisory.busy
        } == true
    }
    @Volatile private var networkOkay = false
    @Volatile private var stableSince = 0L
    @Volatile private var nextBatchAt = 0L
    @Volatile private var revokeIncomplete = false
    @Volatile private var pickerAvailable = false
    @Volatile private var disabling = false
    @Volatile private var forcedPaused = false
    @Volatile private var selectionGuard: Job? = null
    private val _ui = MutableStateFlow(DiagnosticSyncUi())
    val ui: StateFlow<DiagnosticSyncUi> = _ui.asStateFlow()

    fun start() {
        if (!started.compareAndSet(false, true) || BuildConfig.FAKE_SIGNALS) return
        scope.launch {
            val loaded = try { store.load() } catch (_: Exception) { null }
            stored = loaded ?: SyncStored(paused = true)
            if (loaded == null) settingsPersistenceFailed = true
            val now = SystemClock.elapsedRealtime()
            nextBatchAt = nextDiagnosticBatchAt(now, stored.lastBatchStartedAtMs)
            val snapshot = stored
            val observedEpoch = mutationEpoch.get()
            if (snapshot.acquisitionPending) { forcedPaused = true; revokeIncomplete = true }
            interruptedConsent = snapshot.consentMutation != null
            resumeGrantKnown = false
            // Local readiness never depends on remote provider resolution.
            forcedPaused = forcedPaused || snapshot.paused || snapshot.enabled || interruptedConsent
            ready.set(true)
            publish()
            refreshPicker()
            val uri = snapshot.destination?.let(Uri::parse)
            val locallyEligible = snapshot.enabled && !snapshot.paused && !interruptedConsent &&
                uri != null && snapshot.ownedModes == DIAGNOSTIC_GRANT_MODES &&
                snapshot.destinationGeneration != null && !snapshot.acquisitionPending &&
                snapshot.pending?.attempted != true
            if (!locallyEligible || uri == null || controlBusy.get()) return@launch
            fun startupCurrent() = canApplyDiagnosticAdvisory(stored == snapshot, observedEpoch, mutationEpoch.get(),
                controlBusy.get(), settingsPersistenceFailed)
            var observed = observeWritable(uri)
            while (observed == WritableObservation.CONTENDED && startupCurrent()) {
                // No provider attempt was admitted. Reevaluate on an existing coarse sample,
                // never enqueue a provider request or retry an actual failed query.
                resources.memorySampleAtMs.drop(1).first {
                    (!optionalIo.busy && !advisory.busy) || !startupCurrent()
                }
                if (!startupCurrent()) return@launch
                observed = observeWritable(uri)
            }
            val startup = restoreDiagnosticSession(snapshot.enabled, snapshot.paused,
                observed == WritableObservation.AVAILABLE,
                snapshot.pending?.attempted == true, snapshot.consentMutation != null)
            // The snapshot is stale after any explicit mutation, including a failed durable admission.
            if (!canApplyDiagnosticAdvisory(stored == snapshot, observedEpoch, mutationEpoch.get(),
                    controlBusy.get(), settingsPersistenceFailed)) return@launch
            if (startup.autoStart && !advisory.busy) {
                forcedPaused = false
                enabled.set(true)
                if (!canApplyDiagnosticAdvisory(stored == snapshot, observedEpoch, mutationEpoch.get(),
                        controlBusy.get(), settingsPersistenceFailed)) {
                    enabled.set(false)
                    forcedPaused = true
                    publish()
                    return@launch
                }
                startCapture()
                startWatching()
            } else forcedPaused = true
            publish()
        }
    }

    fun canConfigure(): Boolean = ready.get() && settingsReady && settingsToken.get() != null &&
        !BuildConfig.FAKE_SIGNALS && !controlBusy.get() && realParked()

    /** Opening settings is read-only; normal process restart never requires re-arming. */
    fun enterSettings() {
        if (!ready.get() || BuildConfig.FAKE_SIGNALS || !realParked()) return
        val token = UUID.randomUUID().toString().replace("-", "")
        if (!settingsToken.compareAndSet(null, token)) return
        settingsReady = true
        settingsPersistenceFailed = false
        resumeGrantKnown = false
        allowSettingsClear.set(false)
        interruptedConsent = stored.consentMutation != null
        publish()
        if (interruptedConsent && settingsValidating.compareAndSet(false, true)) scope.launch {
            try {
                val value = stored
                val uri = value.destination?.let(Uri::parse)
                // Known owned grant and documented provider create flag; recheck on tap.
                val available = value.enabled && !value.acquisitionPending &&
                    value.ownedModes == DIAGNOSTIC_GRANT_MODES && value.destinationGeneration != null &&
                    uri != null && realParked() && validateWritable(uri)
                if (settingsToken.get() == token && stored == value && realParked()) {
                    resumeGrantKnown = available
                    publish()
                }
            } finally { settingsValidating.set(false) }
        }
    }

    /** Explicit mutation admission. No ownership/consent change until durable guard succeeds. */
    private suspend fun admitMutation(token: String): Boolean {
        if (settingsToken.get() != token || !realParked() || stock.blocked()) {
            settingsPersistenceFailed = true
            forcedPaused = true
            publish()
            return false
        }
        if (!update { value ->
                if (settingsToken.get() == token && realParked()) value.copy(consentMutation = token) else value
            } || stored.consentMutation != token) {
            settingsPersistenceFailed = true
            forcedPaused = true
            publish()
            return false
        }
        settingsPersistenceFailed = false
        return true
    }

    fun leaveSettings() {
        val token = settingsToken.getAndSet(null) ?: return
        settingsReady = false
        cancelSelection()
        val clear = allowSettingsClear.getAndSet(false)
        publish()
        scope.launch { finishSettings(token, clear) }
    }

    private suspend fun finishSettings(token: String, clear: Boolean) {
        if (!clear || settingsToken.get() != null || stored.consentMutation != token) return
        if (!quiescent()) return
        if (settingsToken.get() != null || stored.consentMutation != token ||
            stored.pending?.attempted == true || stored.acquisitionPending) return
        // Positive unchanged or completed settings action; old/late exits cannot clear a new guard.
        if (stored.enabled && !stored.paused) {
            val uri = stored.destination?.let(Uri::parse) ?: return
            if (stored.ownedModes != DIAGNOSTIC_GRANT_MODES || !realParked() || stock.blocked() ||
                !validateWritable(uri) || !realParked() || stock.blocked() ||
                stored.consentMutation != token || settingsToken.get() != null) { pause(); return }
        }
        if (update { value ->
                if (settingsToken.get() == null && value.consentMutation == token &&
                    (!value.enabled || (realParked() && !stock.blocked())))
                    value.copy(consentMutation = null) else value
            }) {
            if (stored.consentMutation == null) {
                interruptedConsent = false
                resumeGrantKnown = false
            }
            resumeUnchangedIfSafe()
            publish()
        }
    }

    private suspend fun resumeUnchangedIfSafe() {
        if (settingsToken.get() != null || stored.consentMutation != null ||
            !stored.enabled || stored.paused || stored.pending?.attempted == true || stored.acquisitionPending) return
        if (stored.destination == null || stored.ownedModes != DIAGNOSTIC_GRANT_MODES || advisory.busy) return
        if (settingsToken.get() != null || stored.consentMutation != null || !stored.enabled) return
        enabled.set(true)
        startCapture()
        startWatching()
        publish()
    }
    fun configurationAllowed(): Flow<Boolean> = channelFlow {
        var expiry: Job? = null
        try {
            merge(driving.driving.map { Unit }, gear.reverseChanges.map { Unit },
                camera.homeCovered.map { Unit }).conflate().collect {
                val parked = realParked()
                trySend(parked)
                if (!parked) {
                    expiry?.cancel()
                    expiry = null
                } else if (expiry?.isActive != true) {
                    expiry = launch {
                        while (realParked()) {
                            val at = driving.driving.value?.atMs ?: break
                            val remaining = USB_CAN_STALE_TIMEOUT_MS - (SystemClock.elapsedRealtime() - at)
                            if (remaining <= 0) break
                            delay(remaining)
                        }
                        trySend(false)
                    }
                }
            }
        } finally { expiry?.cancel() }
    }.buffer(Channel.CONFLATED).distinctUntilChanged()

    fun refreshPicker() {
        if (BuildConfig.FAKE_SIGNALS || !pickerChecking.compareAndSet(false, true)) return
        scope.launch {
            try {
                discoverPicker()
            } finally {
                pickerChecking.set(false)
                publish()
            }
        }
    }

    private fun discoverPicker() {
        pickerAvailable = try {
            android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE)
                .resolveActivity(context.packageManager) != null
        } catch (_: RuntimeException) { false }
    }

    fun beginSelection(): Boolean {
        if (!pickerAvailable || !canConfigure() || settingsValidating.get() || advisory.busy || !choosing.compareAndSet(false, true)) return false
        selectionValid.set(true)
        selectionGuard = scope.launch {
            val watch = launch {
                merge(driving.driving.map { Unit }, gear.reverseChanges.map { Unit },
                    camera.homeCovered.map { Unit }).conflate().collect {
                    if (!realParked()) { selectionValid.set(false); choosing.set(false) }
                }
            }
            try {
                while (selectionValid.get() && realParked()) {
                    val at = driving.driving.value?.atMs ?: break
                    val remaining = USB_CAN_STALE_TIMEOUT_MS - (SystemClock.elapsedRealtime() - at)
                    if (remaining <= 0) break
                    delay(remaining)
                }
                selectionValid.set(false)
                choosing.set(false)
            } finally { watch.cancel() }
        }
        return true
    }

    fun cancelSelection() {
        choosing.set(false)
        selectionValid.set(false)
        selectionGuard?.cancel()
    }

    fun acceptSelection(uri: Uri?, flags: Int) {
        val selectedWhileEligible = choosing.compareAndSet(true, false) && selectionValid.get()
        if (!selectedWhileEligible || uri == null || !canConfigure() ||
            !controlBusy.compareAndSet(false, true)) {
            cancelSelection()
            return
        }
        val mutation = settingsToken.get() ?: run { controlBusy.set(false); return }
        mutationEpoch.incrementAndGet()
        allowSettingsClear.set(false)
        // Invalidate old admission/capture before changing a destination.
        appLog.setDiagnosticCapture(null)
        enabled.set(false)
        cancelWorker()
        publish()
        scope.launch {
            var grantTransaction: PersistedGrantTransactions.Transaction? = null
            try {
                if (!admitMutation(mutation)) return@launch
                if (!quiescent()) { interruptedConsent = true; forcedPaused = true; return@launch }
                watcher = null
                fun grantEligible() = selectionValid.get() && settingsToken.get() == mutation &&
                    stored.consentMutation == mutation && !stock.blocked() && realParked()
                if (!grantEligible()) {
                    // No new grant; existing consent can be explicitly reselected.
                    pause()
                    return@launch
                }
                val transaction = grantTransactions.tryAcquire(GrantOwner.LOG_SYNC) ?: run { pause(); return@launch }
                grantTransaction = transaction
                fun grantTouch(target: Uri) = grantEligible() && transaction.canTouch(target.toString()) && grantEligible()
                val previous = stored.destination?.let(Uri::parse)
                if (!transaction.canTouch(uri.toString()) ||
                    (previous != null && !transaction.canTouch(previous.toString()))) {
                    pause()
                    return@launch
                }
                val previousModes = stored.ownedModes
                if (stored.acquisitionPending && previous != null && advisory.exclusive { destination.heldModes(previous) } != 0) {
                    // Interrupted acquisition: cannot prove ownership of a now-existing app-level
                    // grant. Do not borrow it or release another feature's grant.
                    revokeIncomplete = true
                    pause()
                    return@launch
                }
                val generation = UUID.randomUUID().toString().replace("-", "")
                if (!update { it.copy(enabled = false, paused = previous != null) }) return@launch
                val reuse = if (previous == uri && previousModes == DIAGNOSTIC_GRANT_MODES)
                    advisory.exclusive { destination.hasGrant(uri) } ?: run { pause(); return@launch }
                else false
                if (previous != null && !reuse) {
                    if (!grantEligible() || !(advisory.exclusive { destination.releaseOwned(previous, previousModes) { grantTouch(previous) } } == true)) {
                        revokeIncomplete = true
                        pause()
                        return@launch
                    }
                    if (!update { it.copy(destination = null, ownedModes = 0, destinationGeneration = null, acquisitionPending = false,
                            acceptedAt = null, pending = it.pending?.takeIf { pending -> pending.attempted }) }) return@launch
                }
                val modes: Int
                if (reuse) {
                    modes = previousModes
                } else {
                    // Durable disabled acquisition intent before the non-transactional OS grant.
                    // A restart in the gap never exports or assumes ownership.
                    if (advisory.exclusive { destination.heldModes(uri) } != 0 || !grantEligible() ||
                        !update { it.copy(enabled = false, destination = uri.toString(), ownedModes = 0,
                            destinationGeneration = generation, acquisitionPending = true, paused = true) }) {
                        pause()
                        return@launch
                    }
                    val result = advisory.exclusive { destination.persist(uri, flags) { grantTouch(uri) } }
                        ?: run { pause(); return@launch }
                    modes = result.ownedModes
                    when (result.status) {
                        PersistGrantStatus.ACQUIRED -> Unit
                        PersistGrantStatus.UNAVAILABLE -> {
                            // No acquired mode proved; never release an existing app grant.
                            update { it.copy(destination = null, ownedModes = 0,
                                destinationGeneration = null, acquisitionPending = false) }
                            pause()
                            return@launch
                        }
                        PersistGrantStatus.OWNED_PARTIAL -> {
                            revokeIncomplete = true
                            update { it.copy(enabled = false, destination = uri.toString(), ownedModes = modes,
                                destinationGeneration = generation, acquisitionPending = false, paused = true) }
                            pause()
                            return@launch
                        }
                    }
                    // Persist our exact URI/modes immediately, still disabled until read-only validation.
                    if (!update { it.copy(enabled = false, destination = uri.toString(), ownedModes = modes,
                            destinationGeneration = generation, acquisitionPending = false, paused = true) }) {
                        revokeIncomplete = !grantEligible() || !(advisory.exclusive { destination.releaseOwned(uri, modes) { grantTouch(uri) } } == true)
                        return@launch
                    }
                }
                if (!grantEligible() || !validateWritable(uri) || !grantEligible()) {
                    // Keep our explicitly granted but paused destination available for OFF/revoke.
                    pause()
                    return@launch
                }
                // A same-folder reselect never automatically resends an ambiguous write.
                val retired = retireDiagnosticPending(stored.cursor, stored.pending?.plan, stored.pending?.attempted == true)
                if (!retired.clearPending) { pause(); return@launch }
                if (!grantEligible()) { pause(); return@launch }
                // Generation changes start a new consent boundary. No attempted package is replayed.
                if (!update { it.copy(enabled = true, destination = uri.toString(), ownedModes = modes,
                        destinationGeneration = generation, acquisitionPending = false, paused = false,
                        cursor = null, identities = emptyList(), pending = null,
                        gaps = incrementGap(it.gaps, retired.droppedGap), acceptedAt = null) }) {
                    if (!reuse) revokeIncomplete = !grantEligible() || !(advisory.exclusive { destination.releaseOwned(uri, modes) { grantTouch(uri) } } == true)
                    return@launch
                }
                // A local fsync may have crossed the park freshness deadline.
                if (!grantEligible() || !(advisory.exclusive { destination.hasGrant(uri) } == true) || !grantEligible()) { pause(); return@launch }
                forcedPaused = false
                revokeIncomplete = false
                interruptedConsent = false
                resumeGrantKnown = false
                allowSettingsClear.set(true)
                // Guard is still durable; no writer until positively completed settings exit.
            } finally {
                grantTransaction?.close()
                cancelSelection()
                controlBusy.set(false)
                publish()
                if (settingsToken.get() == null) finishSettings(mutation, allowSettingsClear.getAndSet(false))
            }
        }
    }

    /** An explicit fresh parked recovery of the same owned destination; never opens a picker. */
    fun resumeInterruptedConsent() {
        if (!interruptedConsent || !resumeGrantKnown || settingsValidating.get() || advisory.busy || !canConfigure() ||
            !controlBusy.compareAndSet(false, true)) return
        val mutation = settingsToken.get() ?: run { controlBusy.set(false); return }
        mutationEpoch.incrementAndGet()
        allowSettingsClear.set(false)
        appLog.setDiagnosticCapture(null)
        enabled.set(false)
        cancelWorker()
        watcher?.cancel()
        publish()
        scope.launch {
            try {
                if (!admitMutation(mutation)) return@launch
                if (!quiescent()) { interruptedConsent = true; forcedPaused = true; return@launch }
                val previous = stored
                val uri = previous.destination?.let(Uri::parse)
                val generation = previous.destinationGeneration
                fun stillEligible() = settingsToken.get() == mutation && stored.consentMutation == mutation &&
                    stored.destination == previous.destination && stored.destinationGeneration == generation &&
                    stored.ownedModes == DIAGNOSTIC_GRANT_MODES && stored.enabled && !stored.acquisitionPending &&
                    !stock.blocked() && realParked()
                if (uri == null || generation == null || !stillEligible() || !validateWritable(uri) ||
                    !stillEligible()) {
                    resumeGrantKnown = false
                    pause()
                    return@launch
                }
                val retired = retireDiagnosticPending(previous.cursor, previous.pending?.plan, previous.pending?.attempted == true)
                if (!retired.clearPending || !stillEligible()) { pause(); return@launch }
                // Same consent boundary. Retire a possibly written package as a gap, never resend it.
                if (!update { value ->
                    if (value != previous || !stillEligible()) value
                    else value.copy(enabled = true, paused = false, cursor = retired.cursor, pending = null,
                        gaps = incrementGap(value.gaps, retired.droppedGap), acceptedAt = null)
                } || stored.paused || !stillEligible()) { pause(); return@launch }
                forcedPaused = false
                revokeIncomplete = false
                allowSettingsClear.set(true)
                // Guard stays durable until the positively completed settings exit.
            } finally {
                controlBusy.set(false)
                publish()
                if (settingsToken.get() == null) finishSettings(mutation, allowSettingsClear.getAndSet(false))
            }
        }
    }

    fun disableAndRevoke() {
        if (!canConfigure() || !controlBusy.compareAndSet(false, true)) return
        val mutation = settingsToken.get() ?: run { controlBusy.set(false); return }
        mutationEpoch.incrementAndGet()
        allowSettingsClear.set(false)
        cancelSelection()
        disabling = true
        appLog.setDiagnosticCapture(null)
        forcedPaused = false
        enabled.set(false)
        cancelWorker()
        watcher?.cancel()
        publish()
        scope.launch {
            var grantTransaction: PersistedGrantTransactions.Transaction? = null
            try {
                if (!admitMutation(mutation)) return@launch
                fun stillEligible() = settingsToken.get() == mutation && stored.consentMutation == mutation &&
                    !stock.blocked() && realParked()
                if (!stillEligible()) {
                    forcedPaused = true
                    interruptedConsent = true
                    resumeGrantKnown = false
                    return@launch
                }
                val uri = stored.destination?.let(Uri::parse)
                val modes = stored.ownedModes
                val ambiguousGrant = stored.acquisitionPending
                val saved = update { value ->
                    val retired = retireDiagnosticPending(value.cursor, value.pending?.plan, value.pending?.attempted == true)
                    value.copy(enabled = false, paused = true, destinationGeneration = null,
                        cursor = retired.cursor, pending = if (retired.clearPending) null else value.pending,
                        gaps = incrementGap(value.gaps, retired.droppedGap), acceptedAt = null)
                }
                val stopped = quiescent()
                revokeIncomplete = uri != null && when {
                    !saved || !stopped || !stillEligible() -> true
                    else -> {
                        // An explicit OFF is already durable; contention/ambiguous ownership only
                        // prevents cleanup, never resumes export or queues a revoke.
                        val transaction = grantTransactions.tryAcquire(GrantOwner.LOG_SYNC)
                        grantTransaction = transaction
                        if (transaction == null || !transaction.canTouch(uri.toString()) || !stillEligible()) true
                        else if (ambiguousGrant) advisory.exclusive { destination.heldModes(uri) } != 0
                        else advisory.exclusive {
                            destination.releaseOwned(uri, modes) {
                                stillEligible() && transaction.canTouch(uri.toString()) && stillEligible()
                            }
                        } != true
                    }
                }
                if (saved && stopped && !revokeIncomplete) {
                    val cleared = update { it.copy(paused = false, destination = null, ownedModes = 0,
                        destinationGeneration = null, acquisitionPending = false) }
                    allowSettingsClear.set(cleared && stored.pending == null)
                    if (cleared) { interruptedConsent = false; resumeGrantKnown = false }
                }
                if (!saved || !stopped) revokeIncomplete = true
                if (revokeIncomplete) { forcedPaused = true; interruptedConsent = true; resumeGrantKnown = false }
            } finally {
                grantTransaction?.close()
                disabling = false
                controlBusy.set(false)
                publish()
                if (settingsToken.get() == null) finishSettings(mutation, allowSettingsClear.getAndSet(false))
            }
        }
    }

    private fun incrementGap(gaps: Int, drop: Boolean): Int = if (drop && gaps < Int.MAX_VALUE) gaps + 1 else gaps

    private fun publish() {
        val s = stored
        _ui.value = DiagnosticSyncUi(enabled = !disabling && s.enabled,
            paused = disabling || s.paused || forcedPaused || interruptedConsent || s.consentMutation != null || settingsPersistenceFailed, pending = if (s.pending == null) 0 else 1,
            acceptedAt = s.acceptedAt, busy = controlBusy.get(), hasDestination = s.destination != null,
            gaps = s.gaps, revokeIncomplete = revokeIncomplete, pickerAvailable = pickerAvailable,
            settingsReady = settingsReady, mutationUnconfirmed = settingsPersistenceFailed ||
                (s.consentMutation != null && (!settingsReady || interruptedConsent)), ambiguousPackage = s.pending?.attempted == true,
            resumeAvailable = interruptedConsent && resumeGrantKnown && s.enabled && !s.acquisitionPending,
            resumeAwaitingExit = interruptedConsent && allowSettingsClear.get(), localReady = ready.get())
    }

    private suspend fun update(change: (SyncStored) -> SyncStored): Boolean = lock.withLock {
        val next = change(stored)
        if (!store.save(next)) {
            appLog.setDiagnosticCapture(null)
            enabled.set(false)
            forcedPaused = true
            watcher?.cancel()
            publish()
            return@withLock false
        }
        stored = next
        publish()
        true
    }

    private suspend fun pause() {
        appLog.setDiagnosticCapture(null)
        forcedPaused = true
        enabled.set(false)
        cancelWorker()
        watcher?.cancel()
        withContext(NonCancellable) { update { it.copy(paused = true, acceptedAt = null) } }
        publish()
    }

    private fun realParked(): Boolean = !BuildConfig.FAKE_SIGNALS && !gear.reversing &&
        !camera.fullScreen360Open && !camera.homeCovered.value && camera.requestedSideOverlay == SideCamOverlay.NONE &&
        driving.driving.value.drivingState(SystemClock.elapsedRealtime(), gear.reversing) == DrivingState.PARKED

    private fun resourcesOkay(now: Long): Boolean {
        val thermal = detection.optionalThermal.changes.value
        return resources.pressure.value == ThermalTier.NORMAL && thermal.normalAt(now) &&
            detection.thermalTier.value == ThermalTier.NORMAL &&
            resources.lastMemorySampleAtMs > 0 && now - resources.lastMemorySampleAtMs in 0..45_000 &&
            thermal.corroborateForExport(
                try { context.getSystemService(PowerManager::class.java)?.currentThermalStatus }
                catch (_: RuntimeException) { null }
            ) { stableSince = 0 }
    }

    private fun nonthermalEligible(now: Long): Boolean = enabled.get() && !controlBusy.get() && !forcedPaused &&
        !settingsPersistenceFailed && stored.consentMutation == null && realParked() && networkOkay &&
        resources.pressure.value == ThermalTier.NORMAL && resources.lastMemorySampleAtMs > 0 &&
        now - resources.lastMemorySampleAtMs in 0..45_000 && !stock.blocked()

    private fun thermalWanted(now: Long): Boolean {
        if (!nonthermalEligible(now) || (worker?.isCompleted != false && now < nextBatchAt) ||
            (worker?.isCompleted != false && advisory.busy)) return false
        val state = stored
        val tree = state.destination?.let(Uri::parse) ?: return false
        return com.magicpro97.za002launcher.thermal.ThermalDemandEligibility(
            consent = enabled.get() && !controlBusy.get() && !forcedPaused && !settingsPersistenceFailed &&
                state.consentMutation == null && state.destinationGeneration != null && !state.acquisitionPending,
            parked = realParked(),
            freshMemory = resources.pressure.value == ThermalTier.NORMAL && resources.lastMemorySampleAtMs > 0 &&
                now - resources.lastMemorySampleAtMs in 0..45_000,
            network = networkOkay && networkNow(),
            ownedGrant = state.ownedModes == DIAGNOSTIC_GRANT_MODES && destination.hasGrant(tree),
            disk = try { StatFs(context.filesDir.absolutePath).availableBytes >= 16L * 1024 * 1024 }
                catch (_: RuntimeException) { false },
            essentialClear = !stock.blocked(), due = now >= nextBatchAt,
            activeWork = worker?.isCompleted == false,
        ).wanted
    }

    private fun fastEligible(now: Long): Boolean = nonthermalEligible(now) &&
        detection.optionalThermal.normalAt(now) && detection.thermalTier.value == ThermalTier.NORMAL

    /**
     * Satellite is public on API35 OR Android 14/U extension 12. The direct extension
     * check is recognized by Android lint; do not infer support from API34 alone.
     */
    private fun satelliteCompeting(caps: NetworkCapabilities): Boolean = try {
        when {
            Build.VERSION.SDK_INT >= 35 ->
                satelliteBlocksDiagnosticWifi(true, caps.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE))
            Build.VERSION.SDK_INT >= 34 &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 12 ->
                satelliteBlocksDiagnosticWifi(true, caps.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE))
            else -> satelliteBlocksDiagnosticWifi(false, null)
        }
    } catch (_: RuntimeException) { satelliteBlocksDiagnosticWifi(null, null) }
    catch (_: LinkageError) { satelliteBlocksDiagnosticWifi(null, null) }

    /** Public capability evidence only. VPN underlying routes are intentionally not inferred. */
    private fun wifiEligible(caps: NetworkCapabilities): Boolean = try { DiagnosticWifiEvidence(
        internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
        validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        notVpn = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN),
        wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        competingTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN) ||
            (Build.VERSION.SDK_INT >= 31 && caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)) ||
            (Build.VERSION.SDK_INT >= 34 && caps.hasTransport(NetworkCapabilities.TRANSPORT_THREAD)) ||
            satelliteCompeting(caps),
    ).permitted } catch (_: RuntimeException) { false }
    catch (_: LinkageError) { false }

    private fun networkNow(): Boolean = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val active = cm?.activeNetwork
        val cap = active?.let { cm?.getNetworkCapabilities(it) }
        // Reject a default-network change between capability read and decision.
        cap != null && wifiEligible(cap) && cm?.activeNetwork == active
    } catch (_: SecurityException) { false }
    catch (_: RuntimeException) { false }

    private fun networkEvents(): Flow<Unit> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networkOkay = false; stableSince = 0; cancelWorker(); trySend(Unit)
            }
            override fun onLost(network: Network) {
                networkOkay = false; stableSince = 0; cancelWorker(); trySend(Unit)
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!wifiEligible(caps)) {
                    networkOkay = false; stableSince = 0; cancelWorker()
                }
                trySend(Unit)
            }
        }
        val registered = try {
            if (cm == null) false else { cm.registerDefaultNetworkCallback(callback); true }
        } catch (_: SecurityException) { false }
        catch (_: RuntimeException) { false }
        if (!registered) { networkOkay = false; close(); return@callbackFlow }
        trySend(Unit)
        awaitClose {
            networkOkay = false
            try { cm?.unregisterNetworkCallback(callback) } catch (_: RuntimeException) {}
        }
    }.buffer(Channel.CONFLATED).onEach { networkOkay = networkNow() }

    private fun startCapture() {
        val generation = stored.destinationGeneration ?: return
        if (!stored.enabled || stored.paused || stored.acquisitionPending || stored.consentMutation != null ||
            controlBusy.get() || forcedPaused || settingsPersistenceFailed) return
        appLog.setDiagnosticCapture(DiagnosticCapture(generation,
            DiagnosticProvenance(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, BuildConfig.SOURCE_REVISION)))
    }

    private fun startWatching() {
        if (watcher?.isCompleted == false || !enabled.get() || stored.consentMutation != null ||
            controlBusy.get() || forcedPaused || settingsPersistenceFailed) return
        stableSince = 0
        networkOkay = false
        watcher = scope.launch {
            val thermalDemand = processThermal.open(com.magicpro97.za002launcher.thermal.ThermalDemand.LOG)
            var stableEpoch: Any? = null
            try {
                // CAN samples can be high-rate. Only park transitions and the existing 30 s
                // successful resource sample event reach admission; no new periodic wake-up.
                merge(driving.driving.map { realParked() }.distinctUntilChanged().map { Unit },
                    gear.reverseChanges.map { Unit }, resources.pressure.map { Unit },
                    resources.memorySampleAtMs.map { Unit }, detection.thermalTier.map { Unit },
                    detection.optionalThermal.changes.map { it.normalEpoch }.distinctUntilChanged().map { Unit },
                    camera.homeCovered.map { Unit }, networkEvents()).conflate().collect {
                    val now = SystemClock.elapsedRealtime()
                    val wanted = thermalWanted(now)
                    thermalDemand.set(wanted)
                    if (!wanted || !fastEligible(now)) {
                        stableSince = 0
                        stableEpoch = null
                        cancelWorker()
                    } else {
                        val thermal = detection.optionalThermal.changes.value
                        val epoch = thermal.normalEpoch ?: return@collect
                        if (stableEpoch !== epoch) {
                            stableEpoch = epoch
                            stableSince = now
                            cancelWorker()
                        }
                        if (stableSince == 0L) stableSince = now
                        val admission = thermal.admit(stableSince, now, STABLE_MS)
                        if (admission != null && now >= nextBatchAt &&
                            worker?.isCompleted != false && cancellationTask?.isCompleted != false && !advisory.busy && enabled.get()) {
                            worker = scope.launch { sharedBatch(admission) }
                        }
                    }
                }
            } finally { thermalDemand.close() }
        }
    }

    private suspend fun sharedBatch(admitted: OptionalThermalEvidence.Admission) {
        val lease = optionalIo.tryAcquire() ?: return
        try { batch(admitted) } finally {
            // A cancellation callback may still be in provider IPC after the batch returns.
            val cancellation = synchronized(cancellationLock) { cancellationTask }
            try { withContext(NonCancellable) { cancellation?.join() } } finally { lease.close() }
        }
    }

    private suspend fun batch(admitted: OptionalThermalEvidence.Admission) {
        val tree = stored.destination?.let(Uri::parse) ?: return
        val generation = stored.destinationGeneration ?: return
        fun stillQualified(now: Long) = admitted.permits(detection.optionalThermal.changes.value, stableSince, now)
        if (!stillQualified(SystemClock.elapsedRealtime())) return
        val job = currentCoroutineContext()[Job] ?: return
        if (!advisory.tryAcquire()) return
        val signal = CancellationSignal()
        if (!activeSignal.compareAndSet(null, signal)) { advisory.release(); return }
        val deadline = scope.launch { delay(DEADLINE_MS); if (job.isActive) cancelWorker() }
        fun allowed(): Boolean {
            val now = SystemClock.elapsedRealtime()
            // Veto cheap conditions before any IO/Binder rechecks, then recheck actual
            // network/thermal/grant and park again immediately at every provider boundary.
            if (!job.isActive || !fastEligible(now) || !stillQualified(now) || stored.destinationGeneration != generation ||
                stored.destination != tree.toString() || stored.ownedModes != DIAGNOSTIC_GRANT_MODES) return false
            val resourceNormal = resourcesOkay(now)
            val network = networkNow()
            val disk = try { StatFs(context.filesDir.absolutePath).availableBytes >= 16L * 1024 * 1024 }
                catch (_: RuntimeException) { false }
            val grant = destination.hasGrant(tree)
            val essentialClear = !stock.blocked()
            val current = stored
            return LogSyncEligibility(
                optedIn = job.isActive && enabled.get(),
                realFreshPark = realParked(),
                stableNormalResources = resourceNormal && fastEligible(SystemClock.elapsedRealtime()) &&
                    stillQualified(SystemClock.elapsedRealtime()),
                validatedUnmetered = network && networkOkay,
                diskAvailable = disk,
                currentOwnedGrant = grant && current.ownedModes == DIAGNOSTIC_GRANT_MODES,
                sameDestinationGeneration = current.destinationGeneration == generation &&
                    current.destination == tree.toString() && !current.acquisitionPending,
                essentialWorkClear = essentialClear,
            ).permitted
        }
        // One freshness deadline while a batch is active; newer CAN frames extend it.
        val expiry = scope.launch {
            while (job.isActive) {
                val at = driving.driving.value?.atMs ?: break
                val now = SystemClock.elapsedRealtime()
                val thermal = detection.optionalThermal.changes.value
                if (!admitted.permits(thermal, stableSince, now)) break
                val remaining = minOf(USB_CAN_STALE_TIMEOUT_MS - (now - at),
                    thermal.remainingAt(now))
                if (remaining <= 0) break
                delay(remaining)
            }
            val thermal = detection.optionalThermal.changes.value
            if (job.isActive && (!realParked() || !admitted.permits(thermal, stableSince, SystemClock.elapsedRealtime()))) cancelWorker()
        }
        var pendingId: String? = null
        try {
            withTimeout(DEADLINE_MS) {
                if (!allowed()) return@withTimeout
                val admittedAt = SystemClock.elapsedRealtime()
                if (!update { value -> if (value.destinationGeneration == generation && enabled.get())
                    value.copy(lastBatchStartedAtMs = admittedAt) else value }) return@withTimeout
                nextBatchAt = admittedDiagnosticBatchNextAt(admittedAt, stored.lastBatchStartedAtMs,
                    stored.destinationGeneration == generation) ?: return@withTimeout
                if (!allowed()) return@withTimeout
                if (!destination.writable(tree, signal)) { pause(); return@withTimeout }
                val before = stored
                val planned = source.plan(before, appLog.currentDiagnosticFileName, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, BuildConfig.SOURCE_REVISION)
                ensureActive()
                if (!allowed() || !lock.withLock {
                    if (stored != before || !enabled.get()) false
                    else if (!store.save(planned)) {
                        appLog.setDiagnosticCapture(null)
                        enabled.set(false)
                        forcedPaused = true
                        watcher?.cancel()
                        publish()
                        false
                    } else { stored = planned; publish(); true }
                }) return@withTimeout
                val pending = stored.pending ?: return@withTimeout
                if (pending.destinationGeneration != generation) { pause(); return@withTimeout }
                val chunk = pending.plan.chunk ?: return@withTimeout
                pendingId = chunk.id
                val outcome = exportDiagnosticChunk(chunk, pending.attempted, ::allowed,
                    persistAttempted = {
                        update { value ->
                            val candidate = value.pending
                            if (candidate != null && candidate.plan.chunk?.id == chunk.id && candidate.destinationGeneration == generation &&
                                value.destinationGeneration == generation && enabled.get())
                                value.copy(pending = candidate.copy(attempted = true)) else value
                        } &&
                            stored.pending?.attempted == true && stored.pending?.destinationGeneration == generation &&
                            stored.destinationGeneration == generation && stored.pending?.plan?.chunk?.id == chunk.id
                    },
                    writeNew = { candidate, guard -> destination.writeNew(tree, candidate, pending.versionCode, pending.versionName, pending.sourceRevision, signal, guard) })
                if (outcome == TransferOutcome.PROVIDER_ACCEPTED && allowed()) {
                    val receipt = DiagnosticReceipt(chunk.id, chunk.payloadSha256)
                    update { value ->
                        val committed = value.cursor ?: return@update value
                        val next = acknowledgeDestinationPlan(committed, pending.plan, receipt,
                            pending.destinationGeneration, value.destinationGeneration) ?: return@update value
                        if (value.pending?.plan?.chunk?.id != chunk.id || value.pending?.destinationGeneration != generation || !enabled.get() || value.consentMutation != null) value
                        else value.copy(cursor = next, pending = null, acceptedAt = System.currentTimeMillis())
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // No raw exception/log payload or automatic retry of a failed provider attempt.
        } finally {
            expiry.cancel()
            deadline.cancel()
            synchronized(cancellationLock) { activeSignal.compareAndSet(signal, null) }
            advisory.release()
            if (pendingId != null && stored.destinationGeneration == generation &&
                stored.pending?.destinationGeneration == generation && stored.pending?.attempted == true && stored.pending?.plan?.chunk?.id == pendingId) {
                withContext(NonCancellable) {
                    appLog.setDiagnosticCapture(null)
                    enabled.set(false)
                    forcedPaused = true
                    watcher?.cancel()
                    update { value ->
                        val unresolved = value.pending
                        if (value.enabled && value.destinationGeneration == generation && unresolved != null && unresolved.attempted &&
                            unresolved.destinationGeneration == generation && unresolved.plan.chunk?.id == pendingId)
                            value.copy(paused = true, acceptedAt = null) else value
                    }
                    publish()
                }
            }
        }
    }
}
