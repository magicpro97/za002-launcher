package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.weather.WeatherError
import com.magicpro97.za002launcher.domain.weather.weatherError
import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val CONNECT_S = 8L
private const val READ_S = 10L
private const val REQUEST_MS = 12_000L

/** One HTTP round trip's outcome. Never throws: a dead network is a status of 0 and a class name. */
internal class HttpReply(
    val status: Int,
    val body: String?,
    val failure: String?,
    val retryAfterSec: Long? = null,
)

/** The host part of a URL, for logs that must not carry an API key. */
internal fun urlHost(url: String): String =
    url.substringAfter("://").substringBefore('/').substringBefore('?')

/** The one `http code= bytes= url=` line every call leaves behind. */
internal fun httpLogLine(code: Int, bytes: Int, host: String): String =
    "http code=$code bytes=$bytes url=$host"

/**
 * Resolves the effective HTTP method: supplying a non-null JSON [body] promotes the default
 * [HttpMethod.Get] to [HttpMethod.Post] (fixes Valhalla `/trace_attributes` returning HTTP 400
 * when sent as GET with a JSON body). Explicit non-GET methods are preserved as-is.
 */
internal fun resolveHttpMethod(method: HttpMethod, body: String?): HttpMethod =
    if (body != null && method == HttpMethod.Get) HttpMethod.Post else method

/**
 * One Ktor client for the whole app instead of a fresh HttpURLConnection per call: the OkHttp engine
 * pools connections, multiplexes HTTP/2, decompresses gzip transparently and keeps a 4 MB disk cache
 * - "sharing a connection has substantial performance benefits: lower latency, higher throughput
 * (due to TCP slow start) and conserved battery" (OkHttp docs, features/connections.md). Measured
 * against HttpURLConnection on a 47 MB body: 1594 vs 1680 ms on a real phone (bruxodasilva.xyz).
 *
 * ponytail: thin wrapper, no ContentNegotiation - five endpoints, JSON parsed by hand either way.
 * Add the plugin when there are DTOs to bind (>4 endpoints or response models), not before.
 *
 * One Hilt `@Singleton` per process; callers get it injected, there is no static path.
 */
@Singleton
class Http @Inject constructor() {

    private var cacheDir: File? = null
    private var shared: HttpClient? = null

    /** Called once by the launcher before any call: the disk cache needs a directory. */
    @Synchronized
    internal fun install(context: Context) {
        val dir = File(context.applicationContext.cacheDir, "http")
        if (cacheDir == dir && shared != null) return
        shared?.close()
        shared = null
        cacheDir = dir
    }

    @Synchronized
    private fun client(): HttpClient = shared ?: HttpClient(OkHttp) {
        engine {
            config {
                connectTimeout(CONNECT_S, TimeUnit.SECONDS)
                readTimeout(READ_S, TimeUnit.SECONDS)
                cacheDir?.let { cache(Cache(it, 4L * 1024 * 1024)) }
            }
        }
        expectSuccess = false
        install(HttpTimeout) { requestTimeoutMillis = REQUEST_MS }
    }.also { shared = it }

    /**
     * One call. [body] makes it a JSON POST, [method] overrides GET, [timeoutMs] caps this call only.
     * No per-request socket pin here: the engine hides `Network.openConnection`, so the probe logs
     * the network it found (`net api`/`net req`) and the call goes over the default route.
     */
    internal suspend fun call(
        url: String,
        body: String? = null,
        method: HttpMethod = HttpMethod.Get,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long? = null,
        log: (String) -> Unit = {},
    ): HttpReply {
        val host = urlHost(url)
        return try {
            val effectiveMethod = resolveHttpMethod(method, body)
            val response = client().request(url) {
                this.method = effectiveMethod
                headers.forEach { (key, value) -> header(key, value) }
                if (effectiveMethod != HttpMethod.Head) accept(ContentType.Application.Json)
                timeoutMs?.let { timeout { requestTimeoutMillis = it } }
                body?.let {
                    contentType(ContentType.Application.Json)
                    setBody(it)
                }
            }
            val text = response.bodyAsText()
            val retryAfterSec = response.headers["Retry-After"]?.trim()?.toLongOrNull()
            log(httpLogLine(response.status.value, text.toByteArray().size, host))
            HttpReply(response.status.value, text, null, retryAfterSec)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = e.javaClass.simpleName +
                if (weatherError(e) == WeatherError.EPERM) ": EPERM" else ""
            log("http fail $reason host=$host")
            HttpReply(0, null, reason)
        }
    }

    /** The body of a 2xx, or null: the probe and the weather card want nothing else. */
    internal suspend fun getText(url: String, log: (String) -> Unit = {}): String? =
        call(url, log = log).let { if (it.status in 200..299) it.body else null }

    /** [call] for callers that are not coroutines yet. Blocks the calling thread. */
    internal fun callBlocking(
        url: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long? = null,
    ): HttpReply = runBlocking { call(url, body = body, headers = headers, timeoutMs = timeoutMs) }
}
