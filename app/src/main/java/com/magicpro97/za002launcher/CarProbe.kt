package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.ClimateState
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.data.logChunkName
import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.hcn.autocan.aidl.ICustomDataCallBack
import com.hcn.autocan.aidl.ICustomDataServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import io.ktor.http.HttpMethod
import java.net.DatagramSocket
import java.io.FileInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A Settings value is cut at this many chars; a long blob is not worth the log line. */
internal const val PROBE_VALUE_MAX = 64

/** Settings keys longer than this are dropped from the full dump; none of them name a car signal. */
internal const val PROBE_KEY_MAX = 64

/** A raw AIDL frame is logged as at most this many hex chars, then `...`. */
internal const val PROBE_FRAME_MAX = 1024

/** The one property dump per chunk can be large; the log line stays readable at this cap. */
internal const val PROBE_PROP_MAX = 4096

/** The method list of one vendor interface is logged once, cut here so a big AIDL stays one line. */
internal const val PROBE_METHODS_MAX = 2048

/** Property prefixes worth reading off this unit: vendor/sys persistence and init service state. */
internal val PROBE_PROP_PREFIXES = listOf("persist.vendor.", "persist.sys.", "init.svc.")

/** `content://settings/<namespace>` names, in the order they are dumped. */
internal val PROBE_NAMESPACES = listOf("system", "global", "secure")

/** The chunk roll also needs a timer: with no Settings change nothing else fires for 15 minutes. */
private const val TICK_MS = 60_000L

/** Keys whose value changed (or appeared) since [before]; equal values are not logged twice. */
internal fun settingsDelta(before: Map<String, String>, after: Map<String, String>): Map<String, String> =
    after.filter { (key, value) -> before[key] != value }

/** One Settings line: namespace, key, value, value cut at [PROBE_VALUE_MAX]. */
internal fun probeSettingsLine(namespace: String, key: String, value: String): String =
    "settings ns=$namespace key=${key.take(PROBE_KEY_MAX)} value=${value.take(PROBE_VALUE_MAX)}"

/** The per-chunk header: which build wrote it and when the unit booted, to line the log up. */
internal fun probeHeaderLine(version: String, bootIso: String): String =
    "chunk begin version=$version boot=$bootIso"

/** One AIDL frame: kind, real length, ms since the previous frame (so an idle cadence is visible). */
internal fun probeFrameLine(kind: String, length: Int, sinceMs: Long, data: String): String =
    "frame kind=$kind len=$length sinceMs=$sinceMs data=${data.take(PROBE_FRAME_MAX)}"

/** Hex of a byte frame, cut at [PROBE_FRAME_MAX] chars when the frame is long. */
internal fun hexFrame(bytes: ByteArray): String {
    val keep = minOf(bytes.size, PROBE_FRAME_MAX / 2)
    val hex = buildString(keep * 2) {
        for (i in 0 until keep) append("%02x".format(bytes[i]))
    }
    return if (bytes.size > keep) "$hex..." else hex
}

/** The transport the app's own process sees; no active network at all is `none`. */
internal fun appNetLine(wifi: Boolean, cellular: Boolean): String =
    "app net=" + when {
        wifi -> "wifi"
        cellular -> "mobile"
        else -> "none"
    }

/** One real HTTP attempt from inside the app, so the card's own path is what gets measured. */
internal fun appHttpLine(status: Int, latencyMs: Long): String =
    "app http status=$status latencyMs=$latencyMs"

/**
 * The kernel gid Android adds to a process whose package holds `INTERNET`. `checkPermission=granted`
 * and "has gid 3003" are two different facts: the gid is copied from the package config at fork time,
 * so a uid the platform granted the permission after the process started has no such gid and every
 * `socket()` comes back EPERM. That is the unit's own case, and only a process restart re-reads it.
 */
internal const val AID_INET = 3003

/** The `Groups:` value of /proc/<pid>/status, or null when the file has no such line. */
internal fun parseGroups(status: String?): String? = status.orEmpty().lineSequence()
    .firstOrNull { it.startsWith("Groups:") }
    ?.removePrefix("Groups:")
    ?.trim()

/** True when the process's supplementary groups include [AID_INET]. */
internal fun hasAidInet(groups: String?): Boolean =
    groups.orEmpty().split(Regex("\\s+")).any { it == AID_INET.toString() }

/**
 * What the `net=` field says. No [AID_INET] gid beats everything else: the socket is refused before
 * any transport is consulted. With the gid, an EPERM on a plain TCP connect is the ROM's own filter;
 * any other failure is an ordinary network error and the real transport stands.
 */
internal fun netLabel(transport: String, aidInet: Boolean, tcp: String): String = when {
    !aidInet -> "no_aid_inet"
    tcp.lowercase().contains("eperm") -> "rom_firewall"
    else -> transport
}

/** The app's own gid check, read off /proc/self/status; a missing file reads as no gid (safe side). */
internal fun aidInet(): Boolean = hasAidInet(
    runCatching { java.io.File("/proc/self/status").readText() }.getOrNull().let(::parseGroups),
)

/**
 * The app's own network standing: its uid, whether the INTERNET permission is granted to it, whether
 * the process holds gid [AID_INET], the `net=` verdict ([netLabel]), its raw group list, one DNS
 * lookup and one TCP connect. `inet=denied` is the permission; `aid_inet=no` under a granted
 * permission is the process/gid mismatch and is what `net=no_aid_inet` reports.
 */
internal fun netDiagLine(
    uid: Int,
    inet: Boolean,
    net: String,
    groups: String,
    aidInet: Boolean,
    dns: String,
    tcp: String,
): String =
    "netdiag uid=$uid inet=${if (inet) "granted" else "denied"} " +
        "aid_inet=${if (aidInet) "yes" else "no"} net=$net groups=$groups dns=$dns tcp=$tcp"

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

/** One tap that can open another app: the component and the route inside the launcher. */
internal fun paneTapLine(pkg: String?, act: String?, path: String): String =
    "pane tap ${if (pkg == null) "none" else "$pkg/$act"} path=$path"

/** The failed attempt: exception class, message and the URL it asked, cut at 120 chars. */
internal fun appHttpFailLine(error: Throwable, url: String): String =
    "app http failed ${error.javaClass.name}: ${error.message} url=${url.take(120)}"

/** What the location manager actually offered, written before any fix is attempted. */
internal fun weatherPermLine(
    coarse: Boolean,
    fine: Boolean,
    providers: String,
    locationEnabled: Boolean,
): String =
    "weather perm coarse=$coarse fine=$fine providersAllowed=$providers " +
        "locationEnabled=${if (locationEnabled) 1 else 0}"

