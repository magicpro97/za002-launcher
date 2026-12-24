package com.magicpro97.za002launcher.data

import android.os.Bundle
import android.content.Context
import android.os.IBinder
import kotlinx.coroutines.flow.map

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

/** Return types the poll reads once; anything else (void, an interface, a parcelable) is skipped. */
internal val CAN_GETTER_TYPES = listOf<Class<*>>(
    Int::class.javaPrimitiveType!!,
    Long::class.javaPrimitiveType!!,
    Boolean::class.javaPrimitiveType!!,
    Float::class.javaPrimitiveType!!,
    Double::class.javaPrimitiveType!!,
    String::class.java,
    Bundle::class.java,
    ByteArray::class.java,
)

/** The vendor's own proxy built on [binder], when its APK ships that class on this build. */
internal fun vendorProxy(context: Context, binder: IBinder, iface: String): Any? = runCatching {
    val loader = context.createPackageContext(AUTOCAN_PACKAGE, 0).classLoader
    val cls = Class.forName("$iface\$Stub\$Proxy", false, loader)
    cls.getDeclaredConstructor(IBinder::class.java).newInstance(binder)
}.getOrNull()

/**
 * Reads the vendor AIDL behind [binder] without its `.aidl` file, which this build does not have:
 * the proxy the vendor's own APK ships (`Iface$Stub$Proxy(IBinder)`, loaded from its class loader)
 * when that class is on the unit, otherwise [local], the stub proxy the AIDL copied into this app.
 * The proxy's public methods are logged once; every zero-argument getter is then called once and
 * its value logged, and a name that matches a climate key is handed to [onValue].
 *
 * Read only: a control method takes parameters, so the poll never sends one. Blocking binder calls,
 * so call it off the main thread. A refused or dead getter is logged and the next one still runs.
 */
internal fun inspectBinder(
    context: Context,
    binder: IBinder,
    iface: String,
    local: Any?,
    log: (String) -> Unit,
    onValue: (String, String) -> Unit,
) {
    val proxy = vendorProxy(context, binder, iface) ?: local
    if (proxy == null) {
        log(canMethodsLine(iface.substringAfterLast('.'), emptyList()))
        return
    }
    val methods = runCatching { proxy.javaClass.methods.toList() }.getOrElse { emptyList() }
        .filter { it.declaringClass != Any::class.java && it.returnType != Void.TYPE }
    log(
        canMethodsLine(
            iface.substringAfterLast('.'),
            methods.map { m -> "${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }})" },
        ),
    )
    val seen = HashSet<String>()
    var answered = 0
    var failed = 0
    for (method in methods) {
        if (method.parameterCount != 0) continue
        if (CAN_GETTER_TYPES.none { it.isAssignableFrom(method.returnType) }) continue
        runCatching { method.invoke(proxy) }
            .onSuccess { out ->
                answered++
                when (out) {
                    null -> log(canCallLine(method.name, "null"))
                    is Bundle -> {
                        val pairs = bundlePairs(out)
                        pairs.forEach { (k, v) -> if (seen.add("$k=$v")) log(canPushLine(k, v)) }
                        pairs.forEach { (k, v) -> onValue(k, v) }
                        log(canCallLine(method.name, "bundle keys=${pairs.size}"))
                    }
                    is ByteArray -> log(canCallLine(method.name, hexFrame(out)))
                    else -> {
                        log(canCallLine(method.name, out.toString()))
                        onValue(method.name, out.toString())
                    }
                }
            }
            .onFailure {
                failed++
                log(canCallErrLine(method.name, it.cause ?: it))
            }
    }
    log(canLayerLine("poll", if (answered > 0) "ok" else if (failed > 0) "err" else "empty"))
}
