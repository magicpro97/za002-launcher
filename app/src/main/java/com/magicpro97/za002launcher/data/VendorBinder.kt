package com.magicpro97.za002launcher.data

import android.os.IBinder

/** AutoCan's package and the one service that answers both bind actions; the probe binds too. */
internal const val AUTOCAN_PACKAGE = "com.hcn.autocan"
internal const val AUTOCAN_SERVICE = "com.hcn.autocan.service.CanService"

/** The AIDL descriptor of the vendor MCU battery binder (`android.carsource.IMcuManager`). */
internal const val MCU_IFACE = "android.carsource.IMcuManager"
internal const val CAR_LOG = "Za002Car"

internal const val AIR_IFACE = "com.hcn.autocan.aidl.IAirCtrlServices"

/** A vendor binder that answers as another interface: what it said, what the AIDL expects. */
internal fun binderIfaceLine(actual: String, expected: String): String =
    "binder iface=$actual expected=$expected mismatch"

/** A vendor binder call that failed: its name, the exception class and message, verbatim. */
internal fun binderCallLine(name: String, error: Throwable): String =
    "binder call $name err=${error.javaClass.name}: ${error.message}${causeChain(error)}"

/**
 * The wrapped causes, so a `SecurityException` whose real reason is a nested `EPERM` is not read as
 * the top message alone. Empty when the throwable has no cause.
 */
internal fun causeChain(error: Throwable): String {
    val causes = generateSequence(error.cause) { it.cause }.take(4).toList()
    if (causes.isEmpty()) return ""
    return " cause=" + causes.joinToString(" <- ") { "${it.javaClass.name}: ${it.message}" }
}

/**
 * True only when [binder] answers as [iface]. The vendor's `CanService` decides which binder to hand
 * back from the Intent action, so a bind that names the wrong interface gets a live binder of another
 * type; calling a method on it throws a SecurityException the platform raises, not the vendor. Every
 * vendor bind checks this first and skips the binder instead of calling it.
 */
internal fun binderMatches(binder: IBinder?, iface: String, log: (String) -> Unit): Boolean {
    val actual = runCatching { binder?.interfaceDescriptor }.getOrNull().orEmpty()
    if (binder != null && actual == iface) return true
    log(binderIfaceLine(actual.ifBlank { "none" }, iface))
    return false
}

/**
 * One vendor binder call, with the four failures such a call can raise - SecurityException,
 * RemoteException, DeadObjectException (a RemoteException) and IllegalArgumentException - logged by
 * [binderCallLine] and swallowed. A refused or dead call must never take down the caller: the binder
 * answers on the main looper, so an exception here is a process crash. A call that returns logs
 * `binder call <name> ok`, so a silent method and a never-reached method are told apart.
 */
internal fun binderCall(name: String, log: (String) -> Unit, block: () -> Unit) {
    try {
        block()
        log("binder call $name ok")
    } catch (e: Exception) {
        log(binderCallLine(name, e))
    }
}

/** One source layer's verdict: the order push > poll > settings > mcu is what decides a value. */
internal fun canLayerLine(layer: String, result: String): String = "can layer=$layer result=$result"
