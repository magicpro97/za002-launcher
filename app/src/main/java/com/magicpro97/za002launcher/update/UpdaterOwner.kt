package com.magicpro97.za002launcher.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.CancellationSignal
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.DocumentsContract
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.resource.OptionalIoLease
import com.magicpro97.za002launcher.resource.PersistedGrantTransactions
import com.magicpro97.za002launcher.resource.GrantOwner
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.logsync.toDiagnosticMarker
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.domain.drivingState
import com.magicpro97.za002launcher.domain.update.*
import com.magicpro97.za002launcher.thermal.ThermalTier
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.Channel
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

internal enum class UpdaterStatus { UNAVAILABLE, LOCAL_DISABLED_UNKNOWN, INSTALLED_IDENTITY_UNVERIFIED, OFF, WAITING, CHECKING, VERIFYING, READY, PAUSED }

internal data class UpdaterUi(val status: UpdaterStatus = UpdaterStatus.UNAVAILABLE,
    val canChoose: Boolean = false, val enabled: Boolean = false, val percent: Int? = null,
    val recoverable: Boolean = false, val installerAvailable: Boolean = false,
    val homeState: UpdateHomeState = UpdateHomeState.HIDDEN,
    val candidateVersion: String? = null, val candidateCode: Long? = null, val candidateBytes: Long? = null,
    val lastSourceCapability: UpdateSourceCapability = UpdateSourceCapability.NOT_CHECKED)

/** Projection only: listing consent is not a trusted automatic-update ON state. */
internal fun updaterPausedUi(consent: UpdateConsent, trustConfigured: Boolean,
    recoverable: Boolean = consent.guard || consent.source != null || consent.handoffPending,
    source: UpdateSourceCapability = UpdateSourceCapability.NOT_CHECKED): UpdaterUi =
    UpdaterUi(UpdaterStatus.PAUSED, enabled = trustConfigured && consent.enabled,
        recoverable = recoverable, lastSourceCapability = source)

internal fun updaterSetupUi(consent: UpdateConsent, pickerAvailable: Boolean, trustConfigured: Boolean): UpdaterUi =
    when {
        consent.ledgerUnknown -> UpdaterUi(UpdaterStatus.LOCAL_DISABLED_UNKNOWN)
        consent.guard || consent.handoffPending || (consent.source != null && (!trustConfigured || !consent.usable)) ->
            updaterPausedUi(consent, trustConfigured)
        consent.usable -> UpdaterUi(UpdaterStatus.WAITING, enabled = true, recoverable = true)
        pickerAvailable -> UpdaterUi(UpdaterStatus.OFF, canChoose = true)
        else -> UpdaterUi(UpdaterStatus.UNAVAILABLE)
    }

