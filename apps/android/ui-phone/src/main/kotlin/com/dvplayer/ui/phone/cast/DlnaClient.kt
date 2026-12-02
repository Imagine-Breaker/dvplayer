package com.dvplayer.ui.phone.cast

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * AVTransport 的最小客户端。
 *
 * SOAP 动作只有投屏需要的几个：设地址、播放、暂停、停止、跳转、读状态。
 * 所有调用都是阻塞网络请求，调用方必须放到工作线程。
 */
internal class DlnaClient(private val renderer: DlnaRenderer) {

    data class TransportInfo(val state: String)

    data class PositionInfo(val positionMs: Long, val durationMs: Long)

    fun setAvTransportUri(uri: String) {
        post(
            "SetAVTransportURI",
            listOf(
                "InstanceID" to "0",
                "CurrentURI" to uri,
                "CurrentURIMetaData" to metadata(uri),
            ),
        )
    }

    fun play() = post(
        "Play",
        listOf("InstanceID" to "0", "Speed" to "1"),
    )

    fun pause() = post("Pause", listOf("InstanceID" to "0"))

    fun stop() = post("Stop", listOf("InstanceID" to "0"))

    fun seek(positionMs: Long) = post(
        "Seek",
        listOf(
            "InstanceID" to "0",
            "Unit" to "REL_TIME",
            "Target" to formatTime(positionMs),
        ),
    )

    fun transportInfo(): TransportInfo {
        val body = post("GetTransportInfo", listOf("InstanceID" to "0"))
        return TransportInfo(DlnaXml.soapText(body, "CurrentTransportState").orEmpty())
    }

    fun positionInfo(): PositionInfo {
        val body = post("GetPositionInfo", listOf("InstanceID" to "0"))
        return PositionInfo(
            positionMs = DlnaXml.parseTime(DlnaXml.soapText(body, "RelTime")),
            durationMs = DlnaXml.parseTime(DlnaXml.soapText(body, "TrackDuration")),
        )
    }

    private fun post(action: String, args: List<Pair<String, String>>): String {
        val body = DlnaXml.soapEnvelope(renderer.serviceType, action, args)
            .toByteArray(Charsets.UTF_8)
        val conn = (URL(renderer.controlUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 5_000
            requestMethod = "POST"
            doOutput = true
            setFixedLengthStreamingMode(body.size)
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPAction", "\"${renderer.serviceType}#$action\"")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Connection", "close")
        }
        return try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val text = runCatching {
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }
                    .orEmpty()
            }.getOrDefault("")
            if (code !in 200..299) {
                throw IOException(
                    DlnaXml.soapError(text)?.let { "$action 失败：$it" }
                        ?: "$action 失败：HTTP $code",
                )
            }
            DlnaXml.soapError(text)?.let { throw IOException("$action 失败：$it") }
            text
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 最简单的 DIDL-Lite 元数据。
     *
     * 多数电视只认 CurrentURI，但少数（部分索尼 / 三星）没有元数据就不播；
     * 这里给一个通用 `http-get:*:*:*`，不锁死 MIME。
     */
    private fun metadata(uri: String): String =
        "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>DVPlayer</dc:title>" +
            "<upnp:class>object.item.videoItem</upnp:class>" +
            "<res protocolInfo=\"http-get:*:*:*\">${xmlEscape(uri)}</res>" +
            "</item></DIDL-Lite>"

    private fun xmlEscape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun formatTime(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000).toInt()
        return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    }

    private companion object {
        const val USER_AGENT = "DVPlayer/1.0 UPnP/1.1 DLNADOC/1.50"
    }
}