/** One good fetch: which source the coordinates came from and how long the whole call took. */
internal fun weatherOkLine(city: String, temp: String, source: String, latencyMs: Long): String =
    "weather ok city=$city temp=$temp source=$source latencyMs=$latencyMs"

/** The failed fetch: exception class, message and the URL it asked, cut at 120 chars. */
internal fun weatherFailLine(error: Throwable, url: String): String =
    "weather failed ${error.javaClass.name}: ${error.message} url=${url.take(120)}"

/** How one weather call failed: the ROM's per-uid socket denial, a network error, or anything else. */
internal enum class WeatherError { EPERM, NETWORK, OTHER }

/**
 * The failure's own kind, from the text the HTTP wrapper and the log carry. `EPERM` / `Operation not
 * permitted` is the ROM's kernel-level socket refusal for this uid: no retry can fix it, so the card
 * goes offline at once. An IO/DNS/timeout is a network that may come back, so the card keeps trying.
 */
internal fun weatherError(text: String): WeatherError {
    val t = text.lowercase()
    return when {
        t.contains("eperm") || t.contains("operation not permitted") -> WeatherError.EPERM
        t.contains("unknownhost") || t.contains("sockettimeout") || t.contains("connectexception") ||
            t.contains("socketexception") || t.contains("ioexception") -> WeatherError.NETWORK
        else -> WeatherError.OTHER
    }
}

/** [weatherError] for a thrown exception: its class and message are the text the log would carry. */
internal fun weatherError(error: Throwable): WeatherError =
    weatherError("${error.javaClass.name}: ${error.message}")

/** The app's own uid was denied a socket by the ROM; one line per chunk, not one per retry. */
internal fun weatherOfflineLine(uid: Int, noGid: Boolean = false): String =
    if (noGid) "weather net=no_aid_inet uid=$uid" else "weather net=eperm uid=$uid"

/** The transports a per-uid firewall would have to deny together; each step says what it did. */
internal fun transportLine(tcp443: String, tcp80: String, dns: String, http: String): String =
    "weather transport tcp443=${tcp443.take(120)} tcp80=${tcp80.take(120)} " +
        "dns=${dns.take(120)} http=${http.take(120)}"

/** True when every transport failed the same way: this uid has no usable socket at all. */
internal fun allTransportsEperm(results: List<String>): Boolean =
    results.isNotEmpty() && results.all { it.lowercase().contains("eperm") }

/** How old a cached reading is, in the card's own words. */
internal fun cacheNote(ageMs: Long): String = when {
    ageMs < 120_000L -> "vừa xong"
    ageMs < 3_600_000L -> "${ageMs / 60_000L} phút trước"
    ageMs < 24 * 3_600_000L -> "${ageMs / 3_600_000L} giờ trước"
    else -> "${ageMs / (24 * 3_600_000L)} ngày trước"
}

/** What this build can do with windows, measured once at start instead of assumed. */
internal fun paneFeatureLine(freeform: Boolean, secondaryDisplays: Boolean): String =
    "pane features freeform=$freeform secondaryDisplays=$secondaryDisplays embed=removed:" +
        "ActivityView.StateCallback is an abstract class a Proxy cannot implement"

/**
 * Every open of another app, one line: which app, which route inside the launcher, whether the
 * start call threw, and for a vendor package what the activity resolves to and whether it is
 * exported. A failure carries the exception class and message verbatim.
 */
/** After a minute with no CAN frame: how many vendor services exist and how many answered a bind. */
internal fun canSilentLine(services: Int, bound: Int): String =
    "can silent services=$services bound=$bound"

/**
 * The per-channel verdict once a minute: which door the launcher knocked on, what each answered.
 * The unit's own case is `frames=0` with every door shut, which is a different problem from a dead
 * binder or a firewall and must not be read as one.
 */
internal fun canChannelsLine(
    frames: Int,
    speed: Int?,
    gear: Int?,
    airPushes: Int,
    serial: String?,
): String =
    "can channels frames=$frames settings_speed=${speed ?: "unset"} " +
        "settings_gear=${gear ?: "unset"} air_pushes=$airPushes " +
        "serial=${serial ?: "not-probed"}"

/** `groups=3003 9997 aid_inet=yes service=…`: the gid list at bind time, for the socket verdict. */
internal fun procGroupsLine(service: String): String {
    val groups = runCatching { java.io.File("/proc/self/status").readText() }.getOrNull()
        .let(::parseGroups)
    return "can bind groups=${groups ?: "none"} aid_inet=${if (hasAidInet(groups)) "yes" else "no"} " +
        "service=$service"
}

/** The climate fields the car pane prints; a vendor method name or pushed key picks one. */
internal enum class CanField { AC, FAN, FLOW, LEFT, RIGHT }

/**
 * The vendor's own spellings, lower-cased with `_ - / .` dropped, matched by `contains` so a whole
 * method name (`getLeftTemp`) or key (`car_ac_on`) is recognised without a word boundary. Longest
 * names first: `wind_level` must land on FAN before `flow` sees anything.
 */
private val CAN_FIELD_NAMES = linkedMapOf(
    CanField.LEFT to listOf("lefttemp"),
    CanField.RIGHT to listOf("righttemp"),
    CanField.FAN to listOf("windlevel", "fanlevel", "fan"),
    CanField.FLOW to listOf("windmode", "windflow", "airflow", "flow"),
    CanField.AC to listOf("acstate", "acpower", "acswitch", "aircon", "ac"),
)

/** Which climate field a name names, or null when it is not a climate key at all. */
internal fun canField(name: String): CanField? {
    val normalized = name.lowercase().filter { it.isLetterOrDigit() }
    return CAN_FIELD_NAMES.entries
        .firstOrNull { (_, words) -> words.any { normalized.contains(it) } }?.key
}

/** One field read: the same state with that field set, or the state unchanged when unparsable. */
internal fun applyCanField(state: ClimateState, field: CanField, value: String): ClimateState {
    val v = value.trim()
    return when (field) {
        CanField.AC -> state.copy(
            acOn = when (v.lowercase()) {
                "1", "true", "on", "open" -> true
                "0", "false", "off", "close" -> false
                else -> return state
            },
        )
        CanField.FAN -> state.copy(fanLevel = v.toIntOrNull() ?: return state)
        CanField.FLOW -> state.copy(airFlow = v.toIntOrNull() ?: return state)
        CanField.LEFT -> state.copy(leftTemp = tempValue(v) ?: return state)
        CanField.RIGHT -> state.copy(rightTemp = tempValue(v) ?: return state)
    }
}

/** A temperature as the pane prints it: one decimal when it is a number, the text alone otherwise. */
private fun tempValue(v: String): String? = v.toDoubleOrNull()
    ?.let { String.format(java.util.Locale.US, "%.1f", it) }
    ?: v.takeIf { it.isNotEmpty() }?.take(PROBE_VALUE_MAX)

