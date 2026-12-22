package com.magicpro97.za002launcher.data

import io.ktor.http.HttpMethod
import org.junit.Assert.assertEquals
import org.junit.Test

class HttpTest {
    @Test
    fun logLineNamesCodeBytesAndHostWithoutTheKey() {
        val url = "https://speedlimit.goong.io/api/v1/speedlimit?lat=16.0&api_key=secret"
        assertEquals("speedlimit.goong.io", urlHost(url))
        assertEquals(
            "http code=200 bytes=1234 url=speedlimit.goong.io",
            httpLogLine(200, 1234, urlHost(url)),
        )
    }

    @Test
    fun nonNullBodyPromotesDefaultGetToPostForValhallaTraceAttributes() {
        assertEquals(HttpMethod.Get, resolveHttpMethod(HttpMethod.Get, body = null))
        assertEquals(HttpMethod.Post, resolveHttpMethod(HttpMethod.Get, body = """{"costing":"auto"}"""))
        assertEquals(HttpMethod.Put, resolveHttpMethod(HttpMethod.Put, body = """{"a":1}"""))
        assertEquals(HttpMethod.Head, resolveHttpMethod(HttpMethod.Head, body = null))
    }
}
