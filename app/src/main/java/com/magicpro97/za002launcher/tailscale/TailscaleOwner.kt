package com.magicpro97.za002launcher.tailscale

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.CarPrefsRepository
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.di.IoDispatcher
import com.magicpro97.za002launcher.thermal.ThermalTier
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class TailscaleState(val auto: Boolean? = null, val link: Link = Link())

@Singleton
internal class TailscaleOwner @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
    private val prefs: CarPrefsRepository,
    private val driving: DrivingLock,
    private val gear: GearSource,
    private val window: LauncherWindow,
    private val stock: Stock360Handover,
    private val resources: ResourceManager,
    private val log: AppLog,
) {
    private val session = AtomicReference<Job?>()
    private val wake = MutableStateFlow(0L)
    private val lock = Mutex()
    private val cycle = ReconnectCycle()
    private var seenWake = 0L
    private val status = MutableStateFlow(TailscaleState())
    val state = status.asStateFlow()

    private fun record(reason: String) = log.writeProbe("tailscale $reason")

    fun onWake() {
        wake.update { it + 1 }
        if (session.get()?.isActive != true) record("skip=background-wake")
    }

    private fun parked() = driving.driving.value.permitsConnect(
        SystemClock.elapsedRealtime(), gear.reversing, window.visible && session.get()?.isActive == true,
    )

    /** Capture before switching dispatchers, so even a brief loss of P or reverse invalidates a tap. */
    private fun authorization(): () -> Boolean {
        val owner = session.get()
        val park = driving.parkGeneration
        val reverse = gear.reverseGeneration
        val generation = wake.value
        val allowed = parked()
        return {
            allowed && owner === session.get() && park == driving.parkGeneration &&
                reverse == gear.reverseGeneration && generation == wake.value && parked() &&
                resources.pressure.value != ThermalTier.SUSPENDED && !stock.blocked()
        }
    }

    suspend fun observeResumed() {
        val job = currentCoroutineContext().job
        if (!session.compareAndSet(null, job)) return
        try {
            delay(1_500)
            withContext(io) {
                val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
                var last: Link? = null
                combine(manager.linkChanges { record("unregister=${it.javaClass.simpleName}") }, wake) { _, epoch ->
                    epoch
                }.conflate().collect { epoch ->
                    val safe = authorization()
                    lock.withLock {
                        guarded {
                            if (resources.pressure.value == ThermalTier.SUSPENDED) {
                                status.value = TailscaleState()
                                record("skip=pressure")
                                return@guarded
                            }
                            val woke = seenWake != epoch
                            if (woke) cycle.reset()
                            seenWake = epoch
                            val auto = prefs.tailscaleAutoConnect()
                            if (status.value.auto != auto) status.update { it.copy(auto = auto) }
                            val link = context.tailscaleLink(manager)
                            status.value = TailscaleState(auto, link)
                            cycle.observe(link)
                            if (woke || link != last) {
                                request(auto, link, manual = false, safe)
                            }
                            last = link
                        }
                    }
                    delay(500) // coalesce capability churn without periodic work
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            record("observer=${error.javaClass.simpleName}")
        } finally {
            status.value = TailscaleState()
            session.compareAndSet(job, null)
        }
    }

    /** Called undispatched by the row's composition scope. No user event waits behind another. */
    suspend fun tap(toggleTo: Boolean? = null) {
        val safe = authorization()
        if (!lock.tryLock()) return record("skip=busy")
        try {
            withContext(io) {
                guarded {
                    val job = currentCoroutineContext().job
                    if (!safe()) return@guarded record("skip=unsafe-tap")
                    if (toggleTo != null) {
                        if (prefs.setTailscaleAutoConnect(toggleTo) { job.isActive && safe() }) {
                            cycle.settingChanged(toggleTo)
                            status.update { it.copy(auto = toggleTo) }
                            record("auto=$toggleTo")
                        } else record("skip=toggle-interrupted")
                    } else {
                        val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
                        val auto = prefs.tailscaleAutoConnect()
                        val link = context.tailscaleLink(manager)
                        status.value = TailscaleState(auto, link)
                        request(auto, link, manual = true, safe)
                    }
                }
            }
        } finally {
            lock.unlock()
        }
    }

    private suspend fun request(auto: Boolean, link: Link, manual: Boolean, safe: () -> Boolean) {
        val job = currentCoroutineContext().job
        val result = cycle.request(SystemClock.elapsedRealtime(), link, auto, manual, {
            job.isActive && (manual || resources.pressure.value == ThermalTier.NORMAL) && safe()
        }) { context.sendTailscaleConnect() }
        record("manual=$manual $result")
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            if (withTimeoutOrNull(3_000) { block() } == null) {
                status.update { it.copy(link = Link()) }
                record("skip=timeout")
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            status.update { it.copy(link = Link()) }
            record("failed=${error.javaClass.simpleName}")
        }
    }
}