/** One optional process owner. Capability discovery is separate from authenticated update work. */
@Singleton
internal class UpdaterOwner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scope: CoroutineScope,
    private val trust: UpdaterTrust,
    private val driving: DrivingLock,
    private val gear: GearSource,
    private val resources: ResourceManager,
    private val detect: DetectGate,
    private val camera: CameraPreviewBridge,
    private val stock: Stock360Handover,
    private val appLog: AppLog,
    private val optionalIo: OptionalIoLease,
    private val grantTransactions: PersistedGrantTransactions,
    private val processThermal: com.magicpro97.za002launcher.thermal.ProcessThermalMonitor,
) {
    private val base by lazy { File(context.filesDir, "app-updater") }
    private val store by lazy { UpdateConsentStore(base) }
    private val installer by lazy { StockUpdateInstaller(context) }
    private val stage by lazy { UpdateStage(File(base, "staging"), ::syncUpdaterDirectory) }
    private val localLock = Any()
    private val started = AtomicBoolean(false)
    private val mutating = AtomicBoolean(false)
    private val active = AtomicBoolean(false)
    private val selecting = AtomicBoolean(false)
    private val installing = AtomicBoolean(false)
    @Volatile private var readyCandidate: VerifiedUpdateManifest? = null
    @Volatile private var readyExpiry: Job? = null
    private val readyUiLock = Any()
    private var readyExpiryToken: Any? = null

    /** Only this tiny UI projection lock; never provider, fsync, Binder or delay under it. */
    private fun cancelReadyExpiry(hide: Boolean = false) {
        val prior = synchronized(readyUiLock) {
            readyExpiryToken = null
            if (hide) _ui.update { previous ->
                if (previous.status == UpdaterStatus.READY)
                    previous.copy(status = UpdaterStatus.PAUSED, percent = null, installerAvailable = false,
                        homeState = UpdateHomeState.HIDDEN)
                else previous.copy(homeState = UpdateHomeState.HIDDEN)
            }
            readyExpiry.also { readyExpiry = null }
        }
        prior?.cancel()
    }
    @Volatile private var bootCount: Int? = null
    @Volatile private var corruptState = false
    private val signal = AtomicReference<CancellationSignal?>()
    @Volatile private var consent = UpdateConsent()
    @Volatile private var watcher: Job? = null
    @Volatile private var worker: Job? = null
    @Volatile private var cancellationTask: Job? = null
    private val cancellationLock = Any()
    @Volatile private var selectionGuard: Job? = null
    @Volatile private var stableSince = 0L
    private val networkEvidence = UpdateNetworkEvidence {
        stableSince = 0
        cancelWorker()
    }
    private val networkOkay get() = networkEvidence.validated
    private val _ui = MutableStateFlow(UpdaterUi())
    val ui = _ui.asStateFlow()

    private fun trustedConsent(): Boolean = trust.configured && consent.publisherAuthorized(trust.fingerprint)

    private fun parked(): Boolean = !BuildConfig.FAKE_SIGNALS && !gear.reversing &&
        !camera.fullScreen360Open && !camera.homeCovered.value && camera.requestedSideOverlay == SideCamOverlay.NONE &&
        !stock.blocked() && driving.driving.value.drivingState(SystemClock.elapsedRealtime(), gear.reversing) == DrivingState.PARKED

    private val thermalDemandLock = Any()
    private val thermalDemand by lazy { processThermal.open(com.magicpro97.za002launcher.thermal.ThermalDemand.UPDATE) }
    private var watchThermalWanted = false
    private var recoveryThermalWanted = false
    // One logical UPDATE demand even when local installed-handoff readback overlaps the watch.
    private fun setThermalWanted(watch: Boolean, wanted: Boolean) = synchronized(thermalDemandLock) {
        if (watch) watchThermalWanted = wanted else recoveryThermalWanted = wanted
        thermalDemand.set(watchThermalWanted || recoveryThermalWanted)
    }

    private fun memoryOkay(now: Long) = resources.pressure.value == ThermalTier.NORMAL &&
        resources.memorySampleAtMs.value > 0 && now - resources.memorySampleAtMs.value in 0..45_000L

    private fun watchThermalEligible(now: Long): Boolean {
        if (!active.get() || mutating.get() || !consent.usable || (consent.handoffPending && worker?.isCompleted != false && !installing.get()) ||
            !parked() || !memoryOkay(now)) return false
        val current = consent
        val ready = trustedConsent() && current.readyProof != null
        if (worker?.isCompleted != false && !ready &&
            !updateCheckDue(current, now, System.currentTimeMillis(), bootCount)) return false
        val connected = networkEvidence.eligibleOnEvent(current.recovery == UpdateRecovery.PENDING) {
            currentUpdateInternet(context)
        }
        if (!connected) return false
        val tree = current.source?.let(Uri::parse) ?: return false
        val diskFloor = if (ready) 32L * 1024 * 1024 else UPDATE_APK_MAX_BYTES + 32L * 1024 * 1024
        return com.magicpro97.za002launcher.thermal.ThermalDemandEligibility(
            consent = active.get() && !mutating.get() && current.usable,
            parked = parked(), freshMemory = memoryOkay(now), network = networkOkay,
            ownedGrant = readGrant(tree),
            disk = try { StatFs(context.filesDir.path).availableBytes >= diskFloor } catch (_: RuntimeException) { false },
            essentialClear = !stock.blocked(), due = updateCheckDue(current, now, System.currentTimeMillis(), bootCount),
            activeWork = worker?.isCompleted == false || installing.get(), ready = ready,
        ).wanted
    }

    private fun recoveryThermalEligible(now: Long): Boolean =
        com.magicpro97.za002launcher.thermal.ThermalDemandEligibility(
            consent = trust.configured && consent.publisherBound(trust.fingerprint) && consent.handoffPending &&
                !mutating.get(), parked = parked(), freshMemory = memoryOkay(now),
            network = false, ownedGrant = false, disk = false, essentialClear = !stock.blocked(),
            due = true, localReadback = true,
        ).wanted

    private fun normalFast(now: Long): Boolean =
        resources.pressure.value == ThermalTier.NORMAL && detect.thermalTier.value == ThermalTier.NORMAL &&
            detect.optionalThermal.normalAt(now) &&
            resources.memorySampleAtMs.value > 0 && now - resources.memorySampleAtMs.value in 0..45_000L

    private fun normal(now: Long): Boolean {
        val thermal = detect.optionalThermal.changes.value
        return normalFast(now) && thermal.normalAt(now) && thermal.corroborateForExport(
            try { context.getSystemService(PowerManager::class.java)?.currentThermalStatus }
            catch (_: RuntimeException) { null }
        ) { stableSince = 0 } &&
            detect.optionalThermal.changes.value.normalEpoch === thermal.normalEpoch &&
            detect.optionalThermal.normalAt(SystemClock.elapsedRealtime())
    }

    private fun qualified(admission: OptionalThermalEvidence.Admission, now: Long): Boolean =
        admission.permits(detect.optionalThermal.changes.value, stableSince, now) && normalFast(now)

    private fun readGrant(uri: Uri): Boolean = try {
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    } catch (_: RuntimeException) { false }

    private fun canChooseProvider(): Boolean = try {
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).resolveActivity(context.packageManager) != null
    } catch (_: RuntimeException) { false }

    /** Only while the settings panel is visible; freshness expires even if CAN stops. */
    fun configurationAllowed(): Flow<Boolean> = channelFlow {
        var expiry: Job? = null
        try {
            merge(driving.driving.map { Unit }, gear.reverseChanges.map { Unit }, camera.homeCovered.map { Unit }).conflate().collect {
                val safe = parked()
                trySend(safe)
                if (!safe) { expiry?.cancel(); expiry = null }
                else if (expiry?.isActive != true) expiry = launch {
                    while (parked()) {
                        val at = driving.driving.value?.atMs ?: break
                        val remaining = 5_000 - (SystemClock.elapsedRealtime() - at)
                        if (remaining <= 0) break
                        delay(remaining)
                    }
                    trySend(false)
                }
            }
        } finally { expiry?.cancel() }
    }.buffer(Channel.CONFLATED).distinctUntilChanged()

    private fun recordCapability(source: UpdateSourceCapability): UpdateCapabilityObservation {
        val evidence = UpdateCapabilityObservation(Build.VERSION.SDK_INT, canChooseProvider(),
            installer.permissionAvailable(), installer.componentAvailable(), currentUpdateInternet(context), source)
        appLog.writeDiagnostic(evidence.toDiagnosticMarker(), evidence.marker())
        return evidence
    }

    fun start() {
        if (!started.compareAndSet(false, true) || BuildConfig.FAKE_SIGNALS) return
        scope.launch {
            val capability = recordCapability(UpdateSourceCapability.NOT_CHECKED)
            bootCount = updateBootCount(context)
            consent = try { store.load() } catch (_: Exception) {
                corruptState = true
                _ui.value = UpdaterUi(UpdaterStatus.PAUSED, recoverable = true); return@launch
            }
            if (consent.ledgerUnknown) {
                _ui.value = UpdaterUi(UpdaterStatus.LOCAL_DISABLED_UNKNOWN); return@launch
            }
            active.set(consent.usable && !consent.handoffPending)
            _ui.value = updaterSetupUi(consent, capability.pickerAvailable, trustedConsent())
            if (active.get()) watch() else if (consent.handoffPending) recoverKnownHandoff()
        }
    }

    fun beginSelection(): Boolean {
        if (BuildConfig.FAKE_SIGNALS || corruptState || consent.ledgerUnknown || !ui.value.canChoose || !parked() || mutating.get() ||
            active.get() || !selecting.compareAndSet(false, true)) return false
        selectionGuard = scope.launch {
            val events = launch {
                merge(driving.driving.map { Unit }, gear.reverseChanges.map { Unit }, camera.homeCovered.map { Unit })
                    .conflate().collect { if (!parked()) selecting.set(false) }
            }
            try {
                while (selecting.get() && parked()) {
                    val at = driving.driving.value?.atMs ?: break
                    val remaining = 5_000 - (SystemClock.elapsedRealtime() - at)
                    if (remaining <= 0) break
                    delay(remaining)
                }
                selecting.set(false)
            } finally { events.cancel() }
        }
        return true
    }

    fun cancelSelection() { selecting.set(false); selectionGuard?.cancel() }

    /** Explicit returned read-only grant. Prior/shared grants are not acquired as feature-owned. */
    fun acceptSelection(uri: Uri?, flags: Int) {
        if (!selecting.compareAndSet(true, false) || uri == null || !parked() ||
            uri.scheme != "content" || !DocumentsContract.isTreeUri(uri) ||
            flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0 ||
            flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0 || !mutating.compareAndSet(false, true)) return
        selectionGuard?.cancel()
        scope.launch {
            var grantTransaction: PersistedGrantTransactions.Transaction? = null
            try {
                // This draft refuses replacement of any existing source without explicit successful OFF.
                val prior = consent
                if (prior.source != null || !parked() || !saveGuard()) return@launch
                val transaction = grantTransactions.tryAcquire(GrantOwner.UPDATER) ?: return@launch
                grantTransaction = transaction
                if (!transaction.canTouch(uri.toString()) || !parked()) return@launch
                val alreadyHeld = context.contentResolver.persistedUriPermissions.any { it.uri == uri }
                // Separate updater read-only source; never borrow a previous/shared app grant.
                if (alreadyHeld || !parked()) return@launch
                // Persist acquisition intent before the OS grant; a restart while guarded never starts.
                if (!save(consent.copy(enabled = false, source = uri.toString(), ownedRead = false))) return@launch
                if (!transaction.canTouch(uri.toString()) || !parked()) return@launch
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (!readGrant(uri)) return@launch
                // Persist known ownership while still disabled even if park was lost after the OS call.
                if (!save(consent.copy(enabled = false, guard = true, ownedRead = true))) return@launch
                if (!parked() || !readGrant(uri) || !save(consent.copy(enabled = true, guard = false, authorizedPublisher = trust.fingerprint))) return@launch
                active.set(true)
                _ui.value = updaterSetupUi(consent, pickerAvailable = false, trustConfigured = trustedConsent())
                watch()
            } catch (_: RuntimeException) {
                active.set(false)
            } finally {
                grantTransaction?.close()
                mutating.set(false)
                if (!active.get()) _ui.value = updaterPausedUi(consent, trustedConsent())
            }
        }
    }

    fun disable() {
        if (!parked() || !mutating.compareAndSet(false, true)) return
        active.set(false)
        readyCandidate = null
        cancelReadyExpiry()
        recoveryDemandGate.cancelActive()
        cancelSelection()
        watchDemandGate.cancelActive()
        watcher?.cancel()
        cancelWorker()
        _ui.value = updaterPausedUi(consent, trustedConsent(), recoverable = true)
        scope.launch {
            var grantTransaction: PersistedGrantTransactions.Transaction? = null
            try {
                if (corruptState) {
                    // Explicit local disable only: unknown high-water/ownership cannot be reset to
                    // a usable ledger. Leave external grants and potentially handed-off bytes untouched.
                    if (parked() && save(UpdateConsent(ledgerUnknown = true))) {
                        corruptState = false
                        _ui.value = UpdaterUi(UpdaterStatus.LOCAL_DISABLED_UNKNOWN)
                    }
                    return@launch
                }
                if (!saveGuard() || !save(consent.copy(enabled = false))) return@launch
                // Do not remove bytes potentially open by an external installer. OFF already vetoes admission.
                if (consent.handoffPending) return@launch
                // Never revoke grants or remove open staging while an old provider operation is live.
                if (withTimeoutOrNull(1_000) { worker?.join(); cancellationTask?.join(); true } != true || !parked()) return@launch
                val uri = consent.source?.let(Uri::parse)
                if (uri != null) {
                    val transaction = grantTransactions.tryAcquire(GrantOwner.UPDATER) ?: return@launch
                    grantTransaction = transaction
                    if (!transaction.canTouch(uri.toString()) || !parked()) return@launch
                    val held = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }
                    // An interrupted acquisition cannot prove ownership of a surviving OS grant.
                    if (!consent.ownedRead && held != null) return@launch
                    when (updateReadReleaseDecision(consent.ownedRead, held?.isReadPermission == true,
                        held?.isWritePermission == true, true, parked())) {
                        ReadReleaseDecision.BLOCKED -> return@launch
                        ReadReleaseDecision.RELEASE -> {
                            if (!transaction.canTouch(uri.toString()) || !parked()) return@launch
                            context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            if (context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) return@launch
                        }
                        ReadReleaseDecision.PRESERVE, ReadReleaseDecision.ALREADY_ABSENT -> Unit
                    }
                }
                if (!stage.clear()) return@launch
                if (save(consent.copy(source = null, ownedRead = false, guard = false, readyProof = null, handoff = null, authorizedPublisher = null)))
                    _ui.value = UpdaterUi(UpdaterStatus.OFF, canChooseProvider(), false)
            } catch (_: RuntimeException) {
                // Ambiguous storage/permission remains disabled in RAM and guarded durably if established.
            } finally { grantTransaction?.close(); mutating.set(false) }
        }
    }

    private suspend fun saveGuard(): Boolean = synchronized(localLock) {
        val next = guardedUpdateMutation(consent, store::save) ?: return@synchronized false
        consent = next
        true
    }

    private suspend fun save(value: UpdateConsent): Boolean = synchronized(localLock) {
        if (!store.save(value)) false else { consent = value; true }
    }

    private fun cancelWorker() {
        worker?.cancel()
        synchronized(cancellationLock) {
            signal.getAndSet(null)?.let { pending -> cancellationTask = scope.launch { runCatching { pending.cancel() } } }
        }
    }

    private fun networkEvents(): Flow<Unit> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { networkEvidence.invalidate(); trySend(Unit) }
            override fun onLost(network: Network) { networkEvidence.invalidate(); trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!updateInternetEligible(caps::hasCapability)) { networkEvidence.invalidate() }
                trySend(Unit)
            }
        }
        val registered = try {
            if (manager == null) false else { manager.registerDefaultNetworkCallback(callback); true }
        } catch (_: RuntimeException) { false }
        if (!registered) { active.set(false); networkEvidence.clear(); _ui.value = updaterPausedUi(consent, trustedConsent()); close(); return@callbackFlow }
        trySend(Unit)
        awaitClose { networkEvidence.clear(); try { manager?.unregisterNetworkCallback(callback) } catch (_: RuntimeException) {} }
    }.conflate().onEach { networkEvidence.refresh { currentUpdateInternet(context) } }

    private val watchDemandGate = RecoveryDemandGate { wanted -> setThermalWanted(watch = true, wanted = wanted) }

    private fun watch() {
        if (watcher?.isCompleted == false || !active.get()) return
        val demand = watchDemandGate.claim() ?: return
        stableSince = 0
        networkEvidence.clear()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var stableEpoch: Any? = null
            try {
                merge(resources.memorySampleAtMs.map { Unit }, resources.pressure.map { Unit },
                    detect.thermalTier.map { Unit }, detect.optionalThermal.changes.map { it.normalEpoch }.distinctUntilChanged().map { Unit }, driving.driving.map { parked() }.distinctUntilChanged().map { Unit },
                    gear.reverseChanges.map { Unit }, camera.homeCovered.map { Unit }, networkEvents()).conflate().collect {
                    val now = SystemClock.elapsedRealtime()
                    val wanted = watchThermalEligible(now)
                    if (!demand.set(wanted)) return@collect
                    if (!wanted || !normal(now)) {
                        stableSince = 0
                        stableEpoch = null
                        cancelWorker()
                        cancelReadyExpiry(hide = true)
                    } else {
                        val thermal = detect.optionalThermal.changes.value
                        val epoch = thermal.normalEpoch ?: return@collect
                        if (stableEpoch !== epoch) {
                            stableEpoch = epoch; stableSince = now; cancelWorker()
                            cancelReadyExpiry(hide = true)
                        }
                        if (stableSince == 0L) stableSince = now
                        val admission = thermal.admit(stableSince, now, UPDATE_STABLE_MS)
                        if (admission != null && worker?.isCompleted != false && cancellationTask?.isCompleted != false && !installing.get()) {
                            if (trustedConsent() && consent.readyProof != null) {
                                if (readyCandidate == null) worker = scope.launch { withSharedIo { restoreReady(admission) } }
                                else worker = scope.launch { withSharedIo { if (qualified(admission, SystemClock.elapsedRealtime())) publishReady(admission) } }
                            } else if (updateCheckDue(consent, now, System.currentTimeMillis(), bootCount))
                                worker = scope.launch { withSharedIo { checkOnce(now, admission) } }
                        }
                    }
                }
            } finally { demand.close() }
        }
        watcher = job
        demand.attach(job)
        job.start()
    }

    /** No queued optional IO; preserve lease until the actual worker/cancellation callback returns. */
    private suspend fun withSharedIo(action: suspend () -> Unit): Boolean {
        val lease = optionalIo.tryAcquire() ?: return false
        try { action(); return true } finally {
            val cancellation = synchronized(cancellationLock) { cancellationTask }
            try { withContext(NonCancellable) { cancellation?.join() } } finally { lease.close() }
        }
    }

    private suspend fun checkOnce(now: Long, admission: OptionalThermalEvidence.Admission) {
        val uri = consent.source?.let(Uri::parse) ?: return
        val generation = consent.generation
        val probeOnly = !trustedConsent()
        val initialNetwork = networkEvidence.generation
        fun networkStillValid() = networkEvidence.recheck(initialNetwork) { currentUpdateInternet(context) }
        var transientHash: String? = null
        var interrupted = false
        fun readInterrupted() {
            // A provider error alone is not evidence of network loss. A read can fail
            // before Android delivers its callback, so corroborate on this IO lane.
            if (probeOnly) return
            networkStillValid()
            interrupted = initialNetwork !== networkEvidence.generation
        }
        val job = currentCoroutineContext()[Job] ?: return
        val cancel = CancellationSignal()
        if (!signal.compareAndSet(null, cancel)) return
        val deadline = scope.launch { delay(120_000); if (job.isActive) cancelWorker() }
        val freshness = scope.launch {
            while (job.isActive && parked() && admission.permits(detect.optionalThermal.changes.value, stableSince, SystemClock.elapsedRealtime())) {
                val at = driving.driving.value?.atMs ?: break
                val current = SystemClock.elapsedRealtime()
                val remaining = minOf(5_000 - (current - at), detect.optionalThermal.changes.value.remainingAt(current))
                if (remaining <= 0) break
                delay(remaining)
            }
            if (job.isActive && (!parked() || !admission.permits(detect.optionalThermal.changes.value, stableSince, SystemClock.elapsedRealtime()))) cancelWorker()
        }
        fun allowed(): Boolean {
            val current = consent
            val sample = resources.memorySampleAtMs.value
            return job.isActive && current.generation == generation && active.get() && current.enabled &&
                !current.guard && (probeOnly || trustedConsent()) && !mutating.get() && parked() && networkOkay &&
                qualified(admission, SystemClock.elapsedRealtime()) &&
                sample > 0 && SystemClock.elapsedRealtime() - sample in 0..45_000L
        }
        fun resourceAdmission(): Boolean {
            if (!allowed()) return false
            val disk = try { StatFs(context.filesDir.path).availableBytes >= UPDATE_APK_MAX_BYTES + 32L*1024*1024 }
                catch (_: RuntimeException) { false }
            val internet = networkStillValid()
            if (!internet) return false
            val eligibility = UpdateEligibility(true, true, trustedConsent(), parked(),
                internet, normal(SystemClock.elapsedRealtime()), disk,
                !stock.blocked(), !mutating.get())
            return (if (probeOnly) eligibility.probePermitted else eligibility.permitted) && allowed()
        }
        fun fullAdmission(): Boolean = resourceAdmission() && readGrant(uri) && allowed()
        try {
            if (!resourceAdmission()) return
            val admitted = synchronized(localLock) {
                if (!active.get() || consent.generation != generation || mutating.get() || !qualified(admission, SystemClock.elapsedRealtime()) || !normal(SystemClock.elapsedRealtime())) return@synchronized false
                val next = updateCheckAdmission(consent, now, System.currentTimeMillis(), bootCount, store::save) ?: return@synchronized false
                consent = next
                true
            }
            if (!admitted) return
            if (!resourceAdmission()) {
                if (initialNetwork !== networkEvidence.generation) readInterrupted()
                return
            }
            val source = SafReadOnlyUpdateSource(context.contentResolver, uri, cancel, ::allowed, ::fullAdmission, probeOnly)
            if (probeOnly) {
                // Consent/durable daily admission above authorizes metadata and the fixed inert marker only, never update bytes.
                val observed = if (fullAdmission()) source.probe() else UpdateSourceCapability.UNAVAILABLE
                if (resourceAdmission()) {
                    val current = if (readGrant(uri)) observed else UpdateSourceCapability.UNAVAILABLE
                    recordCapability(current)
                    synchronized(localLock) {
                        if (allowed()) _ui.value = updaterPausedUi(consent, trustConfigured = false,
                            recoverable = true, source = current)
                    }
                }
                return
            }
            if (!fullAdmission()) {
                if (initialNetwork !== networkEvidence.generation) readInterrupted()
                return
            }
            val installed = installedUpdateIdentity(context) ?: return
            _ui.value = UpdaterUi(UpdaterStatus.CHECKING, false, true)
            var candidate: VerifiedUpdateManifest? = null
            val verified = runUpdateCheck(source, stage, trust.publicKey, installed.versionCode,
                consent.acceptedSequence, installed.signerSha256, System.currentTimeMillis()/1000,
                ::allowed, { true }, { manifest ->
                    if (!fullAdmission()) false else synchronized(localLock) {
                        if (!active.get() || consent.generation != generation || mutating.get() || !allowed()) false
                        else {
                            val next = admitUpdateCandidate(consent, manifest, store::save)
                            if (next == null) false else { consent = next; candidate = manifest; true }
                        }
                    }
                }, FullUpdatePackageVerifier { file, manifest, fastAllowed ->
                    fullAdmission() && trust.fullVerifier.verify(file, manifest, fastAllowed) && fullAdmission()
                }, progress = { percent ->
                    if (!fullAdmission()) cancelWorker()
                    else if (allowed()) {
                        val available = installer.available()
                        _ui.value = UpdaterUi(if (percent == 100) UpdaterStatus.VERIFYING else UpdaterStatus.CHECKING,
                            false, true, percent, installerAvailable = available,
                            homeState = updateHomeState(true, parked(), true, percent, false, false, available),
                            candidateVersion = candidate?.versionName, candidateCode = candidate?.versionCode, candidateBytes = candidate?.bytes)
                    }
                }, now = { System.currentTimeMillis() / 1000 }, onReadInterrupted = ::readInterrupted, onAttemptFinished = { manifest, outcome ->
                    if (outcome == UpdateTransferResult.TRANSIENT) transientHash = manifest.sha256
                })
            val committed = verified != null && fullAdmission() &&
                updateManifestFresh(verified, System.currentTimeMillis()/1000) &&
                installedUpdateIdentity(context) == installed && synchronized(localLock) {
                    if (active.get() && !mutating.get() && consent.generation == generation && !consent.guard) {
                        val next = consent.copy(readyProof = ReadyUpdateProof(generation, verified.signedMetadata, verified.signatureBase64))
                        if (!store.save(next)) false else { consent = next; true }
                    } else false
                }
            if (!committed) {
                stage.clear()
                val transientAttempt = transientHash != null || interrupted
                _ui.value = UpdaterUi(if (transientAttempt || !allowed()) UpdaterStatus.WAITING else UpdaterStatus.PAUSED,
                    false, consent.enabled, recoverable = !transientAttempt && allowed())
            } else {
                readyCandidate = verified
                publishReady(admission)
            }
        } finally {
            // One atomic ledger replacement for both the candidate and the reconnect budget.
            if (transientHash != null || interrupted) synchronized(localLock) {
                if (active.get() && !mutating.get() && consent.generation == generation && trustedConsent()) {
                    val next = consent.afterUpdateRead(interrupted, transientHash)
                    if (next != consent && store.save(next)) consent = next
                }
            }
            deadline.cancel()
            freshness.cancel()
            synchronized(cancellationLock) { signal.compareAndSet(cancel, null) }
        }
    }

    private fun readyFast(allowHandoff: Boolean = false): Boolean =
        active.get() && !mutating.get() && trustedConsent() && consent.usable && (allowHandoff || !consent.handoffPending) && parked() && networkOkay &&
            normalFast(SystemClock.elapsedRealtime())

    private fun readyAllowed(allowHandoff: Boolean = false): Boolean {
        if (!readyFast(allowHandoff) || !credibleUpdateWallMs(System.currentTimeMillis())) return false
        val uri = consent.source?.let(Uri::parse) ?: return false
        val disk = try { StatFs(context.filesDir.path).availableBytes >= 32L * 1024 * 1024 }
            catch (_: RuntimeException) { false }
        return disk && readGrant(uri) && normal(SystemClock.elapsedRealtime()) && currentUpdateInternet(context) && readyFast(allowHandoff)
    }

    private fun publishReady(admission: OptionalThermalEvidence.Admission) {
        val manifest = readyCandidate ?: return
        val proof = consent.readyProof ?: return
        if (!credibleUpdateWallMs(System.currentTimeMillis()) || !updateManifestFresh(manifest, System.currentTimeMillis()/1000)) {
            readyCandidate = null
            _ui.value = UpdaterUi(UpdaterStatus.PAUSED, false, consent.enabled, recoverable = true)
            synchronized(localLock) {
                if (consent.readyProof == proof && !mutating.get() && !consent.handoffPending) {
                    val next = consent.copy(readyProof = null)
                    if (store.save(next)) { consent = next; stage.clear() }
                }
            }
            return
        }
        fun sameReady() = consent.readyProof == proof && consent.generation == proof.generation &&
            readyCandidate === manifest
        fun remaining(): Long {
            if (!sameReady() || !readyFast()) return 0
            val now = SystemClock.elapsedRealtime()
            val thermal = detect.optionalThermal.changes.value
            return updateReadyEvidenceRemaining(admission.permits(thermal, stableSince, now), thermal.remainingAt(now),
                resources.memorySampleAtMs.value, driving.driving.value?.atMs ?: return 0,
                now, System.currentTimeMillis(), manifest.expiresAt, sameReady())
        }
        val valid = sameReady() && readyAllowed() && stage.readyFile() != null && remaining() > 0
        val available = valid && installer.available()
        // Recheck cheap evidence after platform reads; an obsolete job may not overwrite a newer UI.
        val token = Any()
        val prior = synchronized(readyUiLock) {
            if (!sameReady() || !active.get() || installing.get() || mutating.get()) return
            val stillValid = valid && remaining() > 0
            val stillAvailable = available && stillValid
            readyExpiryToken = if (stillValid) token else null
            _ui.value = UpdaterUi(if (stillValid) UpdaterStatus.READY else UpdaterStatus.PAUSED, false, consent.enabled,
                if (stillValid) 100 else null, recoverable = true, installerAvailable = stillAvailable,
                homeState = if (stillAvailable) UpdateHomeState.READY else UpdateHomeState.HIDDEN,
                candidateVersion = manifest.versionName, candidateCode = manifest.versionCode, candidateBytes = manifest.bytes)
            readyExpiry.also { readyExpiry = null }
        }
        prior?.cancel()
        // Even READY with unavailable installer expires in Settings. No durable writes or retries.
        val expiry = scope.launch(start = CoroutineStart.LAZY) {
            while (isActive) {
                val wait = remaining()
                if (wait <= 0) break
                delay(wait)
            }
            synchronized(readyUiLock) {
                if (readyExpiryToken === token && sameReady()) {
                    readyExpiryToken = null
                    _ui.update { previous ->
                        if (previous.status == UpdaterStatus.READY)
                            previous.copy(status = UpdaterStatus.PAUSED, percent = null, installerAvailable = false,
                                homeState = UpdateHomeState.HIDDEN)
                        else previous
                    }
                }
            }
        }
        val start = synchronized(readyUiLock) {
            if (readyExpiryToken === token) { readyExpiry = expiry; true } else false
        }
        if (start) expiry.start() else expiry.cancel()
    }

    private suspend fun restoreReady(admission: OptionalThermalEvidence.Admission) {
        val proof = consent.readyProof ?: return
        val installed = installedUpdateIdentity(context) ?: return
        val manifest = try {
            verifyUpdateManifest(proof.metadata.toByteArray(Charsets.US_ASCII),
                java.util.Base64.getDecoder().decode(proof.signatureBase64), trust.publicKey,
                installed.versionCode, consent.acceptedSequence, installed.signerSha256, System.currentTimeMillis()/1000)
        } catch (_: RuntimeException) { null }
        val job = currentCoroutineContext()[Job] ?: return
        fun allowed() = job.isActive && qualified(admission, SystemClock.elapsedRealtime()) && readyFast() && consent.readyProof == proof && proof.generation == consent.generation
        if (!allowed() || !readyAllowed()) return
        val file = stage.readyFile()
        val valid = manifest != null && file != null && manifest.sha256 == consent.lastAttemptedHash &&
            manifest.releaseSequence == consent.attemptedSequence && manifest.versionCode == consent.attemptedVersion &&
            trust.fullVerifier.verify(file, manifest, ::allowed) && allowed() && readyAllowed() && updateManifestFresh(manifest, System.currentTimeMillis()/1000)
        if (!allowed() || !readyAllowed()) return
        if (valid) {
            readyCandidate = manifest
            publishReady(admission)
        } else synchronized(localLock) {
            if (consent.readyProof == proof && consent.generation == proof.generation && !mutating.get()) {
                val next = consent.copy(readyProof = null)
                if (store.save(next)) { consent = next; stage.clear() }
            }
        }
    }

    /** Explicit user tap only. Full verification is repeated before the stock confirmation handoff. */
    fun requestInstall(foreground: () -> Boolean, launch: (Intent) -> Boolean) {
        if (!trustedConsent()) return
        val now = SystemClock.elapsedRealtime()
        val admission = detect.optionalThermal.changes.value.admit(stableSince, now, UPDATE_STABLE_MS) ?: return
        val observed = readyCandidate ?: return
        val proof = consent.readyProof ?: return
        if (_ui.value.homeState != UpdateHomeState.READY || !parked() || worker?.isCompleted == false ||
            cancellationTask?.isCompleted == false || !installing.compareAndSet(false, true)) return
        cancelReadyExpiry()
        _ui.value = _ui.value.copy(homeState = UpdateHomeState.VERIFYING)
        worker = scope.launch {
            var lease: OptionalIoLease.Token? = null
            try {
                lease = optionalIo.tryAcquire() ?: return@launch
                val file = stage.readyFile() ?: return@launch
                val installed = installedUpdateIdentity(context) ?: return@launch
                fun current() = consent.readyProof == proof && consent.generation == proof.generation &&
                    readyCandidate === observed && qualified(admission, SystemClock.elapsedRealtime()) && readyFast() && updateManifestFresh(observed, System.currentTimeMillis()/1000)
                if (!current() || !readyAllowed()) return@launch
                val manifest = verifyUpdateManifest(proof.metadata.toByteArray(Charsets.US_ASCII),
                    java.util.Base64.getDecoder().decode(proof.signatureBase64), trust.publicKey,
                    installed.versionCode, consent.acceptedSequence, installed.signerSha256, System.currentTimeMillis()/1000)
                if (manifest != observed || !trust.fullVerifier.verify(file, observed, ::current) || !current() || !readyAllowed()) return@launch
                if (!current() || !readyAllowed() || installedUpdateIdentity(context) != installed) return@launch
                val checkedAt = System.currentTimeMillis() / 1000
                if (!credibleUpdateWallMs(System.currentTimeMillis()) || !updateManifestFresh(observed, checkedAt)) return@launch
                val prepared = UpdateHandoff(HandoffPhase.PREPARED, checkedAt, installed.versionCode,
                    installed.signerSha256, observed.sha256)
                val admitted = synchronized(localLock) {
                    if (!current() || consent.handoffPending) false else {
                        val next = consent.copy(handoff = prepared)
                        if (!store.save(next)) false else { consent = next; true }
                    }
                }
                if (!admitted) return@launch
                fun validHandoff(handoff: UpdateHandoff): Boolean =
                    consent.readyProof == proof && consent.handoff == handoff &&
                        readyCandidate === observed && qualified(admission, SystemClock.elapsedRealtime()) && readyAllowed(true) && updateManifestFresh(observed, System.currentTimeMillis()/1000)
                if (!validHandoff(prepared) || installedUpdateIdentity(context) != installed || !installer.available()) {
                    recoverKnownHandoff()
                    return@launch
                }
                val dispatching = prepared.copy(phase = HandoffPhase.DISPATCHING)
                val dispatchSaved = synchronized(localLock) {
                    if (consent.handoff != prepared || mutating.get() || consent.readyProof != proof) false else {
                        val next = consent.copy(handoff = dispatching)
                        if (!store.save(next)) false else { consent = next; true }
                    }
                }
                if (!dispatchSaved) return@launch
                // Both previous checks may have gone stale during fsync. Resolve current
                // explicit system component and permission only after durable DISPATCHING.
                if (!validHandoff(dispatching) || installedUpdateIdentity(context) != installed) {
                    markKnownNotLaunched(dispatching)
                    return@launch
                }
                val intent = installer.confirmation(file)
                val capabilityCheckedAt = SystemClock.elapsedRealtime()
                if (intent == null || !validHandoff(dispatching) || installedUpdateIdentity(context) != installed) {
                    markKnownNotLaunched(dispatching)
                    return@launch
                }
                val launched = withContext(Dispatchers.Main.immediate) {
                    val evidence = VerifiedInstallEvidence(proof.generation, observed.versionCode, observed.signerSha256, true, true)
                    dispatchStockConfirmation(evidence, consent.generation, installed.versionCode, installed.signerSha256,
                        explicitTap = true, freshRealPark = {
                            !BuildConfig.FAKE_SIGNALS && parked() && active.get() && !mutating.get() && networkOkay &&
                                normalFast(SystemClock.elapsedRealtime()) &&
                                admission.permits(detect.optionalThermal.changes.value, stableSince, SystemClock.elapsedRealtime())
                        }, installerAvailable = {
                            intent.component != null && intent.data != null &&
                                SystemClock.elapsedRealtime() - capabilityCheckedAt in 0..1_000L
                        }, freshCandidate = { consent.readyProof == proof && consent.handoff == dispatching &&
                            readyCandidate === observed && updateManifestFresh(observed, System.currentTimeMillis()/1000) },
                        foreground = foreground, launchConfirmation = {
                            if (parked() && active.get() && !mutating.get() && consent.handoff == dispatching &&
                                consent.readyProof == proof && normalFast(SystemClock.elapsedRealtime()) &&
                                admission.permits(detect.optionalThermal.changes.value, stableSince, SystemClock.elapsedRealtime()) && foreground()) launch(intent) else false
                        })
                }
                if (!launched) markKnownNotLaunched(dispatching)

            } catch (_: RuntimeException) { /* No installer success claim. */ }
            finally {
                try {
                    val cancellation = synchronized(cancellationLock) { cancellationTask }
                    withContext(NonCancellable) { cancellation?.join() }
                } finally {
                    lease?.close()
                    installing.set(false)
                    _ui.value = _ui.value.copy(homeState = UpdateHomeState.HIDDEN)
                }
            }
        }
    }


    private fun markKnownNotLaunched(dispatching: UpdateHandoff) {
        synchronized(localLock) {
            if (consent.handoff == dispatching && !mutating.get()) {
                val next = consent.copy(handoff = dispatching.copy(phase = HandoffPhase.RETURNED))
                if (store.save(next)) consent = next
            }
        }
        recoverKnownHandoff()
    }

    private val recoveryDemandGate = RecoveryDemandGate { wanted -> setThermalWanted(watch = false, wanted = wanted) }
    private val recoveryWake = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private data class InstalledProofAttempt(val installed: InstalledUpdateIdentity, val proofGeneration: Long)
    @Volatile private var lastInstalledProofAttempt: InstalledProofAttempt? = null
    // One retry per exact consent proof generation; stale generations cannot spend a successor's budget.
    private var proofRetryGeneration: Long? = null

    /** One generation owns both waiting and local readback. No lease waiting queue
     * or new polling: a contention/guard-loss leaves this same collector waiting
     * for another existing event. An explicit installer callback can wake it. */
    fun recoverKnownHandoff() {
        val state = consent
        val handoff = state.handoff ?: return
        if (!trust.configured || !state.publisherBound(trust.fingerprint) || mutating.get()) return
        val token = recoveryDemandGate.claimOrRequest(state.generation to handoff)
        if (token == null) { recoveryWake.tryEmit(Unit); return }
        val retry = AtomicBoolean(false)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                merge(resources.memorySampleAtMs.map { Unit }, resources.pressure.map { Unit },
                    detect.thermalTier.map { Unit }, detect.optionalThermal.changes.map { it.normalEpoch }.distinctUntilChanged().map { Unit },
                    driving.driving.map { parked() }.distinctUntilChanged().map { Unit },
                    gear.reverseChanges.map { Unit }, camera.homeCovered.map { Unit }, recoveryWake)
                    .conflate().first {
                        while (token.current()) {
                            if (!consent.handoffPending || !consent.publisherBound(trust.fingerprint)) {
                                if (!token.releaseOrContinue()) return@first true
                                continue
                            }
                            val now = SystemClock.elapsedRealtime()
                            val wanted = recoveryThermalEligible(now)
                            if (!token.set(wanted) || !wanted || !normal(now) || optionalIo.busy) return@first false
                            retry.set(false)
                            val ran = withSharedIo {
                                if (token.current()) inspectInstalledAfterHandoff(token, retry)
                            }
                            if (!ran || retry.get()) return@first false
                            // A RETURNED callback may have durably changed the handoff while
                            // the old DISPATCHING inspection was terminal. Retain this token
                            // and immediately re-read once for that distinct durable request.
                            // With no pending request, releasing is atomic with the decision.
                            if (!token.releaseOrContinue()) return@first true
                        }
                        true
                    }
            } finally { token.close() }
        }
        token.attach(job)
        job.start()
    }

    fun onInstallerReturned() {
        val observed = consent.handoff ?: return
        if (observed.phase != HandoffPhase.DISPATCHING) return
        scope.launch {
            // Local metadata only, even if vehicle is no longer parked. No provider queries.
            synchronized(localLock) {
                if (consent.handoff == observed) {
                    val next = consent.copy(handoff = observed.copy(phase = HandoffPhase.RETURNED))
                    if (store.save(next)) consent = next
                }
            }
            recoverKnownHandoff()
        }
    }

    private suspend fun inspectInstalledAfterHandoff(token: RecoveryDemandGate.Token, retry: AtomicBoolean) {
        if (!token.current()) return
        if (!parked()) { retry.set(true); return }
        val proof = consent.readyProof ?: return
        val handoff = consent.handoff ?: return
        val installed = installedUpdateIdentity(context) ?: return
        if (!parked()) { retry.set(true); return }
        val manifest = try {
            // Historical trusted proof only for readback; no current clock or expiry requirement.
            verifyUpdateManifest(proof.metadata.toByteArray(Charsets.US_ASCII),
                java.util.Base64.getDecoder().decode(proof.signatureBase64), trust.publicKey,
                handoff.priorVersion, consent.acceptedSequence, handoff.priorSigner, handoff.verifiedAtSeconds)
        } catch (_: RuntimeException) { null } ?: return
        if (manifest.sha256 != consent.lastAttemptedHash || proof.generation != consent.generation) return
        val outcome = classifyHandoffRecovery(handoff, manifest, installed.versionCode, installed.signerSha256)
        if (outcome == HandoffRecovery.UNRESOLVED) return
        if (!parked()) { retry.set(true); return }
        val matchedMetadata = outcome == HandoffRecovery.INSTALLED_IDENTITY_MATCH
        fun sameProof() = recoveryProofStillCurrent(token.current(), consent, proof, handoff, mutating.get())
        val thermalAtAdmission = if (matchedMetadata) detect.optionalThermal.changes.value else null
        fun thermalProofGate(): Boolean {
            val admitted = thermalAtAdmission ?: return false
            val current = detect.optionalThermal.changes.value
            val now = SystemClock.elapsedRealtime()
            return current.normalAt(now) && memoryOkay(now) && detect.thermalTier.value == ThermalTier.NORMAL &&
                sameRecoveryThermalEpoch(admitted.owner, admitted.normalEpoch, current.owner, current.normalEpoch)
        }
        fun proofGate(): Boolean = sameProof() && parked() && thermalProofGate()
        // Caller holds localLock and has verified the exact token/proof/handoff.
        fun requestGuardRetryLocked() {
            token.ifCurrent {
                if (sameProof() && proofRetryGeneration != proof.generation) {
                    proofRetryGeneration = proof.generation
                    lastInstalledProofAttempt = null
                    retry.set(true)
                }
            }
        }
        if (matchedMetadata) {
            if (!normal(SystemClock.elapsedRealtime()) || !proofGate()) {
                synchronized(localLock) { if (sameProof()) requestGuardRetryLocked() }
                return
            }
            val attempt = InstalledProofAttempt(installed, proof.generation)
            val admitted = synchronized(localLock) {
                if (!sameProof() || lastInstalledProofAttempt == attempt) false
                else if (!proofGate()) { requestGuardRetryLocked(); false } else true
            }
            if (!admitted) return
            val exact = verifyInstalledCandidateBytes(manifest, installed, { installedUpdateIdentity(context) },
                { path -> openInstalledBase(path, manifest.bytes) }, ::proofGate)
            val sameAfter = proofGate()
            val fullAfter = sameAfter && normal(SystemClock.elapsedRealtime())
            if (!exact || !fullAfter || installedUpdateIdentity(context) != installed) {
                synchronized(localLock) {
                    token.ifCurrent {
                        if (sameProof()) {
                            synchronized(readyUiLock) {
                                if (sameProof()) _ui.value = UpdaterUi(UpdaterStatus.INSTALLED_IDENTITY_UNVERIFIED,
                                    false, consent.enabled, recoverable = true)
                            }
                            // Only a conclusive current attempt consumes this installed identity.
                            // A stale callback/guard loss may use the bounded per-proof retry.
                            if (!fullAfter || !proofGate()) requestGuardRetryLocked()
                            else if (sameProof()) lastInstalledProofAttempt = attempt
                        }
                    }
                }
                return
            }
        }
        val stillFresh = credibleUpdateWallMs(System.currentTimeMillis()) &&
            updateManifestFresh(manifest, System.currentTimeMillis()/1000)
        synchronized(localLock) {
            if (!sameProof()) return@synchronized
            if (!parked()) { requestGuardRetryLocked(); return@synchronized }
            if (matchedMetadata && !thermalProofGate()) {
                requestGuardRetryLocked()
                return@synchronized
            }
            val actualInstalled = matchedMetadata
            if (actualInstalled) lastInstalledProofAttempt = InstalledProofAttempt(installed, proof.generation)
            val keepCandidate = !actualInstalled && consent.usable && stillFresh
            val next = consent.copy(handoff = null, readyProof = if (keepCandidate) proof else null,
                acceptedSequence = if (actualInstalled) manifest.releaseSequence else consent.acceptedSequence)
            if (store.save(next)) {
                consent = next
                readyCandidate = null
                if (!keepCandidate) stage.clear()
                token.ifCurrent {
                    synchronized(readyUiLock) {
                        if (!mutating.get() && consent == next) {
                            active.set(next.usable)
                            _ui.value = UpdaterUi(if (next.usable) UpdaterStatus.WAITING else UpdaterStatus.PAUSED,
                                false, next.enabled, recoverable = !next.usable)
                        }
                    }
                }
            }
        }
        if (active.get()) watch()
    }
}
