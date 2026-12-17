package com.magicpro97.za002launcher.detect

internal enum class CameraDemand { Idle, PreviewOnly, FullAdas }

internal fun cameraDemand(
    homeVisible: Boolean,
    adasEnabled: Boolean,
    cameraPermission: Boolean,
    overlayVisible: Boolean,
    screenOff: Boolean = false,
    stock: Boolean = false,
    oemReverse: Boolean = false,
    internalReverse: Boolean = false,
): CameraDemand = when {
    screenOff || stock || oemReverse || !cameraPermission -> CameraDemand.Idle
    homeVisible && adasEnabled && !internalReverse -> CameraDemand.FullAdas
    overlayVisible -> CameraDemand.PreviewOnly
    else -> CameraDemand.Idle
}