/** One `k=v` pair split on `;` `|` `,` or whitespace; a frame with no `=` yields nothing. */
internal fun pushPairs(text: String): List<Pair<String, String>> = text
    .split(Regex("[;|,\\s]+"))
    .mapNotNull { part ->
        val eq = part.indexOf('=')
        if (eq <= 0) null else part.substring(0, eq) to part.substring(eq + 1)
    }

/** Pushed bytes as `k=v` pairs only when they are printable ASCII; a binary frame is hex alone. */
internal fun printablePairs(bytes: ByteArray): List<Pair<String, String>> =
    if (bytes.all { it.toInt() in 32..126 || it.toInt() == 9 || it.toInt() == 10 || it.toInt() == 13 }) {
        pushPairs(String(bytes, Charsets.UTF_8))
    } else {
        emptyList()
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

/** One source layer's verdict: the order push > poll > settings > mcu is what decides a value. */
internal fun canLayerLine(layer: String, result: String): String = "can layer=$layer result=$result"

/** Value from a Bundle the vendor handed back: key and its `toString`, keys sorted for a stable log. */
@Suppress("DEPRECATION")
internal fun bundlePairs(bundle: Bundle): List<Pair<String, String>> = bundle.keySet()
    .sorted()
    .map { key -> key to runCatching { bundle.get(key)?.toString().orEmpty() }.getOrDefault("") }

/** Return types the poll reads once; anything else (void, an interface, a parcelable) is skipped. */
private val CAN_GETTER_TYPES = listOf<Class<*>>(
    Int::class.javaPrimitiveType!!,
    Long::class.javaPrimitiveType!!,
    Boolean::class.javaPrimitiveType!!,
    Float::class.javaPrimitiveType!!,
    Double::class.javaPrimitiveType!!,
    String::class.java,
    Bundle::class.java,
    ByteArray::class.java,
)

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

/** The vendor's own proxy built on [binder], when its APK ships that class on this build. */
private fun vendorProxy(context: Context, binder: IBinder, iface: String): Any? = runCatching {
    val loader = context.createPackageContext(AUTOCAN_PACKAGE, 0).classLoader
    val cls = Class.forName("$iface\$Stub\$Proxy", false, loader)
    cls.getDeclaredConstructor(IBinder::class.java).newInstance(binder)
}.getOrNull()


internal fun openLine(
    pkg: String,
    act: String,
    from: String,
    launch: String,
    resolve: String?,
    exported: Boolean?,
): String =
    "open $pkg/$act from=$from launch=$launch" +
        (resolve?.let { " resolve=$it" } ?: "") +
        (exported?.let { " exported=$it" } ?: "")

/** Attempt A, the stock launcher's own path: bounds + FLAG_ACTIVITY_NEW_TASK|LAUNCH_ADJACENT. */
internal fun paneStockLine(l: Int, t: Int, r: Int, b: Int): String =
    "pane A stock bounds=$l,$t,$r,$b flags=10001000"

/** Attempt B: the old path, which also names the @hide freeform windowing mode. */
internal fun paneLaunchLine(l: Int, t: Int, r: Int, b: Int, reflection: String, reason: String?): String =
    "pane B freeform-mode bounds=$l,$t,$r,$b reflection=$reflection" +
        (reason?.let { " reason=$it" } ?: "")

/** 1.5 s after an attempt: still focused means the app sits in a window, not full screen. */
internal fun paneAttemptLine(stage: String, focused: Boolean): String =
    "pane $stage ${if (focused) "ok" else "fullscreen"}"

/** The full-screen launch, with the reason it could not be a pane on this unit. */
internal fun paneFallbackLine(why: String): String = "pane fallback fullscreen why=$why"

/** The route one pane launch took, its rect and, behind `why`, the reason or the @hide verdict. */
internal fun paneModeLine(mode: String, why: String, l: Int, t: Int, r: Int, b: Int): String =
    "pane mode=$mode why=$why rect=$l,$t,$r,$b"

/**
 * The vendor window-service broadcast HLauncher's Workspace sends around a pane: `start` before the
 * activity starts, `move` once it is up, `stop` when the launcher comes back with no pane left.
 */
internal fun paneBcastLine(step: String): String = "pane bcast $step"

/** 1.2 s after a pane start the launcher still has focus, so the window never came up. */
internal fun paneNofocusLine(from: String, attempt: Int): String = "pane nofocus try=$attempt from=$from"

/** The network the app is handed (`active`), its caps, and whether a raw socket binds to it. */
internal fun netApiLine(active: String, caps: String, bindOk: Boolean): String =
    "net api active=$active caps=$caps bindok=$bindOk"

/** A requested INTERNET network: the handle handed back, or that none arrived inside the timeout. */
internal fun netReqLine(handle: Long?): String =
    if (handle == null) "net req onUnavailable" else "net req onAvailable=$handle"

/** Every network the unit reports (id, type, state) plus the app uid's received bytes. */
internal fun netInfoLine(nets: String, uidRx: Long): String = "net info nets=$nets uidRxBytes=$uidRx"

/** Read-only dump of the settings a vendor ROM uses to keep one uid off the network. */
internal fun netSettingsLine(values: Map<String, String>): String =
    "net settings " + NET_BLOCK_SETTINGS.joinToString(" ") { "$it=${values[it]?.ifEmpty { "unset" } ?: "unset"}" }

/** One weather call over the network it was bound to (`bind`) or the default one (`direct`). */
internal fun weatherViaLine(via: String, temp: String): String = "weather via=$via ok=$temp"

/** The same call failed: which transport it went over, and the exception verbatim. */
internal fun weatherViaFailLine(via: String, error: Throwable): String =
    "weather via=$via failed ${error.javaClass.name}: ${error.message}"

/** One property line as `key=value`, from either `key=value` or `getprop`'s `[key]: [value]`. */
internal fun propLine(raw: String): String? {
    val line = raw.trim()
    if (line.startsWith("[")) {
        val split = line.indexOf("]: [")
        if (split <= 1 || !line.endsWith("]")) return null
        return line.substring(1, split) + "=" + line.substring(split + 4, line.length - 1)
    }
    val eq = line.indexOf('=')
    return if (eq > 0) line else null
}

/** Only the property lines whose key starts with one of [PROBE_PROP_PREFIXES]. */
internal fun selectProps(dump: String?): List<String> = dump.orEmpty().lineSequence()
    .mapNotNull { propLine(it) }
    .filter { prop -> PROBE_PROP_PREFIXES.any { prop.startsWith(it) } }
    .toList()

/** `*can*` properties from `hcn*`, `persist.sys.can*` or `ro.*` (raw getprop, not pre-filtered by [selectProps]). */
internal fun selectCarProps(dump: String?): List<String> = dump.orEmpty().lineSequence()
    .mapNotNull { propLine(it) }
    .filter { line ->
        val key = line.substringBefore('=')
        key.contains("can", ignoreCase = true) &&
            (key.startsWith("hcn") || key.startsWith("persist.sys.can") || key.startsWith("ro."))
    }
    .toList()

/**
 * Records everything the launcher can read off the car into the AppLog, as `tag=carprobe` lines:
 *
 * - a full dump of Settings.System/Global/Secure once per 15-minute chunk, then one line per key
 *   whose value changed, from three [ContentObserver]s (no polling, no repeated values);
 * - the `persist.vendor.*`, `persist.sys.*` and `init.svc.*` properties once per chunk, through
 *   `android.os.SystemProperties` by reflection; a hidden-API refusal is logged once with the exact
 *   exception class and never retried;
 * - every AutoCan `ICustomDataServices` frame (byte as hex + length, string cut) with the gap since
 *   the previous frame, so the bus cadence shows even when nobody touches anything;
 * - the climate state from the existing `IAirCtrlServices` binding, one line per change.
 *
 * A chunk header carries the app version and the boot time. Nothing here writes to the car.
 *
 * ponytail: one handler thread and one 60 s tick (chunk roll only); Settings diffs are the observers'
 * job. Move the dumps to a worker queue if a ROM ever notifies per key on thousands of keys.
 */
class CarProbe(
    context: Context,
    private val appLog: AppLog,
    private val http: Http,
    private val carSignals: CarSignals,
) {

    private val appContext = context.applicationContext
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Last dump per namespace, so only changed values are written. */
    private val lastDump = HashMap<String, Map<String, String>>()

    private var chunk: String? = null
    private var started = false
    private var appLinkProbed = false
    private var propError: String? = null
    @Volatile private var dataBound = false
    @Volatile private var dataService: ICustomDataServices? = null
    @Volatile private var lastFrameAt = 0L
    private var climateJob: Job? = null
    @Volatile private var frames = 0
    @Volatile private var canServices = 0
    @Volatile private var canBound = 0
    @Volatile private var stopped = false

    /** Pushes the vendor's AIR callback actually delivered; 0 means it never fired, not "no AC". */
    @Volatile private var airPushes = 0

    /** `/dev/ttyS2` open result: the raw bus is the one channel a root/system uid could add. */
    @Volatile private var serialError: String? = null

    /** Distinct `key=value` pushes already logged, so one value is not written on every frame. */
    private val pushed = java.util.Collections.synchronizedSet(HashSet<String>())
    private val frameLock = Any()
    @Volatile private var pushCount = 0
    private var lastPushCount = 0

    private val tick = object : Runnable {
        override fun run() {
            ensureChunk()
            // Heartbeat once a minute: frames seen, the vendor's own speed mirror and a verdict per
            // channel, so a silent bus and an idle bus are told apart without waiting for a change.
            log("can frames=$frames sys_speed=${readCarSpeed() ?: "unset"}")
            log(canChannelsLine(frames, readCarSpeed(), readCarGear(), airPushes, serialError))
            // The push layer's verdict changes only when a new key arrives; say it once at the change.
            if (pushCount != lastPushCount) {
                lastPushCount = pushCount
                log(canLayerLine("push", "ok"))
            }
            handler?.postDelayed(this, TICK_MS)
        }
    }

    private var observer: ContentObserver? = null

    private val dataCallback = object : ICustomDataCallBack.Stub() {
        override fun CallBackDatatEventByte(value: ByteArray?) {
            val bytes = value ?: return
            // First eight bytes are the head of the frame; the cadence shows on the `frame` line.
            log("can cb bytes=${bytes.size} first=${hexFrame(bytes).take(16)}")
            frame("byte", bytes.size, hexFrame(bytes))
            printablePairs(bytes).forEach { (key, value) -> pushValue(key, value) }
        }

        override fun CallBackDatatEventString(value: String?) {
            val text = value ?: return
            frame("string", text.length, text.take(PROBE_VALUE_MAX))
            pushPairs(text).forEach { (key, value) -> pushValue(key, value) }
        }
    }

    private val dataConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            // The vendor's CanService picks the binder from the Intent action; a wrong interface
            // arrives as a live binder of another type and every method call on it throws from the
            // platform. Check the descriptor and skip, then let nothing escape this callback: it runs
            // on the main looper, so an uncaught exception is a process crash.
            try {
                val b = binder
                val descriptor = runCatching { b?.interfaceDescriptor }.getOrNull().orEmpty()
                log("can action bind ok descriptor=${descriptor.ifBlank { "none" }}")
                if (b == null || !binderMatches(b, DATA_IFACE, ::log)) return
                val remote = ICustomDataServices.Stub.asInterface(b)
                if (remote == null) {
                    log("data service: binder is not ICustomDataServices")
                    return
                }
                binderCall("registerDataCallBack", ::log) {
                    remote.registerDataCallBack(dataCallback)
                    dataService = remote
                    log("data service bound, callback registered")
                }
                // The AIDL this build holds is a copy; the unit's own proxy is read here so a getter
                // this file never declared still gets called and logged.
                handler?.post {
                    inspectBinder(appContext, b, DATA_IFACE, remote, ::log) { key, value ->
                        carSignals.absorbCan(key, value, RANK_POLL)
                    }
                }
            } catch (e: Exception) {
                log(binderCallLine("data onServiceConnected", e))
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            dataService = null
            log("data service disconnected")
        }
    }

    /**
     * The second source. AutoCan's decoders write the bus values into Settings.System
     * (`Settings$System.putInt`, e.g. RaiseChery5XDomesticDataDecoder writing `car_speed_value`),
     * so one observer reports every change without polling and the value is readable by any app.
     */
    private var carObserver: ContentObserver? = null

    fun start() {
        if (started) return
        started = true
        val probeThread = HandlerThread("carprobe").apply { start() }
        val probeHandler = Handler(probeThread.looper)
        thread = probeThread
        handler = probeHandler
        val nsObserver = object : ContentObserver(probeHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                runCatching {
                    ensureChunk()
                    val changed = uri?.lastPathSegment?.takeIf { it in PROBE_NAMESPACES }
                    if (changed == null) {
                        PROBE_NAMESPACES.forEach { writeDelta(it) }
                    } else {
                        writeDelta(changed)
                    }
                }.onFailure { log("observer failed ${it.javaClass.simpleName}: ${it.message}") }
            }
        }
        val sysCarObserver = object : ContentObserver(probeHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val key = uri?.lastPathSegment ?: return
                val value = runCatching { Settings.System.getString(appContext.contentResolver, key) }.getOrNull()
                log("can sys $key=${value ?: "unset"}")
            }
        }
        observer = nsObserver
        carObserver = sysCarObserver
        probeHandler.post {
            runCatching {
                ensureChunk()
                PROBE_NAMESPACES.forEach {
                    appContext.contentResolver.registerContentObserver(
                        Uri.parse("content://${Settings.AUTHORITY}/$it"),
                        true,
                        nsObserver,
                    )
                }
                // One observer per mirrored car key: AutoCan writes them into Settings.System.
                CAR_SYS_KEYS.forEach { key ->
                    try {
                        appContext.contentResolver.registerContentObserver(
                            Settings.System.getUriFor(key), false, sysCarObserver,
                        )
                    } catch (_: Throwable) {}
                }
                bindDataService()
                logDecoder()
                probeSerialPort()
            }.onFailure { log("probe start failed ${it.javaClass.simpleName}: ${it.message}") }
            probeHandler.postDelayed(tick, TICK_MS)
        }
        probeHandler.postDelayed(silentCheck, CAN_SILENT_MS)
        discoverCan()
        climateJob = scope.launch {
            var initial = true
            carSignals.climate.collect { climate ->
                // StateFlow replays its initial value immediately on subscribe; don't count that as a push.
                if (initial) {
                    initial = false
                } else {
                    airPushes++
                }
                log(
                    "climate ac=${climate.acOn} left=${climate.leftTemp} right=${climate.rightTemp} " +
                        "fan=${climate.fanLevel} flow=${climate.airFlow}",
                )
            }
        }
    }

    fun stop() {
        stopped = true
        scope.cancel()
        observer?.let { obs ->
            try { appContext.contentResolver.unregisterContentObserver(obs) } catch (_: Throwable) {}
        }
        carObserver?.let { obs ->
            try { appContext.contentResolver.unregisterContentObserver(obs) } catch (_: Throwable) {}
        }
        observer = null
        carObserver = null
        handler?.removeCallbacksAndMessages(null)
        handler = null
        try {
            dataService?.unRegisterDataCallBack(dataCallback)
            if (dataBound) appContext.unbindService(dataConnection)
        } catch (_: Throwable) {}
        dataBound = false
        dataService = null
        synchronized(pushed) { pushed.clear() }
        lastDump.clear()
        thread?.quitSafely()
        thread = null
    }

    /** New 15-minute chunk: header, a full dump of all three namespaces and the property dump. */
    private fun ensureChunk() {
        val name = logChunkName(Instant.now())
        if (name == chunk) return
        chunk = name
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
        log(probeHeaderLine(BuildConfig.VERSION_NAME, DateTimeFormatter.ISO_INSTANT.format(boot)))
        if (!appLinkProbed) {
            appLinkProbed = true
            probeAppLink()
        }
        PROBE_NAMESPACES.forEach { dumpAll(it) }
        dumpProps()
    }

    /**
     * Once per process, into the first chunk: which transport the app sees and one real request
     * through its own HTTP stack (the weather card's own endpoint). The request runs on [scope]
     * with an 8 s timeout, so a hung DNS never delays the start.
     */
    private fun probeAppLink() {
        val caps = runCatching {
            val manager = appContext.getSystemService(ConnectivityManager::class.java)
            manager?.getNetworkCapabilities(manager.activeNetwork)
        }.getOrNull()
        log(
            appNetLine(
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
            ),
        )
        scope.launch {
            log(appContext.netDiag())
            log(appContext.netDiag2(http))
            log(appContext.netInfo())
            log(netSettingsLine(appContext.netSettings()))
            val started = SystemClock.elapsedRealtime()
            val reply = http.call(APP_PROBE_URL, log = ::log)
            if (reply.failure != null) {
                // The reason a card keeps its cache, in the log: no network, DNS, a 4xx, malformed JSON.
                log(appHttpFailLine(IOException(reply.failure), APP_PROBE_URL))
                log(appContext.netDiag())
                log(appContext.netDiag2(http))
            } else {
                log(appHttpLine(reply.status, SystemClock.elapsedRealtime() - started))
            }
        }
    }

    /** Write every key/value of one namespace and remember it as the diff base. */
    private fun dumpAll(namespace: String) {
        val dump = readNamespace(namespace)
        lastDump[namespace] = dump
        dump.entries
            .filter { it.key.length <= PROBE_KEY_MAX }
            .forEach { (key, value) -> log(probeSettingsLine(namespace, key, value)) }
    }

    /** Write only the keys that changed since the last read of this namespace. */
    private fun writeDelta(namespace: String) {
        val dump = readNamespace(namespace)
        val before = lastDump[namespace].orEmpty()
        lastDump[namespace] = dump
        settingsDelta(before, dump).forEach { (key, value) ->
            log(probeSettingsLine(namespace, key, value))
        }
    }

    /** The namespace's own `name`/`value` rows; empty when the provider refuses or is empty. */
    private fun readNamespace(namespace: String): Map<String, String> = try {
        val uri = when (namespace) {
            "system" -> Settings.System.CONTENT_URI
            "global" -> Settings.Global.CONTENT_URI
            else -> Settings.Secure.CONTENT_URI
        }
        val values = LinkedHashMap<String, String>()
        appContext.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0) ?: continue
                values[name] = cursor.getString(1).orEmpty()
            }
        }
        values
    } catch (e: Exception) {
        // A refused or broken provider must not take the probe thread down with it.
        log("settings ns=$namespace unreadable ${e.javaClass.simpleName}: ${e.message}")
        emptyMap()
    }

    /**
     * One property dump per chunk. Reflection on `SystemProperties.get()` is tried first (it is the
     * vendor's own view); a build that dropped the no-arg method from the hidden API is reported by
     * its exact exception once, then `getprop` is used so the properties still land in the log.
     */
    private fun dumpProps() {
        val viaReflection = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get").invoke(null) as String
        }
        val text = viaReflection.getOrElse { error ->
            if (propError == null) {
                propError = "${error.javaClass.name}: ${error.message}"
                log("props unavailable $propError")
            }
            runCatching {
                val process = Runtime.getRuntime().exec("getprop")
                val output = process.inputStream.bufferedReader().use { it.readText() }
                process.waitFor()
                output
            }.getOrElse {
                log("getprop failed ${it.javaClass.simpleName}: ${it.message}")
                return
            }
        }
        selectProps(text).forEach { log("prop ${it.take(PROBE_PROP_MAX)}") }
    }

    /** One minute with no frame: say how many vendor services were found and how many answered. */
    private val silentCheck = Runnable {
        if (frames == 0) log(canSilentLine(canServices, canBound))
    }

    /**
     * One-shot CAN discovery, because the bind that was made answered but never delivered a frame:
     * every service of every vendor package is logged and bound once (2 s each, then unbound), and
     * the two other places this unit could mirror car values are read - Settings keys `car_*` /
     * `hcn_*` and `*can*` properties. Runs on its own thread; bindService callbacks land on the main
     * looper, so the wait is a latch and nothing here blocks the UI. No exception escapes.
     */
    private fun discoverCan() {
        Thread({
            runCatching {
                val services = vendorServices()
                services.forEach { log("can svc ${it.packageName}/${it.className}") }
                canServices = services.size
                canBound = services.count { !stopped && probeBind(it) }
                if (stopped) return@runCatching
                logCarSettings()
                logCarProps()
                log("can discovery services=$canServices bound=$canBound")
            }.onFailure { log("can discovery failed ${it.javaClass.name}: ${it.message}") }
        }, "can-discovery").start()
    }

    /** Every service of a vendor package; the packages are matched by prefix, not guessed by name. */
    private fun vendorServices(): List<ComponentName> {
        val packages = runCatching {
            appContext.packageManager.getInstalledPackages(PackageManager.GET_SERVICES)
        }.getOrElse { emptyList() }
        return packages
            .filter { info -> CAN_VENDOR_PREFIXES.any { info.packageName.startsWith(it) } }
            .flatMap { info ->
                info.services.orEmpty().map { ComponentName(info.packageName, it.name) }
            }
    }

    /** One bind, 2 s at most, descriptor read then unbound: what answers on this unit, and how. */
    private fun probeBind(component: ComponentName): Boolean {
        log(procGroupsLine(component.flattenToShortString()))
        val latch = CountDownLatch(1)
        var descriptor = "none"
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                descriptor = runCatching { binder?.interfaceDescriptor }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: "none"
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        val bound = runCatching {
            appContext.bindService(
                Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE,
            )
        }.getOrElse { e ->
            log("can bind ${component.className} fail=${e.javaClass.name}: ${e.message}")
            return false
        }
        if (!bound) {
            log("can bind ${component.className} fail=bindService returned false")
            return false
        }
        val answered = runCatching { latch.await(CAN_BIND_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        try { appContext.unbindService(connection) } catch (_: Throwable) {}
        log(
            if (answered) "can bind ${component.className} ok descriptor=$descriptor"
            else "can bind ${component.className} fail=no callback in ${CAN_BIND_MS}ms",
        )
        return answered
    }

    /** Settings keys this unit could mirror car values in, read-only, first 30 that match. */
    private fun logCarSettings() {
        val all = readNamespace("global") + readNamespace("system")
        val wanted = all.entries
            .filter { (key, _) -> key.startsWith("car_") || key.startsWith("hcn_") }
            .take(PROBE_CAN_KEYS)
        wanted.forEach { log("can settings ${it.key}=${it.value.take(PROBE_VALUE_MAX)}") }
        if (wanted.isEmpty()) log("can settings none")
        log(canLayerLine("settings", if (wanted.isEmpty()) "empty" else "ok"))
    }

    /** `*can*` properties from either a `ro.`/`persist.sys.` prefix or an `hcn` package: read-only. */
    private fun logCarProps() {
        val text = runCatching {
            val process = Runtime.getRuntime().exec("getprop")
            process.inputStream.bufferedReader().use { it.readText() }.also { process.waitFor() }
        }.getOrNull() ?: return
        selectCarProps(text)
            .take(PROBE_CAN_KEYS)
            .forEach { log("can prop ${it.take(PROBE_PROP_MAX)}") }
    }

    /** Bind AutoCan's data binder; the action is what CanService.onBind reads to pick it. */
    private fun bindDataService() {
        val intent = Intent(DATA_CTRL_ACTION)
            .setComponent(ComponentName(AUTOCAN_PACKAGE, AUTOCAN_SERVICE))
        if (appContext.packageManager.resolveService(intent, 0) == null) {
            log("data service: no $AUTOCAN_SERVICE on this build")
            return
        }
        log(procGroupsLine("$AUTOCAN_PACKAGE/$AUTOCAN_SERVICE"))
        dataBound = runCatching {
            appContext.bindService(intent, dataConnection, Context.BIND_AUTO_CREATE)
        }.getOrElse {
            log("data service bind refused ${it.javaClass.simpleName}: ${it.message}")
            false
        }
    }

    /**
     * Which vendor decoder this unit's own settings select, so a later log line names it instead of
     * a guess. `hcnhw/can_type_settings` is the bus type, `hcnhw/car_model_settings` the car model
     * (13811 = VF3); the class is only looked up in the vendor's own ClassLoader - never
     * instantiated, never called. When the lookup fails its exact class+message is logged, because
     * `present=false` alone cannot tell a missing class from a broken dex.
     */
    private fun logDecoder() {
        val resolver = appContext.contentResolver
        val type = runCatching {
            Settings.System.getString(resolver, "hcnhw/can_type_settings")
        }.getOrNull().orEmpty()
        val model = runCatching {
            Settings.System.getString(resolver, "hcnhw/car_model_settings")
        }.getOrNull().orEmpty()
        val name = vendorDecoder(type, model)
        var error = "no mapping for type/model"
        val present = name != null && runCatching {
            val loader = appContext.createPackageContext(AUTOCAN_PACKAGE, 0).classLoader
            Class.forName(name, false, loader)
        }.onFailure { error = "${it.javaClass.name}: ${it.message}" }.isSuccess
        log(
            "can decoder=${if (present) name else "none"} type=${type.ifEmpty { "unset" }} " +
                "model=${model.ifEmpty { "unset" }} err=${if (present) "none" else error}",
        )
    }

    private fun readCarSpeed(): Int? = runCatching {
        Settings.System.getInt(appContext.contentResolver, CAR_SYS_KEYS.first(), Int.MIN_VALUE)
    }.getOrNull()?.takeIf { it != Int.MIN_VALUE }

    private fun readCarGear(): Int? = runCatching {
        Settings.System.getInt(appContext.contentResolver, CAR_SYS_KEYS[1], Int.MIN_VALUE)
    }.getOrNull()?.takeIf { it != Int.MIN_VALUE }

    /**
     * The raw CAN UART, opened read-only and closed at once. An untrusted app is denied the tty's
     * SELinux label on this ROM, and the exact errno is the answer for "can the launcher read the bus
     * itself": no, without system uid.
     */
    private fun probeSerialPort() {
        val path = "/dev/ttyS2"
        serialError = runCatching { FileInputStream(path).use { "ok" } }
            .getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
        log("can serial path=$path read=$serialError")
    }

    /** One pushed key: logged the first time this pair is seen, always fed to the car pane. */
    private fun pushValue(key: String, value: String) {
        val added = synchronized(pushed) {
            if (pushed.size >= PUSH_SEEN_MAX) pushed.clear()
            pushed.add("$key=$value")
        }
        if (added) {
            pushCount++
            log(canPushLine(key, value))
        }
        carSignals.absorbCan(key, value, RANK_PUSH)
    }

    /** One frame line, with the gap since the previous frame so the idle cadence is visible. */
    private fun frame(kind: String, length: Int, data: String) {
        val since = synchronized(frameLock) {
            val now = SystemClock.elapsedRealtime()
            val gap = if (lastFrameAt == 0L) -1L else now - lastFrameAt
            lastFrameAt = now
            frames++
            gap
        }
        log(probeFrameLine(kind, length, since, data))
    }

    /** One carprobe line; a write failure is logcat-only, it must never stop the probe. */
    private fun log(text: String) {
        Log.i(CAR_PROBE, text)
        appLog.writeProbe(text)
    }
}

/** Logcat tag for the probe; the file copy lives in [AppLog] under `tag=carprobe`. */
internal const val CAR_PROBE = "Za002Probe"

/** CanService.onBind hands back the data binder only for this action. */
private const val DATA_CTRL_ACTION = "com.hcn.autocan.action.DATA_CTRL_SERVICE"

/** The two vendor interfaces this unit answers on CanService; named for the proxy lookup. */
internal const val DATA_IFACE = "com.hcn.autocan.aidl.ICustomDataServices"
internal const val AIR_IFACE = "com.hcn.autocan.aidl.IAirCtrlServices"

/**
 * Source order for one climate field: a pushed value beats a polled getter. Settings.System and the
 * MCU service carry speed, gear and battery only - never a climate field - so they rank no climate
 * value. A lower rank never overwrites a higher one for the same field.
 */
internal const val RANK_PUSH = 0
internal const val RANK_POLL = 1

/** Distinct pushed pairs remembered before the set is dropped whole (a noisy bus stays bounded). */
private const val PUSH_SEEN_MAX = 2000

/**
 * Settings.System keys AutoCan's decoders mirror the bus into (`Settings$System.putInt`, see
 * RaiseChery5XDomesticDataDecoder:8189 and CanService:11906): speed first, then gear and averages.
 */
internal val CAR_SYS_KEYS = listOf(
    "car_speed_value", "key_can_gear", "key_can_average_speed", "key_can_speed_unit",
)

/**
 * The decoder the vendor's own CanService picks for a bus type in `hcnhw/can_type_settings` and a
 * car model in `hcnhw/car_model_settings` (`...->VF3...` or 13811 → `CanService:5477` instantiates
 * XZM_VF3_Decoder). Only VF3 is mapped: it is the type and model this unit reports; anything else
 * logs `none` with its own values instead of guessing a class.
 */
internal fun vendorDecoder(type: String, model: String = ""): String? = when {
    type.contains("VF3") || model == "13811" -> "com.hcn.autocan.XZM.VF3.XZM_VF3_Decoder"
    else -> null
}

/** The weather card's own endpoint, asked once at start from the app process itself. */
private const val APP_PROBE_URL =
    "https://api.open-meteo.com/v1/forecast?latitude=16.0544&longitude=108.2022&current=temperature_2m"

/** The name `netdiag` resolves, and the address it opens a TCP handshake to. */
private const val NETDIAG_HOST = "api.open-meteo.com"
private const val NETDIAG_TCP_HOST = "1.1.1.1"
private const val NETDIAG_TCP_MS = 4_000

/** Vendor packages whose services the CAN discovery binds once: the launcher's own car suppliers. */
private val CAN_VENDOR_PREFIXES = listOf(
    "com.hcn.autocan",
    "com.hcn.autofloatwindow",
    "com.hcn.swc",
    "com.hcn.autosetting",
    "com.tmas.",
    "com.rambo.tmas",
    "com.ahzc.",
    "com.autochips.",
    "ivicar.cn.ivicaravm",
)

/** One discovery bind waits this long for onServiceConnected. */
private const val CAN_BIND_MS = 2_000L

/** No CAN frame for this long after start is logged once as `can silent`. */
private const val CAN_SILENT_MS = 60_000L

/** Settings / property keys the discovery logs, capped so a noisy vendor dump cannot flood the file. */
private const val PROBE_CAN_KEYS = 30

/**
 * Measures why this process can or cannot reach the network, for one `netdiag` line: the INTERNET
 * grant held by the app's own uid, the active transport, one DNS lookup and one TCP connect (opened
 * and closed at once, no data). Every step catches its own exception and reports class + message.
 *
 * Blocking: DNS and the connect take up to [NETDIAG_TCP_MS], so call it from an IO coroutine.
 */
internal fun Context.netDiag(): String {
    val uid = Process.myUid()
    val inet = checkPermission(Manifest.permission.INTERNET, Process.myPid(), uid) ==
        PackageManager.PERMISSION_GRANTED
    val caps = runCatching {
        val manager = getSystemService(ConnectivityManager::class.java)
        manager?.getNetworkCapabilities(manager.activeNetwork)
    }.getOrNull()
    val net = when {
        caps == null -> "none"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    val dns = runCatching {
        InetAddress.getByName(NETDIAG_HOST)
        "ok"
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    val tcp = runCatching {
        Socket().use { it.connect(InetSocketAddress(NETDIAG_TCP_HOST, 443), NETDIAG_TCP_MS) }
        "ok"
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    // The gid check comes last so it says nothing about a step that already failed: the groups are
    // the same no matter how DNS or the connect went.
    val groups = runCatching { java.io.File("/proc/self/status").readText() }.getOrNull()
        .let(::parseGroups)
    val gid = hasAidInet(groups)
    return netDiagLine(uid, inet, netLabel(net, gid, tcp), groups ?: "none", gid, dns, tcp)
}

/** `ok`, or the exception that stopped the step, verbatim and short. */
private fun step(block: () -> Unit): String = runCatching { block(); "ok" }
    .getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }

/** One connect to [host]:[port], closed at once: the socket() itself is what a ROM firewall denies. */
private fun tcpTo(host: String, port: Int): String = step {
    Socket().use { it.connect(InetSocketAddress(host, port), NETDIAG_TCP_MS) }
}

/**
 * The second pass behind a `netdiag` whose TCP fails with EPERM even though `inet=granted` and DNS
 * works - the case the unit logs. It separates a per-uid ROM firewall from a missing network handle:
 * kernel interfaces, the active network and its caps, a UDP socket (needs no route), TCP by name to
 * 443 and 80, a ping (any app may exec it) and one HTTP HEAD over the default route.
 * Every step reports its own exception; nothing here throws to the caller. Blocking: call from IO.
 */
internal suspend fun Context.netDiag2(client: Http): String {
    val ifaces = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { n -> runCatching { n.isUp }.getOrDefault(false) }
            .joinToString(",") { n ->
                val ips = n.inetAddresses.toList().joinToString("+") { it.hostAddress ?: "?" }
                "${n.name}:$ips"
            }
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }

    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val network = runCatching { manager?.activeNetwork }.getOrNull()
    val caps = runCatching { network?.let { manager?.getNetworkCapabilities(it) } }.getOrNull()
    val active = when {
        network == null -> "none"
        caps == null -> "unknown"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    val capList = caps?.let { c ->
        listOf(
            "INTERNET" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            "VALIDATED" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            "NOT_RESTRICTED" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
            "NOT_VPN" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN),
            "CAPTIVE_PORTAL" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
        ).filter { it.second }.joinToString("+") { it.first }
    } ?: "none"

    val udp = step { DatagramSocket().use { } }
    val tcp443 = tcpTo(NETDIAG_HOST, 443)
    val tcp80 = tcpTo(NETDIAG_HOST, 80)
    val ping = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("/system/bin/ping", "-c", "1", "8.8.8.8"))
        try {
            if (p.waitFor(4, TimeUnit.SECONDS)) "exit=${p.exitValue()}" else {
                p.destroyForcibly()
                "timeout"
            }
        } finally {
            try { p.inputStream.close() } catch (_: Throwable) {}
            try { p.errorStream.close() } catch (_: Throwable) {}
            try { p.outputStream.close() } catch (_: Throwable) {}
        }
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    // ponytail: HEAD on the default route only; a redirecting CDN answer is still an answer. The
    // engine has no per-request Network pin, so `netdiag2` reports what the route did, not a bind.
    val head = client.call("https://$NETDIAG_HOST/", method = HttpMethod.Head, timeoutMs = NETDIAG_TCP_MS.toLong())
    val http = head.failure ?: head.status.toString()

    return "netdiag2 interfaces=$ifaces active=$active caps=$capList " +
        "udp=$udp tcp443=$tcp443 tcp80=$tcp80 ping=$ping http=$http"
}

/**
 * The transport steps behind a weather failure, tried in order and each logged: raw TCP to 1.1.1.1
 * on 443 then 80, a name lookup (DNS already works on this unit), and one plain-HTTP HEAD. When all
 * of them come back `EPERM` the ROM denies this uid every socket, which is the unit's own case.
 * Blocking: call from IO.
 */
internal suspend fun Context.weatherTransports(http: Http, log: (String) -> Unit) {
    val tcp443 = tcpTo("1.1.1.1", 443)
    val tcp80 = tcpTo("1.1.1.1", 80)
    val dns = step { InetAddress.getByName(NETDIAG_HOST) }
    val reply = http.call("http://$NETDIAG_HOST/", method = HttpMethod.Head, timeoutMs = NETDIAG_TCP_MS.toLong())
        .let { it.failure ?: "status=${it.status}" }
    log(transportLine(tcp443, tcp80, dns, reply))
    if (allTransportsEperm(listOf(tcp443, tcp80, dns, reply))) log("weather all-transports=eperm")
}

/** Settings a vendor ROM writes to keep one uid off the network. Read only, never written. */
internal val NET_BLOCK_SETTINGS = listOf(
    "restrict_network_type0", "net_uidfw", "mobile_data", "hcn_AirplaneMode", "data_saver_mode",
)

/** One INTERNET request waits this long before reporting `net req onUnavailable`. */
private const val NET_REQ_MS = 10_000L

/** Transport and the two caps that matter, as one short `wifi+INTERNET+VALIDATED` token list. */
internal fun capText(caps: NetworkCapabilities?): String {
    if (caps == null) return "none"
    val parts = mutableListOf<String>()
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) parts += "wifi"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) parts += "mobile"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) parts += "ethernet"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) parts += "vpn"
    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) parts += "INTERNET"
    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) parts += "VALIDATED"
    return parts.joinToString("+").ifEmpty { "none" }
}

