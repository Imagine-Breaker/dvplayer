package com.dvplayer.ui.phone.cast

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 单测用的小 HTTP 服务：Android 单测的 classpath 里没有
 * `com.sun.net.httpserver`（jdk.httpserver 模块），所以用 ServerSocket 手写一个
 * 只够测试用的版本。一次连接一个请求，支持 Content-Length 请求体。
 */
internal class TinyHttpServer(
    private val handler: (method: String, path: String, headers: Map<String, String>, body: ByteArray) -> Reply,
) : Closeable {

    data class Reply(
        val code: Int,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    private var running = true

    fun start() {
        thread(name = "tiny-http", isDaemon = true) {
            while (running) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(name = "tiny-http-conn", isDaemon = true) {
                    runCatching { socket.use { serve(it) } }
                }
            }
        }
    }

    override fun close() {
        running = false
        runCatching { server.close() }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 5_000
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val path = parts[1].substringBefore('?')
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val index = line.indexOf(':')
            if (index <= 0) continue
            headers[line.substring(0, index).trim().lowercase()] = line.substring(index + 1).trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (length > 0) {
            val data = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(data, read, length - read)
                if (n < 0) break
                read += n
            }
            data.copyOf(read)
        } else {
            ByteArray(0)
        }
        val reply = handler(method, path, headers, body)
        val reason = when (reply.code) {
            200 -> "OK"
            206 -> "Partial Content"
            404 -> "Not Found"
            416 -> "Range Not Satisfiable"
            500 -> "Internal Server Error"
            else -> "Response"
        }
        val head = buildString {
            append("HTTP/1.1 ${reply.code} $reason\r\n")
            reply.headers.forEach { (key, value) -> append("$key: $value\r\n") }
            if (reply.headers.keys.none { it.equals("Content-Length", true) }) {
                append("Content-Length: ${reply.body.size}\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.US_ASCII))
        if (method != "HEAD") output.write(reply.body)
        output.flush()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.isEmpty()) null else out.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) out.append(b.toChar())
            if (out.length > 8192) return null
        }
        return out.toString()
    }
}
