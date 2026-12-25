package com.magicpro97.za002launcher.data.speed

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Speed of the last confirmed USB frame, null while the bus is silent. Read by ADAS, which must not use GPS. */
@Singleton
internal class UsbSpeed @Inject constructor() {
    private val _kmh = MutableStateFlow<Int?>(null)
    val kmh: StateFlow<Int?> = _kmh.asStateFlow()

    /** When the last confirmed frame arrived. Kept once the bus is silent: a held number ages from here. */
    @Volatile var heardAtMs = 0L
        private set

    fun update(speedKmh: Int?, atMs: Long? = null) {
        if (atMs != null) heardAtMs = atMs
        _kmh.value = speedKmh
    }
}
