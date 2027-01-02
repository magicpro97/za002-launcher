package com.magicpro97.za002launcher.data.driving

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import com.magicpro97.za002launcher.domain.PARK_READY_MAX_AGE_MS
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Whether the car is parked or moving, as the settings lock, the trip log and the alerts see it: USB frames only. */
@Singleton
internal class DrivingLock @Inject constructor() {
    private val _parkedFrameAtMs = MutableStateFlow(0L)
    val parkedFrameAtMs: StateFlow<Long> = _parkedFrameAtMs.asStateFlow()

    fun updateParkedFrame(gear: String?, speedKmh: Int, nowMs: Long) {
        _parkedFrameAtMs.value = if (gear == "P" && speedKmh == 0) nowMs else 0L
    }

    private val _driving = MutableStateFlow<DrivingSample?>(null)
    val driving = _driving.asStateFlow()
    private val nextPark = AtomicLong()
    private val nextReadyPark = AtomicLong()
    val parkGeneration get() = driving.value?.parkGeneration ?: 0L

    fun updateDriving(raw: Vf3CanFrame, confirmed: Vf3CanFrame?, now: Long) {
        val parked = raw.gear == "P" && confirmed?.gear == "P" &&
            raw.speedKmh == 0 && confirmed.speedKmh == 0
        val ready = now >= 0 && parked && raw.ready && confirmed?.ready == true
        // Allocate a unique ID per uninterrupted stretch of P. CAS retries may skip IDs.
        // Readers only see the ID published together with its matching sample.
        _driving.update { previous ->
            val generation = when {
                !parked -> 0L
                previous?.parkedConfirmed == true &&
                    now - previous.atMs in 0 until USB_CAN_STALE_TIMEOUT_MS -> previous.parkGeneration
                else -> nextPark.incrementAndGet()
            }
            // READY itself is not stabilized by Vf3Plausibility. Two consecutive
            // accepted P/zero/READY observations are required, independent of park generation.
            val previousReady = previous?.takeIf {
                it.parkReadyObserved && it.parkGeneration == generation &&
                    it.atMs in 0..now && now - it.atMs < PARK_READY_MAX_AGE_MS
            }
            val readyGeneration = when {
                !ready || previousReady == null -> 0L
                previousReady.readyParkGeneration > 0 -> previousReady.readyParkGeneration
                now > previousReady.atMs -> nextReadyPark.incrementAndGet()
                else -> 0L
            }
            DrivingSample(
                gear = raw.gear.takeIf { it == confirmed?.gear },
                speedKmh = maxOf(raw.speedKmh, confirmed?.speedKmh ?: 0),
                parkedConfirmed = parked,
                atMs = now,
                parkGeneration = generation,
                parkReadyObserved = ready,
                readyParkGeneration = readyGeneration,
                quietParkSinceMs = when {
                    !parked || raw.turnLeft || raw.turnRight || raw.hazard ||
                        confirmed.turnLeft || confirmed.turnRight || confirmed.hazard -> -1L
                    previous != null && previous.parkGeneration == generation && previous.quietParkSinceMs >= 0 &&
                        now - previous.atMs in 0 until 500L -> previous.quietParkSinceMs
                    else -> now
                },
                quadSinceMs = when {
                    !parked -> -1L
                    previous != null && previous.parkGeneration == generation &&
                        now - previous.atMs in 0 until 500L -> previous.quadSinceMs
                    else -> now
                },
            )
        }
    }

    fun clear() {
        _driving.value = null
        _parkedFrameAtMs.value = 0L
    }
}
