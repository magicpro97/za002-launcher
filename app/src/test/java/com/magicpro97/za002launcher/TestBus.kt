package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.speed.UsbSpeed
import com.magicpro97.za002launcher.data.signals.TurnSignals
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.adas.AdasInputs

/** The bus as Hilt builds it, with fresh owners. */
internal fun LiveCanBus() = LiveCanBus(UsbSpeed(), TurnSignals(), DrivingLock(), AdasInputs())
