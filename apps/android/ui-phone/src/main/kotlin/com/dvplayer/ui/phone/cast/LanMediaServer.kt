package com.dvplayer.ui.phone.cast

import android.util.Log
import com.dvplayer.core.HttpHeader
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** 投屏时交给电视的媒体：本地文件，或需要鉴权头的网络地址。 */
internal sealed interface CastMedia {
    data class LocalFile(val file: File) : CastMedia

    data class Remote(
        val url: String,
        val headers: List<HttpHeader> = emptyList(),
        /**
         * 源配置里的「允许自签名证书」。播放侧默认就是接受的（mpv 的
         * `tls-verify=no`），桥不跟就会「本地能播、投屏握手失败」。
         */
        val allowSelfSigned: Boolean = true,
        /** 源配置里的 HTTP 代理；空串直连。 */
        val proxy: String = "",
    ) : CastMedia
}

/**
 * 手机上的局域网媒体桥。
 *
 * 电视只会拉一个普通 HTTP 地址，既拿不到源站的 `Authorization`，也访问不了
 * `127.0.0.1` 的播放桥。所以投屏时在 Wi-Fi 上开一个随机端口，把当前片源
 * 原样转出去：
 *
 * - 本地文件：按 `Range` 读文件；
 * - 网络源：带着源配置的请求头向源站要，`Range` / `Content-Range` 透传。
 *
 * 路径里带一次性 token，投屏结束就关；服务只在投屏期间存在。
 */
