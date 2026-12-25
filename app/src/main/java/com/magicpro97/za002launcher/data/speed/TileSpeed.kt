package com.magicpro97.za002launcher.data.speed

import android.os.SystemClock
import com.magicpro97.za002launcher.data.SourceLog
import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source
import com.magicpro97.za002launcher.domain.speed.SPEED_HOLD_MS
import com.magicpro97.za002launcher.domain.speed.SpeedHold
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The number both speed tiles draw: the CAN speed, GPS while there is none, then the last one for
 * ten seconds. GPS stays subscribed while fine location is granted even when CAN is present: CAN
 * frames drop intermittently, and restarting GPS after each gap left the tile on a dash once the
 * 10 s hold expired.
 */
internal class TileSpeed(
    private val scope: CoroutineScope,
    private val gpsSpeed: () -> Flow<Int>,
    private val log: SourceLog,
    private val usbHeardAt: () -> Long,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val _gpsSpeed = MutableStateFlow<Int?>(null)
    private val _display = MutableStateFlow<Int?>(null)
    val display: StateFlow<Int?> = _display.asStateFlow()

    private val speedHold = SpeedHold()
    private var gpsJob: Job? = null
    private var speedExpiryJob: Job? = null
    private var canSource = Source.USB
    private var live: Source? = null
    private var gpsHeardAt = 0L

    fun start(can: Flow<Reading<Int>>, fineLocation: Flow<Boolean>) {
        scope.launch {
            fineLocation.collect { fine ->
                gpsJob?.cancel()
                gpsJob = null
                if (fine) {
                    gpsJob = scope.launch {
                        // GPS never says it lost the sky, it only falls silent; every fix restarts the wait.
                        gpsSpeed().collectLatest {
                            gpsHeardAt = clock()
                            _gpsSpeed.value = it
                            delay(SPEED_HOLD_MS)
                            _gpsSpeed.value = null
                        }
                    }
                } else {
                    _gpsSpeed.value = null
                }
            }
        }
        scope.launch {
            combine(can.map { if (it.value != null) canSource = it.source ?: canSource; it.value }.distinctUntilChanged(), _gpsSpeed) { canSpeed, gps -> canSpeed to gps }
                .collect { (canSpeed, gps) ->
                    val now = clock()
                    val heardAt = when {
                        canSpeed != null -> now
                        gps != null || live == Source.GPS -> gpsHeardAt
                        live == null -> 0L
                        // The reader gives USB up seconds after its last frame; the mirror is withdrawn at once.
                        canSource == Source.USB -> usbHeardAt()
                        else -> now
                    }
                    live = if (canSpeed != null) canSource else if (gps != null) Source.GPS else null
                    show(speedHold.sample(canSpeed, gps, now, heardAt), live ?: Source.HELD)
                    speedExpiryJob?.cancel()
                    if (canSpeed == null && gps == null && _display.value != null) {
                        speedExpiryJob = scope.launch {
                            delay(speedHold.expiresAtMs - now + 50L)
                            show(speedHold.display(clock()), Source.HELD)
                        }
                    }
                }
        }
    }

    private fun show(speed: Int?, source: Source) {
        _display.value = speed
        log.update("speed", Reading(speed, source.takeIf { speed != null }))
    }

    fun stop() {
        gpsJob?.cancel()
        speedExpiryJob?.cancel()
    }
}
