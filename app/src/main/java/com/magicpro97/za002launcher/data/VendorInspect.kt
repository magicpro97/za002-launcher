package com.magicpro97.za002launcher.data

import android.os.Bundle
import android.content.Context
import android.os.IBinder

/** A Settings value is cut at this many chars; a long blob is not worth the log line. */
internal const val PROBE_VALUE_MAX = 64

/** Settings keys longer than this are dropped from the full dump; none of them name a car signal. */
internal const val PROBE_KEY_MAX = 64

/** A raw AIDL frame is logged as at most this many hex chars, then `...`. */
internal const val PROBE_FRAME_MAX = 1024

/** The method list of one vendor interface is logged once, cut here so a big AIDL stays one line. */
internal const val PROBE_METHODS_MAX = 2048

/** Hex of a byte frame, cut at [PROBE_FRAME_MAX] chars when the frame is long. */
internal fun hexFrame(bytes: ByteArray): String {
    val keep = minOf(bytes.size, PROBE_FRAME_MAX / 2)
    val hex = buildString(keep * 2) {
        for (i in 0 until keep) append("%02x".format(bytes[i]))
    }
    return if (bytes.size > keep) "$hex..." else hex
}

/** The proxy's own method list, once: name and parameter types so a later call can be named. */
internal fun canMethodsLine(iface: String, methods: List<String>): String =
    "can methods iface=$iface count=${methods.size} methods=${methods.joinToString(",").take(PROBE_METHODS_MAX)}"

/** A zero-argument getter's answer, verbatim and cut. */
internal fun canCallLine(name: String, value: String): String =
    "can call $name=${value.take(PROBE_VALUE_MAX)}"

/** A getter that threw: its exact class and message, so a refused call is not mistaken for empty. */
internal fun canCallErrLine(name: String, error: Throwable): String =
    "can call $name err=${error.javaClass.name}: ${error.message}${causeChain(error)}"

/** One pushed key from the callback, or one key inside a Bundle a getter returned. */
internal fun canPushLine(key: String, value: String): String =
    "can push key=${key.take(PROBE_KEY_MAX)} value=${value.take(PROBE_VALUE_MAX)}"

/** Value from a Bundle the vendor handed back: key and its `toString`, keys sorted for a stable log. */
@Suppress("DEPRECATION")
internal fun bundlePairs(bundle: Bundle): List<Pair<String, String>> = bundle.keySet()
    .sorted()
    .map { key -> key to runCatching { bundle.get(key)?.toString().orEmpty() }.getOrDefault("") }

/** Method declarations only; do not instantiate vendor code or invoke any discovered method. */
internal fun vendorProxyClass(context: Context, iface: String): Class<*>? = runCatching {
    val loader = context.createPackageContext(AUTOCAN_PACKAGE, 0).classLoader
    Class.forName("$iface\$Stub\$Proxy", false, loader)
}.getOrNull()

/** Metadata-only discovery. Method shape and naming cannot establish read-only OEM semantics.
 * Never invoke discovered methods; until a documented contract exists, report no polled values. */
@Suppress("UNUSED_PARAMETER")
internal fun inspectBinder(
    context: Context,
    binder: IBinder,
    iface: String,
    local: Any?,
    log: (String) -> Unit,
    onValue: (String, String) -> Unit,
) {
    val proxyClass = vendorProxyClass(context, iface) ?: local?.javaClass
    val methods = runCatching { proxyClass?.methods?.toList().orEmpty() }
        .getOrElse { emptyList() }
    log(canMethodsLine(iface.substringAfterLast('.'),
        methods.map { m -> "${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }})" }))
    log(canLayerLine("poll", "empty"))
}
