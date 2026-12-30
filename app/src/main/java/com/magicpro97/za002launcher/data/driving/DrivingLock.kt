package com.magicpro97.za002launcher.data.driving

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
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
    val parkGeneration get() = driving.value?.parkGeneration ?: 0L

    fun updateDriving(raw: Vf3CanFrame, confirmed: Vf3CanFrame?, now: Long) {
        val parked = raw.gear == "P" && confirmed?.gear == "P" &&
            raw.speedKmh == 0 && confirmed.speedKmh == 0
        // Allocate a unique ID per uninterrupted stretch of P. CAS retries may skip IDs.
        // Readers only see the ID published together with its matching sample.
        _driving.update { previous ->
            val generation = when {
                !parked -> 0L
                previous?.parkedConfirmed == true &&
                    now - previous.atMs in 0 until USB_CAN_STALE_TIMEOUT_MS -> previous.parkGeneration
                else -> nextPark.incrementAndGet()
            }
            DrivingSample(
                gear = raw.gear.takeIf { it == confirmed?.gear },
                speedKmh = maxOf(raw.speedKmh, confirmed?.speedKmh ?: 0),
                parkedConfirmed = parked,
                atMs = now,
                parkGeneration = generation,
            )
        }
    }

    fun clear() {
        _driving.value = null
        _parkedFrameAtMs.value = 0L
    }
}
