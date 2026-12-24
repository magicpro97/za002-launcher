package com.magicpro97.za002launcher.data.adas

import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot
import com.magicpro97.za002launcher.domain.adas.NearField
import com.magicpro97.za002launcher.domain.adas.NearFieldGate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What ADAS reads off the USB bus beyond speed: the lane-warning snapshot and the radar bytes. */
@Singleton
internal class AdasInputs @Inject constructor() {
    private val _laneDriving = MutableStateFlow<com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot?>(null)
    val laneDriving = _laneDriving.asStateFlow()

    fun updateLaneDriving(frame: Vf3CanFrame, now: Long) {
        _laneDriving.value = com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot(
            frame.gear, frame.speedKmh, frame.turnLeft, frame.turnRight, frame.hazard, now,
        )
    }

    private val nearFieldGate = NearFieldGate()
    private val _nearField = MutableStateFlow(NearField.NONE)

    /** Debounced radar bytes b4 (front) / b5 (rear); layout unverified, see [NearField]. */
    val nearField = _nearField.asStateFlow()

    fun updateNearField(b4: Int, b5: Int, gear: String?, speedKmh: Int, nowMs: Long) {
        _nearField.value = nearFieldGate.update(b4, b5, gear, speedKmh, nowMs)
    }

    fun clear() {
        nearFieldGate.reset()
        _nearField.value = NearField.NONE
        _laneDriving.value = null
    }
}
