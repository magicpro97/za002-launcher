package com.magicpro97.za002launcher.thermal

import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AndroidThermalMonitor(
    private val manager: PowerManager?,
    private val onTier: (ThermalTier) -> Unit,
    private val log: (String) -> Unit,
    private val root: File = File("/sys/class/thermal"),
) : AutoCloseable {
    private val status = MutableStateFlow(PowerManager.THERMAL_STATUS_NONE)
    private val listener = PowerManager.OnThermalStatusChangedListener { status.value = it }
    private var registered = false
    private var job: Job? = null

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
            var noneSince = SystemClock.elapsedRealtime()
            var fallback = ThermalTier.NORMAL
            var fallbackAvailable: Boolean? = null
            var nextRead = 0L
            var published = ThermalTier.NORMAL
            val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
            val changes = launch { status.collect { wake.trySend(Unit) } }
            val ticks = launch {
                while (true) {
                    wake.trySend(Unit)
                    delay(1_000L)
                }
            }
            try {
                for (ignored in wake) {
                    val now = SystemClock.elapsedRealtime()
                    val hal = status.value
                    if (hal != PowerManager.THERMAL_STATUS_NONE) {
                        noneSince = now
                        fallback = ThermalTier.NORMAL
                    } else if (now - noneSince >= 120_000L && now >= nextRead) {
                        val result = withContext(Dispatchers.IO) { root.readThermalZones(fallback) }
                        nextRead = now + 10_000L
                        if (fallbackAvailable != (result != null)) {
                            fallbackAvailable = result != null
                            log("thermal fallback available=$fallbackAvailable")
                        }
                        fallback = result ?: ThermalTier.NORMAL
                    }
                    val current = status.value
                    val requested = when {
                        current >= PowerManager.THERMAL_STATUS_SEVERE -> ThermalTier.SUSPENDED
                        current >= PowerManager.THERMAL_STATUS_MODERATE -> ThermalTier.REDUCED
                        else -> fallback
                    }
                    val tier = policy.update(requested, now)
                    if (published != tier) {
                        published = tier
                        log("thermal tier=$tier hal=$current fallback=$fallback")
                        onTier(tier)
                    }
                }
            } finally {
                ticks.cancel()
                changes.cancel()
                wake.close()
            }
        }
    }

    override fun close() {
        job?.cancel()
        job = null
        if (registered) {
            runCatching { manager?.removeThermalStatusListener(listener) }
            registered = false
        }
    }
}

internal fun File.readThermalZones(previous: ThermalTier): ThermalTier? = try {
    listFiles { zone -> zone.name.matches(Regex("thermal_zone[0-9]+")) }
        ?.mapNotNull { zone ->
            val type = zone.readThermalValue("type") ?: return@mapNotNull null
            val temp = zone.readThermalValue("temp")?.toIntOrNull() ?: return@mapNotNull null
            val trips = zone.listFiles { file -> file.name.matches(Regex("trip_point_[0-9]+_type")) }
                ?.mapNotNull { entry ->
                    val kind = zone.readThermalValue(entry.name) ?: return@mapNotNull null
                    val value = zone.readThermalValue(entry.name.removeSuffix("_type") + "_temp")
                        ?.toIntOrNull() ?: return@mapNotNull null
                    kind to value
                }.orEmpty()
            thermalZoneTier(type, temp, trips.filter { it.first == "passive" }.minOfOrNull { it.second },
                trips.filter { it.first == "hot" }.minOfOrNull { it.second }, previous)
        }?.maxOrNull()
} catch (_: SecurityException) {
    null
}

private fun File.readThermalValue(name: String): String? = try {
    resolve(name).bufferedReader().use { it.readLine()?.trim() }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}
