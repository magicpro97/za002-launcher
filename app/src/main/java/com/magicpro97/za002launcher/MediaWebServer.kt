package com.magicpro97.za002launcher

import android.content.ContentUris
import android.content.Context
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Log
import com.magicpro97.za002launcher.activitycenter.RECORD_RELATIVE_DIR
import com.magicpro97.za002launcher.activitycenter.SCREENSHOT_RELATIVE_DIR
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.domain.MediaWeb
import com.magicpro97.za002launcher.domain.MediaWeb.Item
import com.magicpro97.za002launcher.domain.MediaWeb.Kind
import com.magicpro97.za002launcher.work.OwnedMedia
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal class MediaWebServer(context: Context, private val log: AppLog) {
    private val resolver = context.contentResolver
    private val owner = context.packageName
    private val listener = ServerSocket()
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, ArrayBlockingQueue(12),
        { task -> Thread(task, "media-web").apply { isDaemon = true } })

    val running get() = !listener.isClosed

    fun start() {
        try {
            listener.reuseAddress = true
            listener.bind(InetSocketAddress("0.0.0.0", 8080))
            thread(name = "media-accept", isDaemon = true) {
                try {
                    while (running) dispatch(listener.accept())
                } catch (e: Exception) {
                    if (running) failure(log, e)
                } finally {
                    stop()
                }
            }
        } catch (e: Throwable) {
            stop()
            throw e
        }
        Log.i("MediaWeb", "web 8080 started")
        log.writeProbe("web 8080 started")
    }

    @Synchronized
    fun stop() {
        if (!running) return
        val bound = listener.isBound
        listener.closeQuietly()
        pool.shutdownNow()
        clients.forEach { it.closeQuietly() }
        clients.clear()
        if (bound) {
            Log.i("MediaWeb", "web 8080 stopped")
            log.writeProbe("web 8080 stopped")
        }
    }

    private fun Closeable.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            // Continue closing the remaining sockets.
        }
    }

    private fun dispatch(socket: Socket) {
        clients.add(socket)
        try {
            pool.execute {
                try {
                    socket.use { serve(it) }
                } catch (_: IOException) {
                    // Browser disconnected or the media was removed during streaming.
                } finally {
                    clients.remove(socket)
                }
            }
        } catch (_: RejectedExecutionException) {
            clients.remove(socket)
            socket.closeQuietly()
        }
    }

    private val Kind.collection get() = when (this) {
        Kind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        Kind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }

    private fun query(kind: Kind, id: Long? = null): List<Item> {
        val path = if (kind == Kind.IMAGE) SCREENSHOT_RELATIVE_DIR else RECORD_RELATIVE_DIR
        val owned = OwnedMedia(path, owner, pending = false)
        val where = owned.where + if (id == null) "" else " AND ${MediaColumns._ID} = ?"
        val args = if (id == null) owned.args else owned.args + id.toString()
        val columns = arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.SIZE, MediaColumns.DATE_MODIFIED)
        return resolver.query(kind.collection, columns, where, args,
            "${MediaColumns.DATE_MODIFIED} DESC, ${MediaColumns._ID} DESC")?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(Item(cursor.getLong(0), cursor.getString(1) ?: "media", cursor.getLong(2), cursor.getLong(3)))
                }
            }
        }.orEmpty()
    }

    private fun OutputStream.headers(status: String, length: Long = 0, extra: String = "") {
        write(("HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n" +
            "Content-Length: $length\r\n$extra\r\n").toByteArray())
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 15000
        val out = socket.getOutputStream()
        val request = try {
            MediaWeb.readRequest(socket.getInputStream().buffered())
        } catch (_: SocketTimeoutException) {
            null
        } ?: return out.headers("400 Bad Request")
        val head = request.method == "HEAD"
        if (!head && request.method != "GET") {
            return out.headers("405 Method Not Allowed", extra = "Allow: GET, HEAD\r\n")
        }
        if (request.target == "/") {
            val page = runCatching { MediaWeb.index { query(it) }.toByteArray() }
                .getOrElse { return out.headers("500 Internal Server Error") }
            out.headers("200 OK", page.size.toLong(), "Content-Type: text/html; charset=utf-8\r\n")
            if (!head) out.write(page)
            return
        }
        val route = MediaWeb.route(request.target) ?: return out.headers("404 Not Found")
        val uri = ContentUris.withAppendedId(route.kind.collection, route.id)
        val item = runCatching { query(route.kind, route.id).singleOrNull() }.getOrNull()
            ?: return out.headers("404 Not Found")
        val mime = runCatching { resolver.getType(uri) }.getOrNull()
            ?: if (route.kind == Kind.IMAGE) "image/*" else "video/mp4"
        val fd = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull()
            ?: return out.headers("404 Not Found")
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
            val total = fd.statSize.takeIf { it >= 0 } ?: item.size
            val range = MediaWeb.range(request.range, total)
            if (range != null && range.isEmpty()) {
                return out.headers("416 Range Not Satisfiable",
                    extra = "Accept-Ranges: bytes\r\nContent-Range: bytes */$total\r\n")
            }
            val length = if (range == null) total else range.last - range.first + 1
            val disposition = if (route.download) "attachment" else "inline"
            val headers = buildString {
                append("Accept-Ranges: bytes\r\nContent-Type: $mime\r\n")
                append("Content-Disposition: $disposition; filename=\"${MediaWeb.filename(item.name)}\"\r\n")
                if (range != null) append("Content-Range: bytes ${range.first}-${range.last}/$total\r\n")
            }
            out.headers(if (range == null) "200 OK" else "206 Partial Content", length, headers)
            if (head) return
            if (range != null) input.channel.position(range.first)
            val buffer = ByteArray(65536)
            var remaining = length
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (count < 0) break
                out.write(buffer, 0, count)
                remaining -= count
            }
        }
    }

    companion object {
        fun failure(log: AppLog, error: Throwable) {
            Log.e("MediaWeb", "web 8080 failed", error)
            log.writeProbe("web 8080 failed $error")
        }
    }
}
