package com.magicpro97.za002launcher.domain

import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object MediaWeb {
    enum class Kind(val path: String, val label: String) {
        IMAGE("image", "Ảnh"), VIDEO("video", "Video")
    }

    data class Item(val id: Long, val name: String, val size: Long, val modified: Long)
    data class Route(val kind: Kind, val id: Long, val download: Boolean)
    data class Request(val method: String, val target: String, val range: String?)

    private val path = Regex("""/(image|video)/([0-9]+)(\?download=1)?""")
    private val bytes = Regex("bytes=([0-9]*)-([0-9]*)", RegexOption.IGNORE_CASE)
    private val token = Regex("[a-zA-Z0-9!#$%&'*+.^_|`~-]+")
    private val date = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT)

    fun readRequest(input: InputStream): Request? {
        var remaining = 8192
        fun line(): String? {
            val value = StringBuilder()
            while (--remaining >= 0) {
                val c = input.read()
                if (c == 13) return if (--remaining >= 0 && input.read() == 10) value.toString() else null
                if (c !in 32..126 && c != 9 && c !in 128..255) return null
                value.append(c.toChar())
            }
            return null
        }
        val first = line()?.takeIf { it.length <= 2048 }?.split(' ') ?: return null
        if (first.size != 3 || !token.matches(first[0]) || first[2] !in listOf("HTTP/1.0", "HTTP/1.1") ||
            !first[1].startsWith('/') || first[1].any { it.code !in 33..126 }) return null
        var range: String? = null
        while (true) {
            val header = line() ?: return null
            if (header.isEmpty()) return Request(first[0], first[1], range)
            val name = header.substringBefore(':', "")
            if (!token.matches(name)) return null
            if (name.equals("Range", true)) range = if (range == null) header.substringAfter(':').trim() else ""
        }
    }

    fun route(target: String): Route? {
        val (kind, number, download) = path.matchEntire(target)?.destructured ?: return null
        val id = number.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return Route(Kind.values().first { it.path == kind }, id, download.isNotEmpty())
    }

    // Null ignores an invalid or absent header. An empty range means 416.
    fun range(header: String?, size: Long): LongRange? {
        val (left, right) = bytes.matchEntire(header ?: return null)?.destructured ?: return null
        if (left.isEmpty() && right.isEmpty()) return null
        fun number(s: String) = s.toLongOrNull() ?: Long.MAX_VALUE
        if (left.isEmpty()) return (size - number(right)).coerceAtLeast(0) until size
        val start = number(left)
        val end = number(right)
        if (end < start) return null
        if (start >= size) return LongRange.EMPTY
        return start..minOf(end, size - 1)
    }

    fun escape(name: String) = name.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    fun filename(name: String) = name.filter { it in ' '..'~' && it !in "\"\\/" }
        .trim().take(240).ifBlank { "media" }

    fun size(bytes: Long) = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1048576 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0)
    }

    fun index(items: (Kind) -> List<Item>): String = buildString {
        append("""<!doctype html><html lang="vi"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>ZA002 · Ảnh và video</title><style>
            body{max-width:960px;margin:auto;padding:20px;font:16px/1.6 system-ui;color:#183044;background:#f4f7fa}
            article{display:flex;align-items:center;gap:16px;background:white;padding:14px;margin:8px 0;border-radius:10px}
            a{color:#075c94}div{flex:1;overflow-wrap:anywhere}small{display:block;color:#516274}
            img{width:clamp(64px,16vw,160px);vertical-align:middle;border-radius:6px}
            </style><h1>ZA002</h1>""")
        for (kind in Kind.values()) {
            append("<h2>${kind.label}</h2>")
            val rows = items(kind)
            if (rows.isEmpty()) append("<p>Chưa có dữ liệu.</p>")
            for (item in rows) {
                val url = "/${kind.path}/${item.id}"
                val time = date.format(Instant.ofEpochSecond(item.modified).atZone(ZoneId.systemDefault()))
                append("<article>")
                if (kind == Kind.IMAGE) append("""<a href="$url"><img loading="lazy" alt="" src="$url"></a>""")
                append("""<div><a href="$url">${escape(item.name)}</a><small>${size(item.size)} · $time</small></div>""")
                append("""<a href="$url?download=1">Tải xuống</a></article>""")
            }
        }
        append("</html>")
    }
}
