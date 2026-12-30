package com.magicpro97.za002launcher.thermal

import android.os.PowerManager
import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import com.magicpro97.za002launcher.domain.logsync.DiagnosticTier
import com.magicpro97.za002launcher.domain.logsync.DiagnosticThermalSource
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val THERMAL_HAL_NONE_FALLBACK_MS = 120_000L
internal const val THERMAL_SYSFS_POLL_MS = 10_000L

internal data class ThermalZoneDescriptor(
    val dir: File,
    val type: String,
    val passiveTemp: Int,
    val hotTemp: Int,
)

internal class AndroidThermalMonitor(
    private val manager: PowerManager?,
    private val onTier: (ThermalTier) -> Unit,
    private val log: (String) -> Unit,
    private val root: File = File("/sys/class/thermal"),
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val tickMs: Long = 1_000L,
    private val diagnosticLog: ((DiagnosticMarker) -> Unit)? = null,
    private val optionalEvidence: ((ThermalTier?, Long, Long?) -> Unit)? = null,
) : AutoCloseable {
    private val status = MutableStateFlow(PowerManager.THERMAL_STATUS_NONE)
    private val _tier = MutableStateFlow(ThermalTier.NORMAL)
    val tierFlow: StateFlow<ThermalTier> = _tier.asStateFlow()
    private val _source = MutableStateFlow("hal")
    val sourceFlow: StateFlow<String> = _source.asStateFlow()

    private val listener = PowerManager.OnThermalStatusChangedListener { status.value = it }
    private var registered = false
    private var job: Job? = null
    private var cachedZones: List<ThermalZoneDescriptor>? = null
    private var unavailableLogged = false

    fun onHalStatusForTest(halStatus: Int) {
        status.value = halStatus
    }

    fun start(scope: CoroutineScope) {
        if (job != null) return
        registered = runCatching {
            val power = manager ?: return@runCatching false
            status.value = power.currentThermalStatus
            power.addThermalStatusListener(listener)
            true
        }.getOrDefault(false)
        job = scope.launch {
            val policy = ThermalAdasPolicy()
            var noneSince = clock()
            var fallback = ThermalTier.NORMAL
            var fallbackAt: Long? = null
            var nextRead = 0L
            var published = ThermalTier.NORMAL
            val wake = Channel<Unit>(Channel.CONFLATED)
            val changes = launch { status.collect { wake.trySend(Unit) } }
            val ticks = launch {
                while (true) {
                    wake.trySend(Unit)
                    delay(tickMs)
                }
            }
            try {
                for (ignored in wake) {
                    val now = clock()
                    val hal = status.value
                    val useFallbackWindow = !registered || (hal == PowerManager.THERMAL_STATUS_NONE && now - noneSince >= THERMAL_HAL_NONE_FALLBACK_MS)
                    if (hal != PowerManager.THERMAL_STATUS_NONE) {
                        noneSince = now
                        fallback = ThermalTier.NORMAL
                        fallbackAt = null
                    } else if (useFallbackWindow && now >= nextRead) {
                        val result = withContext(ioDispatcher) { readFallbackTier(fallback) }
                        nextRead = now + THERMAL_SYSFS_POLL_MS
                        if (result == null) {
                            if (!unavailableLogged) {
                                unavailableLogged = true
                                emitDiagnostic(DiagnosticMarker.ThermalFallbackUnavailable)
                            }
                            fallback = ThermalTier.NORMAL
                            fallbackAt = null
                        } else {
                            unavailableLogged = false
                            fallback = result.first
                            fallbackAt = now.takeIf { result.second } // conservative age: start of sampled read
                        }
                    }
                    val current = status.value
                    val halTier = when {
                        current >= PowerManager.THERMAL_STATUS_SEVERE -> ThermalTier.SUSPENDED
                        current >= PowerManager.THERMAL_STATUS_MODERATE -> ThermalTier.REDUCED
                        else -> ThermalTier.NORMAL
                    }
                    val requested = maxOf(halTier, fallback)
                    val activeSource = when {
                        halTier != ThermalTier.NORMAL -> "hal"
                        fallback != ThermalTier.NORMAL -> "sysfs"
                        !registered -> "sysfs"
                        else -> "hal"
                    }
                    val nextTier = policy.update(requested, now)
                    val observedAt = clock()
                    optionalEvidence?.invoke(nextTier.takeIf { optionalThermalKnown(registered, current, fallbackAt, observedAt) },
                        observedAt, fallbackAt.takeUnless { registered && current in 1..6 })
                    _source.value = activeSource
                    if (published != nextTier) {
                        published = nextTier
                        _tier.value = nextTier
                        emitDiagnostic(DiagnosticMarker.Thermal(DiagnosticTier.valueOf(nextTier.name),
                            if (activeSource == "hal") DiagnosticThermalSource.HAL else DiagnosticThermalSource.SYSFS,
                            current, DiagnosticTier.valueOf(fallback.name), now))
                        onTier(nextTier)
                    }
                }
            } finally {
                optionalEvidence?.invoke(null, clock(), null)
                ticks.cancel()
                changes.cancel()
                wake.close()
            }
        }
    }

    private fun emitDiagnostic(marker: DiagnosticMarker) {
        val sink = diagnosticLog
        if (sink != null) sink(marker) else log(marker.probeText())
    }

    private fun readFallbackTier(previous: ThermalTier): Pair<ThermalTier, Boolean>? {
        val zones = cachedZones?.takeIf { it.isNotEmpty() }
            ?: root.discoverThermalZones()?.also { if (it.isNotEmpty()) cachedZones = it }
            ?: return null
        if (zones.isEmpty()) return null
        val readings = zones.mapNotNull { zone ->
            val temp = zone.dir.readThermalValue("temp")?.toIntOrNull() ?: return@mapNotNull null
            thermalZoneTier(zone.type, temp, zone.passiveTemp, zone.hotTemp, previous)
        }
        val tier = readings.maxOrNull()
        if (tier == null) cachedZones = null
        return tier?.let { it to (readings.size == zones.size) }
    }

    override fun close() {
        job?.cancel()
        job = null
        if (registered) {
            try { manager?.removeThermalStatusListener(listener) } catch (_: Throwable) {}
            registered = false
        }
    }
}

