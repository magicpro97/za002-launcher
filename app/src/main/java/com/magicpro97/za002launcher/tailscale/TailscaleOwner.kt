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
import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.thermal.ThermalTier
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicLong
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class TailscaleState(val auto: Boolean? = null, val link: Link = Link())

internal fun DrivingLock.parkTrigger(
    parked: (DrivingSample?) -> Boolean,
    arrival: DrivingSample? = driving.value,
    current: () -> Boolean,
): ReconnectTrigger {
    val generation = arrival?.parkGeneration
    return ReconnectTrigger({
        val live = driving.value
        generation != null && live?.parkGeneration == generation && parked(live) &&
            parkGeneration == generation
    }, current)
}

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
    private class Session(val job: Job) {
        val wake = MutableStateFlow<ReconnectTrigger?>(null)
        var last: Link? = null
        var retry: Job? = null // accessed under lock
    }

    private val session = AtomicReference<Session?>()
    private val wakeGeneration = AtomicLong()
    private val lock = Mutex()
    private val cycle = ReconnectCycle()
    private val status = MutableStateFlow(TailscaleState())
    val state = status.asStateFlow()

    private fun record(reason: String) = log.writeProbe("tailscale $reason")

    fun onSleep() {
        wakeGeneration.incrementAndGet()
    }

    fun onWake() {
        val arrival = driving.driving.value
        val active = session.get()
        if (active == null || !active.job.isActive) return record("skip=background-wake")
        wakeGeneration.incrementAndGet()
        val wake = authorization(arrival)
        if (!wake.allowedAtArrival) return record("skip=unsafe-wake")
        active.wake.value = wake
    }

    private fun parked(sample: DrivingSample?) = sample.permitsConnect(
        SystemClock.elapsedRealtime(), gear.reversing, window.visible && session.get()?.job?.isActive == true,
    )

    /** Capture before switching dispatchers, so even a brief loss of P or reverse invalidates a tap. */
    private fun authorization(arrival: DrivingSample? = driving.driving.value): ReconnectTrigger {
        val owner = session.get()
        val reverse = gear.reverseGeneration
        val generation = wakeGeneration.get()
        return driving.parkTrigger(::parked, arrival) {
            // Revalidate all non-blocking generations and live state after the synchronized handover check.
            !stock.blocked() &&
                owner != null && owner === session.get() && owner.job.isActive &&
                reverse == gear.reverseGeneration && generation == wakeGeneration.get() &&
                resources.pressure.value != ThermalTier.SUSPENDED
        }
    }

    suspend fun observeResumed() {
        val arrival = driving.driving.value
        val active = Session(currentCoroutineContext().job)
        if (!session.compareAndSet(null, active)) return
        try {
            val resume = authorization(arrival)
            delay(1_500)
            withContext(io) {
                val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
                val events = ReconnectEvents(resume)
                val links = manager.linkChanges(resume, { authorization() }) {
                    record("unregister=${it.javaClass.simpleName}")
                }
                val changes = combine(links, active.wake) { network, wake -> network to wake }
                changes.conflate().collect { (network, wake) ->
                    lock.withLock {
                        val event = events.consume(network, wake, initial = active.last == null)
                        val first = active.refresh(manager, event, retrying = false) ?: return@withLock
                        active.retry = launch {
                            retryUnconfirmed(first, SystemClock::elapsedRealtime) {
                                lock.withLock { active.refresh(manager, event, retrying = true) }
                            }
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
            session.compareAndSet(active, null)
        }
    }

    /** Serialized under lock. Reuse the original authorization, never replay a wake reset. */
    private suspend fun Session.refresh(
        manager: ConnectivityManager,
        event: ReconnectEvents.Event,
        retrying: Boolean,
    ): Long? {
        if (retrying) {
            if (cycle.retryAt == null || !event.safe() || resources.pressure.value != ThermalTier.NORMAL) {
                record("skip=retry-interrupted")
                return null
            }
        }
        var next: Long? = null
        guarded {
            val job = currentCoroutineContext().job
            if (resources.pressure.value == ThermalTier.SUSPENDED) {
                status.value = TailscaleState()
                record("skip=pressure")
                return@guarded
            }
            val auto = prefs.tailscaleAutoConnect()
            if (status.value.auto != auto) status.update { it.copy(auto = auto) }
            val link = context.tailscaleLink(manager)
            status.value = TailscaleState(auto, link)
            cycle.observe(link)
            val woke = !retrying && event.wake && event.safe() && job.isActive
            if (woke) cycle.reset()
            if (retrying || woke || link != last) {
                if (!retrying) retry?.cancel()
                val source = when {
                    retrying -> "retry"
                    event.wake -> "wake"
                    last == null -> "resume"
                    else -> "network"
                }
                record("source=$source parkedNow=${parked(driving.driving.value)} pressure=${resources.pressure.value}")
                request(auto, link, manual = false, event.safe)
                next = cycle.retryAt
            }
            last = link
        }
        return next
    }

    /** Called undispatched by the row's composition scope. No user event waits behind another. */
    suspend fun tap(toggleTo: Boolean? = null) {
        val tap = authorization()
        if (!tap.allowedAtArrival) return record("skip=unsafe-tap")
        val safe = tap.safe
        if (!lock.tryLock()) return record("skip=busy")
        try {
            withContext(io) {
                guarded {
                    val job = currentCoroutineContext().job
                    if (!safe() || !job.isActive) return@guarded record("skip=unsafe-tap")
                    if (toggleTo != null) {
                        if (prefs.setTailscaleAutoConnect(toggleTo) { safe() && job.isActive }) {
                            session.get()?.retry?.cancel()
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
            safe() && job.isActive && (manual || resources.pressure.value == ThermalTier.NORMAL)
        }) { context.sendTailscaleConnect() }
        record("manual=$manual $result auto=$auto receiver=${link.receiver} internet=${link.internet} vpnTransport=${link.vpn}")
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
