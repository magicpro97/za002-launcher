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
    private val interruption = AtomicLong()
    val parkGeneration get() = interruption.get()

    fun updateDriving(raw: Vf3CanFrame, confirmed: Vf3CanFrame?, now: Long) {
        val sample = DrivingSample(
            gear = raw.gear.takeIf { it == confirmed?.gear },
            speedKmh = maxOf(raw.speedKmh, confirmed?.speedKmh ?: 0),
            parkedConfirmed = raw.gear == "P" && confirmed?.gear == "P" &&
                raw.speedKmh == 0 && confirmed.speedKmh == 0,
            atMs = now,
        )
        val previous = _driving.value
        if (previous?.parkedConfirmed == true &&
            (!sample.parkedConfirmed || now - previous.atMs !in 0 until USB_CAN_STALE_TIMEOUT_MS)
        ) interruption.incrementAndGet()
        _driving.value = sample
    }

    fun clear() {
        interruption.incrementAndGet()
        _driving.value = null
        _parkedFrameAtMs.value = 0L
    }
}
