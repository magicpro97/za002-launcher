package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import com.magicpro97.za002launcher.domain.logsync.DiagnosticTier

import com.magicpro97.za002launcher.data.AppLog
import javax.inject.Inject
import javax.inject.Singleton
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.magicpro97.za002launcher.thermal.ThermalAdasPolicy
import com.magicpro97.za002launcher.thermal.ThermalTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

// Soft budgets for the 4 GiB head unit. PSS includes native detector and graphics allocations.
internal fun memoryPressure(pssKb: Long, available: Long, threshold: Long, low: Boolean): ThermalTier = when {
    low || pssKb >= 512 * 1024 || available <= threshold -> ThermalTier.SUSPENDED
    pssKb >= 320 * 1024 || available <= threshold + 128L * 1024 * 1024 -> ThermalTier.REDUCED
    else -> ThermalTier.NORMAL
}

@Suppress("DEPRECATION")
internal fun trimPressure(level: Int): ThermalTier = when (level) {
    ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
    ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> ThermalTier.SUSPENDED
    ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
    ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
    ComponentCallbacks2.TRIM_MEMORY_MODERATE -> ThermalTier.REDUCED
    else -> ThermalTier.NORMAL // UI_HIDDEN alone says nothing about free RAM.
}

internal class ResourceMonitor {
    private var job: Job? = null

    @Synchronized
    fun startOnce(launchMonitor: () -> Job?) {
        if (job?.isCompleted == false) return
        job = launchMonitor()
    }
}

@Singleton
internal class ResourceManager @Inject constructor(
    private val scope: CoroutineScope,
    private val log: AppLog,
) {
    private val monitor = ResourceMonitor()
    private val policy = ThermalAdasPolicy()
    private var sampled = ThermalTier.NORMAL
    val pressure = kotlinx.coroutines.flow.MutableStateFlow(ThermalTier.NORMAL)
    /** Diagnostic-only interruption epoch from this one producer, not an idle collector. */
    internal data class MemoryQualification(val tier: ThermalTier, val epoch: Long)
    private val _memoryQualification = kotlinx.coroutines.flow.MutableStateFlow(MemoryQualification(ThermalTier.NORMAL, 0))
    val memoryQualification: kotlinx.coroutines.flow.StateFlow<MemoryQualification> = _memoryQualification
    private val _memorySampleAtMs = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val memorySampleAtMs: kotlinx.coroutines.flow.StateFlow<Long> = _memorySampleAtMs
    val lastMemorySampleAtMs: Long get() = _memorySampleAtMs.value
    var resumed = WeakReference<MainActivity>(null)

    fun trim(level: Int) {
        val tier = trimPressure(level)
        if (tier != ThermalTier.NORMAL) update(tier)
    }

    @Synchronized
    private fun update(trim: ThermalTier = ThermalTier.NORMAL, sample: ThermalTier? = null) {
        if (sample != null) sampled = sample
        val next = policy.update(maxOf(trim, sampled), SystemClock.elapsedRealtime())
        val before = _memoryQualification.value
        if (next != before.tier) _memoryQualification.value = MemoryQualification(next, before.epoch + 1)
        pressure.value = next
    }

    fun start(app: Za002App) = monitor.startOnce {
        val manager = app.getSystemService(ActivityManager::class.java) ?: return@startOnce null
        val main = Handler(Looper.getMainLooper())
        val pending = AtomicBoolean()
        // Process lifetime. Never queue another probe behind an unresponsive main thread.
        scope.launch {
            var posted = 0L
            var reported = false
            var nextSample = 0L
            while (isActive) {
                val now = SystemClock.uptimeMillis()
                if (pending.compareAndSet(false, true)) {
                    posted = now
                    reported = false
                    main.post {
                        pending.set(false)
                        val lag = SystemClock.uptimeMillis() - now
                        if (lag >= 6_000) log.writeDiagnostic(DiagnosticMarker.ResourceLag(stalled = false, lagMs = lag))
                        resumed.get()?.checkHomeHealth(lag >= 6_000)
                    }
                } else if (!reported && now - posted >= 6_000) {
                    reported = true
                    log.writeDiagnostic(DiagnosticMarker.ResourceLag(stalled = true, lagMs = now - posted))
                }
                if (now >= nextSample) {
                    nextSample = now + 30_000
                    try {
                        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
                        val pss = Debug.getPss()
                        update(sample = memoryPressure(pss, info.availMem, info.threshold, info.lowMemory))
                        _memorySampleAtMs.value = SystemClock.elapsedRealtime()
                        log.writeDiagnostic(DiagnosticMarker.ResourceSample(pss, info.availMem shr 20, info.lowMemory, DiagnosticTier.valueOf(pressure.value.name)))
                    } catch (failure: RuntimeException) {
                        log.writeDiagnostic(DiagnosticMarker.ResourceSampleFailed, "resource sample failed=${failure.javaClass.simpleName}")
                    }
                }
                delay(3_000)
            }
        }
    }
}