/**
 * The network a request should go through, and one line on what the app was handed: the active
 * Network, its caps and whether a socket binds to it; when there is none, one INTERNET request is
 * made and waited on for up to [NET_REQ_MS]. The unit logs `active=none caps=none` while a Termux
 * shell on the same ROM pings fine, so the request path is asked, not assumed. Blocking: IO only.
 */
internal fun Context.wantedNetwork(log: (String) -> Unit): Network? {
    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val active = runCatching { manager?.activeNetwork }.getOrNull()
    val caps = runCatching { active?.let { manager?.getNetworkCapabilities(it) } }.getOrNull()
    val bindOk = active != null && step { Socket().use { active.bindSocket(it) } } == "ok"
    log(netApiLine(active?.networkHandle?.toString() ?: "none", capText(caps), bindOk))
    if (active != null) return active
    if (manager == null) return null
    val latch = CountDownLatch(1)
    var found: Network? = null
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            found = network
            latch.countDown()
        }

        override fun onUnavailable() = latch.countDown()
    }
    val asked = runCatching {
        manager.requestNetwork(
            NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
            callback,
            NET_REQ_MS.toInt(),
        )
    }.isSuccess
    if (!asked) {
        log(netReqLine(null))
        return null
    }
    latch.await(NET_REQ_MS + 1_000L, TimeUnit.MILLISECONDS)
    try { manager.unregisterNetworkCallback(callback) } catch (_: Throwable) {}
    log(netReqLine(found?.networkHandle))
    return found
}

/** Every network the unit reports, with its type and state, plus the app uid's received bytes. */
@Suppress("DEPRECATION")
internal fun Context.netInfo(): String {
    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val nets = runCatching { manager?.allNetworks?.toList().orEmpty() }.getOrDefault(emptyList())
    val rows = nets.joinToString(",") { network ->
        val info = runCatching { manager?.getNetworkInfo(network) }.getOrNull()
        "${network.networkHandle}:${info?.typeName ?: "?"}:${info?.state ?: "?"}"
    }.ifEmpty { "none" }
    val rx = runCatching { TrafficStats.getUidRxBytes(Process.myUid()) }.getOrDefault(-1L)
    return netInfoLine(rows, rx)
}

/** The blocking-network settings, from Global first and System second; unset reads as empty. */
internal fun Context.netSettings(): Map<String, String> = NET_BLOCK_SETTINGS.associateWith { key ->
    runCatching { Settings.Global.getString(contentResolver, key) }.getOrNull()
        ?: runCatching { Settings.System.getString(contentResolver, key) }.getOrNull()
        ?: ""
}