internal class LanMediaServer(
    private val media: CastMedia,
    /** 测试用：指定对外公布的 IP；生产环境留空，自动选 Wi-Fi 地址。 */
    advertiseIp: String? = null,
) {

    private val tag = "DvCast"

    private val server = ServerSocket(0, 32, InetAddress.getByName("0.0.0.0"))
    private val token = ByteArray(12).also { SecureRandom().nextBytes(it) }.toHex()
    private val name = mediaName(media)
    private val running = AtomicBoolean(true)
    private val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())
    private var requests = 0

    /** 电视要访问的地址；拿不到局域网 IP 时构造就抛错。 */
    val url: String = run {
        val ip = advertiseIp ?: LanAddress.pick()
            ?: throw IllegalStateException("没有局域网地址，请先把手机连到和电视相同的 Wi-Fi")
        "http://$ip:${server.localPort}/cast/$token/$name"
    }

    fun start() {
        thread(name = "dv-cast-server", isDaemon = true) {
            Log.i(tag, "投屏桥启动：$url（${describe(media)}）")
            while (running.get()) {
                val socket = try {
                    server.accept()
                } catch (t: Throwable) {
                    if (running.get()) Log.w(tag, "accept 失败", t)
                    break
                }
                sockets += socket
                thread(name = "dv-cast-conn", isDaemon = true) {
                    try {
                        socket.use { serve(it) }
                    } catch (t: Throwable) {
                        if (running.get()) Log.w(tag, "连接结束：${t.message}")
                    } finally {
                        sockets -= socket
                    }
                }
            }
        }
    }

    fun close() {
        running.set(false)
        runCatching { server.close() }
        synchronized(sockets) {
            sockets.forEach { runCatching { it.close() } }
            sockets.clear()
        }
        Log.i(tag, "投屏桥关闭")
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 30_000
        socket.tcpNoDelay = true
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
            headers[line.substring(0, index).trim().lowercase()] =
                line.substring(index + 1).trim()
        }

        if (path != "/cast/$token/$name") {
            writeEmpty(output, 404, "Not Found")
            return
        }
        if (method != "GET" && method != "HEAD") {
            writeEmpty(output, 405, "Method Not Allowed")
            return
        }
        val n = synchronized(this) { ++requests }
        if (n <= 3 || n % 100 == 0) {
            Log.i(tag, "#$n $method ${headers["range"] ?: "(全量)"}")
        }
        when (val source = media) {
            is CastMedia.LocalFile -> serveFile(source.file, method, headers["range"], output)
            is CastMedia.Remote -> serveRemote(source, method, headers["range"], output)
        }
    }

    private fun serveFile(
        file: File,
        method: String,
        rangeHeader: String?,
        output: BufferedOutputStream,
    ) {
        val size = file.length()
        if (!file.isFile || size <= 0) {
            writeEmpty(output, 404, "Not Found")
            return
        }
        val range = parseRange(rangeHeader, size)
        if (range == INVALID_RANGE) {
            writeEmpty(
                output,
                416,
                "Range Not Satisfiable",
                extra = "Content-Range: bytes */$size\r\n",
            )
            return
        }
        val start = range?.first ?: 0L
        val end = range?.second ?: (size - 1)
        val status = if (range == null) 200 else 206
        val length = end - start + 1
        val head = buildString {
            append("HTTP/1.1 $status ${if (status == 206) "Partial Content" else "OK"}\r\n")
            append("Content-Type: ${mimeType(name)}\r\n")
            append("Content-Length: $length\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (range != null) append("Content-Range: bytes $start-$end/$size\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.US_ASCII))
        if (method == "HEAD") {
            output.flush()
            return
        }
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            val buffer = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0) {
                val want = minOf(buffer.size.toLong(), remaining).toInt()
                val read = raf.read(buffer, 0, want)
                if (read < 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
        output.flush()
    }

    private fun serveRemote(
        media: CastMedia.Remote,
        method: String,
        rangeHeader: String?,
        output: BufferedOutputStream,
    ) {
        val conn = try {
            openRemote(media, method, rangeHeader)
        } catch (err: Exception) {
            Log.w(tag, "打开源站失败", err)
            writeEmpty(output, 502, "Bad Gateway")
            return
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299 && code != 416) {
                writeEmpty(output, 502, "Bad Gateway")
                return
            }
            val contentType = conn.contentType?.substringBefore(';')?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: mimeType(name)
            val length = conn.contentLengthLong
            val contentRange = conn.getHeaderField("Content-Range")
            val statusText = when (code) {
                206 -> "Partial Content"
                416 -> "Range Not Satisfiable"
                else -> "OK"
            }
            val chunked = code != 416 && length < 0 && method != "HEAD"
            val head = buildString {
                append("HTTP/1.1 $code $statusText\r\n")
                append("Content-Type: $contentType\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (length >= 0) append("Content-Length: $length\r\n")
                contentRange?.let { append("Content-Range: $it\r\n") }
                if (chunked) append("Transfer-Encoding: chunked\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.US_ASCII))
            if (method == "HEAD" || code == 416) {
                output.flush()
                return
            }
            conn.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (chunked) {
                        output.write("$read\r\n".toByteArray(Charsets.US_ASCII))
                        output.write(buffer, 0, read)
                        output.write("\r\n".toByteArray(Charsets.US_ASCII))
                    } else {
                        output.write(buffer, 0, read)
                    }
                }
                if (chunked) output.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
            }
            output.flush()
        } catch (err: Exception) {
            Log.w(tag, "转发失败：${err.message}")
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 打开源站，带上源配置的网络策略。
     *
     * 播放侧默认接受自签名证书（mpv 的 `tls-verify=no`）、也支持源级 HTTP 代理，
     * 桥对同一个源必须一致，否则就是「本地能播、投屏握手失败」。
     */
    private fun openRemote(
        media: CastMedia.Remote,
        method: String,
        rangeHeader: String?,
    ): HttpURLConnection {
        val url = URL(media.url)
        val proxy = parseProxy(media.proxy)
        val conn = (proxy?.let { url.openConnection(it.proxy) } ?: url.openConnection())
            as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.requestMethod = method
        media.headers.forEach { header ->
            if (!header.name.equals("Host", true)) {
                conn.setRequestProperty(header.name, header.value)
            }
        }
        rangeHeader?.let { conn.setRequestProperty("Range", it) }
        proxy?.auth?.let { conn.setRequestProperty("Proxy-Authorization", it) }
        // 不透明转发：不要让源站压缩，否则长度和 Range 全乱。
        conn.setRequestProperty("Accept-Encoding", "identity")
        conn.setRequestProperty("User-Agent", USER_AGENT)
        if (media.allowSelfSigned && conn is HttpsURLConnection) {
            conn.sslSocketFactory = trustAllFactory
            conn.hostnameVerifier = HostnameVerifier { _, _ -> true }
        }
        return conn
    }

    /** `127.0.0.1:7890` / `http://127.0.0.1:7890` → HTTP 代理；没端口当没配。 */
    private fun parseProxy(raw: String): ProxySpec? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        val uri = runCatching {
            URI(if (value.contains("://")) value else "http://$value")
        }.getOrNull() ?: return null
        val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
        if (uri.port !in 1..65535) return null
        // 代理带账号（`http://user:pass@host:port`）时补上 Proxy-Authorization，
        // getUserInfo() 已做百分号解码。HTTPS 走 CONNECT，java.net 不会带上这个头
        // （只能靠全局 Authenticator），这条只对 HTTP 源有效。
        val auth = uri.userInfo?.takeIf { it.isNotEmpty() }?.let { info ->
            val token = Base64.getEncoder().encodeToString(info.toByteArray(Charsets.UTF_8))
            "Basic $token"
        }
        return ProxySpec(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, uri.port)), auth)
    }

    private fun writeEmpty(
        output: BufferedOutputStream,
        code: Int,
        reason: String,
        extra: String = "",
    ) {
        val head = "HTTP/1.1 $code $reason\r\n${extra}Content-Length: 0\r\nConnection: close\r\n\r\n"
        runCatching {
            output.write(head.toByteArray(Charsets.US_ASCII))
            output.flush()
        }
    }

    private fun parseRange(header: String?, size: Long): Pair<Long, Long>? {
        val value = header?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (!value.startsWith("bytes=", ignoreCase = true)) return INVALID_RANGE
        val spec = value.removePrefix("bytes=").removePrefix("BYTES=").trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return INVALID_RANGE
        val left = spec.substring(0, dash).trim()
        val right = spec.substring(dash + 1).trim()
        return runCatching {
            if (left.isEmpty()) {
                // bytes=-500：最后 500 字节
                val suffix = right.toLong()
                if (suffix <= 0) return INVALID_RANGE
                val start = (size - suffix).coerceAtLeast(0)
                start to (size - 1)
            } else {
                val start = left.toLong()
                var end = if (right.isEmpty()) size - 1 else right.toLong()
                if (start < 0 || start >= size) return INVALID_RANGE
                end = end.coerceAtMost(size - 1)
                if (end < start) return INVALID_RANGE
                start to end
            }
        }.getOrElse { INVALID_RANGE }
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

    private fun describe(media: CastMedia): String = when (media) {
        is CastMedia.LocalFile -> media.file.name
        is CastMedia.Remote -> media.url.substringBefore('?')
    }

    private fun mediaName(media: CastMedia): String {
        val raw = when (media) {
            is CastMedia.LocalFile -> media.file.name
            is CastMedia.Remote -> runCatching {
                URL(media.url).path.substringAfterLast('/')
            }.getOrDefault("")
        }.ifBlank { "media" }
        val safe = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val hasExtension = safe.substringAfterLast('.', "").length in 1..5
        return if (hasExtension) safe else "$safe.mp4"
    }

    private fun mimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "ts", "m2ts" -> "video/mp2t"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        else -> "application/octet-stream"
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    /** 解析后的代理：连接目标，以及（可选）`Proxy-Authorization` 头。 */
    private class ProxySpec(val proxy: Proxy, val auth: String?)

    private companion object {
        const val USER_AGENT = "DVPlayer/1.0"
        val INVALID_RANGE = -1L to -1L

        /**
         * 源配置允许自签名时才用：用户已经接受过这个源，桥对源站不再校验证书。
         * 与播放侧的 `tls-verify=no` 保持一致。
         */
        val trustAllFactory: SSLSocketFactory by lazy {
            val trust = object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            }
            SSLContext.getInstance("TLS")
                .apply { init(null, arrayOf(trust), SecureRandom()) }
                .socketFactory
        }
    }
}
