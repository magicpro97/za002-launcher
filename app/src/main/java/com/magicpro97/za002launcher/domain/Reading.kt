package com.magicpro97.za002launcher.domain

/** Where a vehicle value came from; the tag is what `src` log lines print. */
enum class Source(val tag: String) {
    USB("usb"), SETTINGS("settings"), MCU("mcu"), AIDL("aidl"), BROADCAST("broadcast"),
    POLL("poll"), ACCESSIBILITY("a11y"), GPS("gps"), CACHE("cache"), HELD("held"),
}

/** One chosen value and the source it was taken from; no value means no source either. */
data class Reading<out T>(val value: T?, val source: Source?)

/** The first candidate that has a value wins, so the call site reads as the priority order. */
internal fun <T> firstReading(vararg candidates: Pair<Source, T?>): Reading<T> =
    candidates.firstOrNull { it.second != null }?.let { Reading(it.second, it.first) } ?: Reading(null, null)

/** A live USB frame beats any fallback, but only for a field it actually carries. */
internal fun <T> usbOr(usb: T?, fallback: Reading<T>): Reading<T> = if (usb != null) Reading(usb, Source.USB) else fallback
