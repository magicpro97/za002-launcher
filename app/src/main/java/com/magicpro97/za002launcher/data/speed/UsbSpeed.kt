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

    fun update(speedKmh: Int?) { _kmh.value = speedKmh }
}
