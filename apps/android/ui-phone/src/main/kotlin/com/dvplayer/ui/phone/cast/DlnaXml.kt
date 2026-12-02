package com.dvplayer.ui.phone.cast

import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource

/** 一个可投屏的 DLNA 渲染器（电视 / 盒子）。 */
data class DlnaRenderer(
    val name: String,
    /** 设备描述文件的地址，用来解析服务列表。 */
    val location: String,
    /** AVTransport 的 SOAP 控制地址（已按 location 解析成绝对地址）。 */
    val controlUrl: String,
    /** `urn:schemas-upnp-org:service:AVTransport:1`（部分设备是 `:2`）。 */
    val serviceType: String,
)

/**
 * DLNA 的 XML：设备描述、SOAP 请求 / 响应。
 *
 * 用 JDK 自带的 DOM（Android 上同样可用），不依赖 Android 的 XmlPullParser——
 * 这样纯 JVM 单测不需要 Robolectric，拿真实设备描述就能跑。
 */
internal object DlnaXml {

    /** 从设备描述里找 AVTransport 服务；没有就返回 null（不是渲染器）。 */
    fun parseDescription(location: String, xml: String): DlnaRenderer? {
        val doc = parse(xml) ?: return null
        val name = firstText(doc, "friendlyName")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "DLNA 设备"
        val services = doc.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val service = services.item(i) as? Element ?: continue
            val type = childText(service, "serviceType")?.trim().orEmpty()
            if (!type.contains(":service:AVTransport:")) continue
            val control = childText(service, "controlURL")?.trim().orEmpty()
            if (control.isEmpty()) continue
            val resolved = resolve(location, control) ?: continue
            return DlnaRenderer(name, location, resolved, type)
        }
        return null
    }

    /** SOAP 1.1 请求体。参数按 DLNA 的惯例用简单子元素，值做 XML 转义。 */
    fun soapEnvelope(
        serviceType: String,
        action: String,
        args: List<Pair<String, String>> = emptyList(),
    ): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<s:Envelope s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\" ")
        append("xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">")
        append("<s:Body>")
        append("<u:").append(action).append(" xmlns:u=\"").append(serviceType).append("\">")
        args.forEach { (key, value) ->
            append("<").append(key).append(">")
            append(escape(value))
            append("</").append(key).append(">")
        }
        append("</u:").append(action).append(">")
        append("</s:Body></s:Envelope>")
    }

    /** 取 SOAP 响应里某个元素（如 `CurrentTransportState`）的文本。 */
    fun soapText(xml: String, tag: String): String? {
        val doc = parse(xml) ?: return null
        return firstText(doc, tag)?.trim()
    }

    /** UPnP 错误（HTTP 500 的 fault 或 200 里的 UPnPError）。 */
    fun soapError(xml: String): String? {
        val doc = parse(xml) ?: return null
        val code = firstText(doc, "errorCode")?.trim()
        val desc = firstText(doc, "errorDescription")?.trim()
        if (code.isNullOrEmpty() && desc.isNullOrEmpty()) return null
        return listOfNotNull(code?.takeIf { it.isNotEmpty() }, desc?.takeIf { it.isNotEmpty() })
            .joinToString("：")
    }

    /** `00:01:23` / `00:01:23.500` → 毫秒；`NOT_IMPLEMENTED` / 空串当 0。 */
    fun parseTime(text: String?): Long {
        val value = text?.trim().orEmpty()
        if (value.isEmpty() || value.startsWith("NOT_IMPLEMENTED")) return 0
        val parts = value.split(':')
        if (parts.size != 3) return 0
        return runCatching {
            val hours = parts[0].toLong()
            val minutes = parts[1].toLong()
            val seconds = parts[2].toDouble()
            ((hours * 3600 + minutes * 60) * 1000 + (seconds * 1000).toLong())
                .coerceAtLeast(0)
        }.getOrDefault(0)
    }

    private fun resolve(base: String, path: String): String? =
        runCatching { java.net.URI(base).resolve(path.trim()).toString() }.getOrNull()

    private fun childText(parent: Element, tag: String): String? {
        val children = parent.getElementsByTagName(tag)
        if (children.length == 0) return null
        return children.item(0)?.textContent
    }

    private fun firstText(doc: Document, tag: String): String? {
        val nodes = doc.getElementsByTagName(tag)
        if (nodes.length == 0) return null
        return nodes.item(0)?.textContent
    }

    private fun parse(xml: String): Document? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            // 设备描述来自局域网，禁止 DOCTYPE / 外部实体，别把 XXE 带进来。
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
    }.getOrNull()

    private fun escape(text: String): String = buildString(text.length) {
        text.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
