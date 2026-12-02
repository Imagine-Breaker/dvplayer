package com.dvplayer.ui.phone.cast

import com.dvplayer.core.HttpHeader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 电视拉流这一段：Range、鉴权头透传、token 校验。
 *
 * 服务本身是普通 HTTP，可以直接在 JVM 单测里用临时目录和一个手写的
 * [TinyHttpServer] 验，不需要电视或 Robolectric。
 */
class LanMediaServerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `本地文件支持 Range 与 HEAD`() {
        val bytes = ByteArray(100) { it.toByte() }
        val file = tmp.newFile("movie.mp4").apply { writeBytes(bytes) }
        val server = LanMediaServer(CastMedia.LocalFile(file), advertiseIp = "127.0.0.1")
        server.start()
        try {
            val full = request(server.url)
            assertEquals(200, full.code)
            assertEquals(100, full.body.size)
            assertEquals("bytes", full.headers["accept-ranges"])

            val part = request(server.url, range = "bytes=10-19")
            assertEquals(206, part.code)
            assertEquals("bytes 10-19/100", part.headers["content-range"])
            assertEquals(bytes.copyOfRange(10, 20).toList(), part.body.toList())

            val head = request(server.url, method = "HEAD")
            assertEquals(200, head.code)
            assertEquals(0, head.body.size)
            assertEquals("100", head.headers["content-length"])

            val openEnded = request(server.url, range = "bytes=90-")
            assertEquals(206, openEnded.code)
            assertEquals(10, openEnded.body.size)

            val invalid = request(server.url, range = "bytes=1000-2000")
            assertEquals(416, invalid.code)
            assertEquals("bytes */100", invalid.headers["content-range"])

            val wrongToken = request(server.url.replace("/cast/", "/cast/nope"))
            assertEquals(404, wrongToken.code)
        } finally {
            server.close()
        }
    }

    @Test
    fun `网络源带鉴权头转发 Range`() {
        val body = ByteArray(100) { it.toByte() }
        var auth: String? = null
        var range: String? = null
        val upstream = TinyHttpServer { _, path, headers, _ ->
            if (path != "/media.mp4") {
                TinyHttpServer.Reply(404)
            } else {
                auth = headers["authorization"]
                range = headers["range"]
                if (range == "bytes=5-9") {
                    TinyHttpServer.Reply(
                        206,
                        mapOf(
                            "Content-Type" to "video/mp4",
                            "Content-Range" to "bytes 5-9/100",
                        ),
                        body.copyOfRange(5, 10),
                    )
                } else {
                    TinyHttpServer.Reply(
                        200,
                        mapOf("Content-Type" to "video/mp4"),
                        body,
                    )
                }
            }
        }
        upstream.start()
        val server = LanMediaServer(
            CastMedia.Remote(
                "${upstream.baseUrl}/media.mp4",
                listOf(HttpHeader("Authorization", "Bearer t")),
            ),
            advertiseIp = "127.0.0.1",
        )
        server.start()
        try {
            val part = request(server.url, range = "bytes=5-9")
            assertEquals(206, part.code)
            assertEquals("Bearer t", auth)
            assertEquals("bytes=5-9", range)
            assertEquals("bytes 5-9/100", part.headers["content-range"])
            assertEquals(listOf<Byte>(5, 6, 7, 8, 9), part.body.toList())

            val full = request(server.url)
            assertEquals(200, full.code)
            assertEquals(100, full.body.size)
        } finally {
            server.close()
            upstream.close()
        }
    }

    @Test
    fun `网络源按源配置走 HTTP 代理`() {
        var proxyTarget = ""
        var host = ""
        val proxy = TinyHttpServer { _, path, headers, _ ->
            // 走 HTTP 代理时请求行是绝对 URI（`GET http://host/path HTTP/1.1`）。
            proxyTarget = path
            host = headers["host"].orEmpty()
            TinyHttpServer.Reply(
                200,
                mapOf("Content-Type" to "video/mp4"),
                ByteArray(10) { it.toByte() },
            )
        }
        proxy.start()
        val server = LanMediaServer(
            CastMedia.Remote(
                // 域名故意不可解析：能成功只可能是因为走了代理。
                "http://media.example.invalid/a.mp4",
                proxy = "127.0.0.1:${proxy.port}",
            ),
            advertiseIp = "127.0.0.1",
        )
        server.start()
        try {
            val response = request(server.url)
            assertEquals(200, response.code)
            assertEquals(10, response.body.size)
            assertEquals("http://media.example.invalid/a.mp4", proxyTarget)
            assertEquals("media.example.invalid", host)
        } finally {
            server.close()
            proxy.close()
        }
    }

    @Test
    fun `代理地址带账号时补 Proxy-Authorization`() {
        var auth = ""
        val proxy = TinyHttpServer { _, _, headers, _ ->
            auth = headers["proxy-authorization"].orEmpty()
            TinyHttpServer.Reply(200, mapOf("Content-Type" to "video/mp4"), ByteArray(4))
        }
        proxy.start()
        val server = LanMediaServer(
            CastMedia.Remote(
                "http://media.example.invalid/a.mp4",
                // 账号里带 @ 时按 URL 规则写成 %40，要能解回原文。
                proxy = "http://user:p%40ss@127.0.0.1:${proxy.port}",
            ),
            advertiseIp = "127.0.0.1",
        )
        server.start()
        try {
            assertEquals(200, request(server.url).code)
            val expected = "Basic " + java.util.Base64.getEncoder()
                .encodeToString("user:p@ss".toByteArray(Charsets.UTF_8))
            assertEquals(expected, auth)
        } finally {
            server.close()
            proxy.close()
        }
    }

    @Test
    fun `地址里没有扩展名时补 mp4`() {
        val file = tmp.newFile("noext").apply { writeBytes(ByteArray(4)) }
        val server = LanMediaServer(CastMedia.LocalFile(file), advertiseIp = "127.0.0.1")
        assertTrue(server.url.endsWith("/noext.mp4"))
        server.close()
    }

    private data class Response(
        val code: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    private fun request(
        url: String,
        range: String? = null,
        method: String = "GET",
    ): Response {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 3_000
            readTimeout = 5_000
            range?.let { setRequestProperty("Range", it) }
        }
        val code = conn.responseCode
        val headers = conn.headerFields.mapKeys { it.key?.lowercase() ?: "" }
            .mapValues { it.value.firstOrNull().orEmpty() }
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.use { it.readBytes() } ?: ByteArray(0)
        conn.disconnect()
        // 断言失败时把服务地址及其路径也带出来，方便定位。
        val uri = URI(url)
        assertFalse("服务地址不应为空：$uri", uri.port <= 0)
        return Response(code, headers, body)
    }
}