internal fun File.discoverThermalZones(): List<ThermalZoneDescriptor>? = try {
    val dirs = listFiles { zone -> zone.name.matches(Regex("thermal_zone[0-9]+")) } ?: return null
    dirs.mapNotNull { zone ->
        val type = zone.readThermalValue("type") ?: return@mapNotNull null
        val trips = zone.listFiles { file -> file.name.matches(Regex("trip_point_[0-9]+_type")) }
            ?.mapNotNull { entry ->
                val kind = zone.readThermalValue(entry.name) ?: return@mapNotNull null
                val value = zone.readThermalValue(entry.name.removeSuffix("_type") + "_temp")
                    ?.toIntOrNull() ?: return@mapNotNull null
                kind to value
            }.orEmpty()
        val passive = trips.filter { it.first == "passive" }.minOfOrNull { it.second } ?: return@mapNotNull null
        val hot = trips.filter { it.first == "hot" }.minOfOrNull { it.second } ?: return@mapNotNull null
        // Validate type + trip points with a dummy mid-range temp so non-SoC/malformed zones are excluded from cache.
        thermalZoneTier(type, passive, passive, hot, ThermalTier.NORMAL) ?: return@mapNotNull null
        ThermalZoneDescriptor(zone, type, passive, hot)
    }
} catch (_: SecurityException) {
    null
}

internal fun File.readThermalZones(previous: ThermalTier): ThermalTier? {
    val zones = discoverThermalZones()?.takeIf { it.isNotEmpty() } ?: return null
    return zones.mapNotNull { zone ->
        val temp = zone.dir.readThermalValue("temp")?.toIntOrNull() ?: return@mapNotNull null
        thermalZoneTier(zone.type, temp, zone.passiveTemp, zone.hotTemp, previous)
    }.maxOrNull()
}

private fun File.readThermalValue(name: String): String? = try {
    resolve(name).bufferedReader().use { it.readLine()?.trim() }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}
