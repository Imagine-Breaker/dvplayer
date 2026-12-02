package com.dvplayer.ui.phone.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaXmlTest {

    @Test
    fun `解析设备描述里的 AVTransport 相对地址`() {
        val xml = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <friendlyName>客厅电视</friendlyName>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/upnp/control/AVTransport1</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        val renderer = DlnaXml.parseDescription("http://192.168.1.5:49152/description.xml", xml)
        assertEquals("客厅电视", renderer?.name)
        assertEquals("http://192.168.1.5:49152/upnp/control/AVTransport1", renderer?.controlUrl)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:1", renderer?.serviceType)
    }

    @Test
    fun `相对路径按 location 解析`() {
        val xml = """
            <root><device><friendlyName>盒子</friendlyName><serviceList><service>
            <serviceType>urn:schemas-upnp-org:service:AVTransport:2</serviceType>
            <controlURL>../avt/control</controlURL>
            </service></serviceList></device></root>
        """.trimIndent()

        val renderer = DlnaXml.parseDescription("http://10.0.0.2:8080/desc/device.xml", xml)
        assertEquals("http://10.0.0.2:8080/avt/control", renderer?.controlUrl)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:2", renderer?.serviceType)
    }

    @Test
    fun `没有 AVTransport 的设备不算渲染器`() {
        val xml = """
            <root><device><friendlyName>NAS</friendlyName><serviceList><service>
            <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
            <controlURL>/cd/control</controlURL>
            </service></serviceList></device></root>
        """.trimIndent()
        assertNull(DlnaXml.parseDescription("http://10.0.0.2/desc.xml", xml))
    }

    @Test
    fun `SOAP 请求转义地址里的 amp`() {
        val body = DlnaXml.soapEnvelope(
            "urn:schemas-upnp-org:service:AVTransport:1",
            "SetAVTransportURI",
            listOf(
                "InstanceID" to "0",
                "CurrentURI" to "http://192.168.1.2:1234/a.mp4?x=1&y=2",
            ),
        )
        assertTrue(body.contains("<u:SetAVTransportURI"))
        assertTrue(body.contains("http://192.168.1.2:1234/a.mp4?x=1&amp;y=2"))
        assertTrue(!body.contains("x=1&y=2"))
    }

    @Test
    fun `DLNA 时间解析`() {
        assertEquals(83_000L, DlnaXml.parseTime("00:01:23"))
        assertEquals(3_723_500L, DlnaXml.parseTime("01:02:03.500"))
        assertEquals(0L, DlnaXml.parseTime("NOT_IMPLEMENTED"))
        assertEquals(0L, DlnaXml.parseTime(""))
        assertEquals(0L, DlnaXml.parseTime("00:00:00"))
    }

    @Test
    fun `SOAP 错误取错误码与描述`() {
        val xml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body><s:Fault><detail><UPnPError>
                <errorCode>701</errorCode>
                <errorDescription>Transition not available</errorDescription>
              </UPnPError></detail></s:Fault></s:Body>
            </s:Envelope>
        """.trimIndent()
        assertEquals("701：Transition not available", DlnaXml.soapError(xml))
        assertNull(DlnaXml.soapError("<ok/>"))
    }

    @Test
    fun `SSDP 响应头按小写键解析`() {
        val response = """
            HTTP/1.1 200 OK
            CACHE-CONTROL: max-age=1800
            LOCATION: http://192.168.0.15:8098/device.xml
            ST: urn:schemas-upnp-org:device:MediaRenderer:1
            USN: uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1

        """.trimIndent()
        val headers = parseSsdpHeaders(response)
        assertEquals("http://192.168.0.15:8098/device.xml", headers["location"])
        assertTrue(headers["st"].orEmpty().contains("MediaRenderer"))
    }
}
