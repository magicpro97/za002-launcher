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
    /** In D or N with another app over all of Home: the alerts are needed there most. In P the camera is free. */
    driving: Boolean = false,
): CameraDemand = when {
    screenOff || stock || oemReverse || !cameraPermission -> CameraDemand.Idle
    (homeVisible || driving) && adasEnabled && !internalReverse -> CameraDemand.FullAdas
    overlayVisible -> CameraDemand.PreviewOnly
    else -> CameraDemand.Idle
}

internal const val CAMERA_RETRY_REVERSE_MS = 500L

/**
 * The holder does not have to let go for us to win the camera: Android hands it over as soon as we outrank
 * the holder, and nothing says when. So in R keep asking; a refused open costs about 10 ms.
 */
internal fun cameraRetryDelayMs(busy: Boolean, reversing: Boolean, backoffMs: Long): Long =
    if (busy && reversing) CAMERA_RETRY_REVERSE_MS else backoffMs
