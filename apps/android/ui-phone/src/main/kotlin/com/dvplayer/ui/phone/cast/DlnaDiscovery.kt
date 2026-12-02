package com.dvplayer.ui.phone.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * SSDP 发现局域网里的 DLNA 渲染器。
 *
 * 手机和电视在同一个 Wi-Fi 时，向 `239.255.255.250:1900` 发 M-SEARCH，设备用
 * 单播回 LOCATION；再取设备描述、找 AVTransport 服务。整个过程 3–5 秒。
 *
 * 只绑 Wi-Fi 网卡：手机开着 VPN 时，系统默认路由会把组播发到 tun0，电视永远
 * 收不到，这是这类实现最常见的坑。
 */
internal class DlnaDiscovery(private val context: Context) {

    suspend fun discover(timeoutMs: Long = 4_000): List<DlnaRenderer> = coroutineScope {
        val locations = withContext(Dispatchers.IO) { search(timeoutMs) }
        if (locations.isEmpty()) return@coroutineScope emptyList()
        locations.take(12)
            .map { location ->
                async(Dispatchers.IO) { runCatching { load(location) }.getOrNull() }
            }
            .awaitAll()
            .filterNotNull()
            .distinctBy { it.controlUrl }
            .sortedBy { it.name.lowercase() }
    }

    private fun search(timeoutMs: Long): List<String> {
        val ip = LanAddress.pick() ?: run {
            Log.i(TAG, "没有局域网 IPv4，跳过 SSDP")
            return emptyList()
        }
        val iface = LanAddress.interfaceFor(ip) ?: return emptyList()
        val lock = multicastLock()
        val socket = runCatching { MulticastSocket(0) }.getOrElse {
            Log.w(TAG, "MulticastSocket 创建失败", it)
            lock?.release()
            return emptyList()
        }
        val locations = linkedSetOf<String>()
        try {
            runCatching { socket.networkInterface = iface }
            runCatching { socket.timeToLive = 4 }
            socket.soTimeout = 300
            val group = InetAddress.getByName("239.255.255.250")
            val searches = listOf(
                "ST: urn:schemas-upnp-org:device:MediaRenderer:1",
                "ST: ssdp:all",
            )
            val requests = searches.map { st ->
                (
                    "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "$st\r\n\r\n"
                    ).toByteArray(Charsets.UTF_8)
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            var nextSend = 0L
            while (System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (now >= nextSend) {
                    requests.forEach { data ->
                        runCatching {
                            socket.send(DatagramPacket(data, data.size, group, SSDP_PORT))
                        }
                    }
                    nextSend = now + 900
                }
                val buffer = ByteArray(4096)
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val headers = parseSsdpHeaders(text)
                val st = (headers["st"] ?: headers["nt"]).orEmpty()
                val usn = headers["usn"].orEmpty()
                if (!st.contains("MediaRenderer", ignoreCase = true) &&
                    !usn.contains("MediaRenderer", ignoreCase = true)
                ) {
                    continue
                }
                headers["location"]?.takeIf { it.isNotBlank() }?.let { locations += it }
                if (locations.size >= 20) break
            }
            Log.i(TAG, "SSDP 收到 ${locations.size} 个设备")
        } finally {
            runCatching { socket.close() }
            runCatching { lock?.release() }
        }
        return locations.toList()
    }

    private fun load(location: String): DlnaRenderer? {
        val conn = runCatching {
            (URL(location).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 2_500
                readTimeout = 3_000
                setRequestProperty("User-Agent", USER_AGENT)
            }
        }.getOrNull() ?: return null
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val xml = conn.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8 * 1024)
                val out = StringBuilder()
                while (out.length < 512 * 1024) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    out.append(buffer, 0, n)
                }
                out.toString()
            }
            DlnaXml.parseDescription(location, xml)?.also {
                Log.i(TAG, "发现 ${it.name} · ${it.controlUrl}")
            }
        } catch (err: Exception) {
            Log.w(TAG, "读取设备描述失败：$location · ${err.message}")
            null
        } finally {
            conn.disconnect()
        }
    }

    @Suppress("DEPRECATION") // WifiManager：Android 10 起 getConnectionInfo 受限，但 MulticastLock 仍是官方 API
    private fun multicastLock(): WifiManager.MulticastLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifi?.createMulticastLock("dv-cast")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }.onFailure { Log.w(TAG, "MulticastLock 获取失败（不影响单播回复）", it) }.getOrNull()

    private companion object {
        const val TAG = "DvCast"
        const val SSDP_PORT = 1900
        const val USER_AGENT = "DVPlayer/1.0 UPnP/1.1 DLNADOC/1.50"
    }
}

/** SSDP 响应头 → 小写键的 map；第一行状态行忽略。 */
internal fun parseSsdpHeaders(text: String): Map<String, String> {
    val map = HashMap<String, String>()
    text.lineSequence().drop(1).forEach { raw ->
        val line = raw.trim()
        val index = line.indexOf(':')
        if (index <= 0) return@forEach
        map[line.substring(0, index).trim().lowercase()] = line.substring(index + 1).trim()
    }
    return map
}
