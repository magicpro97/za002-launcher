package com.magicpro97.za002launcher.domain

import com.magicpro97.za002launcher.domain.MediaWeb.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaWebTest {
    private fun parse(text: String) = MediaWeb.readRequest(text.byteInputStream())

    @Test fun rootAndRangeRequests() {
        assertEquals(MediaWeb.Request("GET", "/", null), parse("GET / HTTP/1.1\r\nHost: pc\r\n\r\n"))
        assertEquals(MediaWeb.Request("HEAD", "/video/1", "bytes=2-"),
            parse("HEAD /video/1 HTTP/1.1\r\nrange: bytes=2-\r\n\r\n"))
    }

    @Test fun malformedAndOversizedRequests() {
        for (text in listOf("GET /", "GET / BAD\r\n\r\n", "GET / HTTP/1.1\r\noops\r\n\r\n",
            "GET /${"a".repeat(2048)} HTTP/1.1\r\n\r\n", "GET / HTTP/1.1\r\nX: ${"a".repeat(8192)}\r\n\r\n")) {
            assertNull(parse(text))
        }
    }

    @Test fun mediaRoutes() {
        assertEquals(MediaWeb.Route(Kind.IMAGE, 123, false), MediaWeb.route("/image/123"))
        assertEquals(MediaWeb.Route(Kind.VIDEO, 123, true), MediaWeb.route("/video/123?download=1"))
        for (target in listOf("/image/0", "/image/-1", "/video/+1", "/video/1x", "/video/1/",
            "/image/../1", "/image/%2f", "/video/9223372036854775808", "/logs/1", "/video/1?path=x")) {
            assertNull(target, MediaWeb.route(target))
        }
    }

    @Test fun closedOpenAndSuffixRanges() {
        assertEquals(2L..5L, MediaWeb.range("bytes=2-5", 10))
        assertEquals(2L..9L, MediaWeb.range("bytes=2-", 10))
        assertEquals(9L..9L, MediaWeb.range("bytes=9-12", 10))
        assertEquals(7L..9L, MediaWeb.range("bytes=-3", 10))
        assertEquals(0L..9L, MediaWeb.range("bytes=-20", 10))
    }

    @Test fun unsatisfiableRanges() {
        assertTrue(MediaWeb.range("bytes=10-", 10)!!.isEmpty())
        assertTrue(MediaWeb.range("bytes=-0", 10)!!.isEmpty())
        assertTrue(MediaWeb.range("bytes=0-1", 0)!!.isEmpty())
    }

    @Test fun ignoredRanges() {
        for (header in listOf(null, "bytes=-", "bytes=3-2", "bytes=5-x", "bits=0-", "bytes=0-1,3-4")) {
            assertNull(MediaWeb.range(header, 10))
        }
    }

    @Test fun safeNames() {
        assertEquals("&amp;&lt;&gt;&quot;&#39;", MediaWeb.escape("&<>\"'"))
        assertEquals("abc.png", MediaWeb.filename("a\r\nb\"\\/c.png"))
        assertEquals("media", MediaWeb.filename("\r\n"))
    }

    @Test fun indexLinksAndMetadata() {
        val page = MediaWeb.index {
            if (it == Kind.IMAGE) listOf(MediaWeb.Item(7, "<test>", 1536, 1700000000)) else emptyList()
        }
        assertTrue(page.contains("Ảnh") && page.contains("Video") && page.contains("Chưa có"))
        assertTrue(page.contains("/image/7?download=1"))
        assertTrue(page.contains("1.5 KiB") && page.contains("/2023 "))
        assertFalse(page.contains("<test>"))
        assertEquals("123 B", MediaWeb.size(123))
        assertEquals("1.0 MiB", MediaWeb.size(1048576))
    }
}
