package com.dvplayer.ui.phone.cast

import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** AVTransport 的 SOAP 动作，用本地 HTTP 服务代替电视。 */
class DlnaClientTest {

    private lateinit var server: TinyHttpServer
    private var lastAction = ""
    private var lastBody = ""
    private var failNext = false
    private val renderer get() = DlnaRenderer(
        name = "测试电视",
        location = "${server.baseUrl}/device.xml",
        controlUrl = "${server.baseUrl}/control",
        serviceType = "urn:schemas-upnp-org:service:AVTransport:1",
    )

    @Before
    fun setUp() {
        server = TinyHttpServer { _, path, headers, body ->
            if (path != "/control") {
                TinyHttpServer.Reply(404)
            } else {
                lastAction = (headers["soapaction"] ?: "").trim('"')
                lastBody = body.toString(Charsets.UTF_8)
                val action = lastAction.substringAfterLast('#')
                if (failNext) {
                    TinyHttpServer.Reply(
                        500,
                        mapOf("Content-Type" to "text/xml"),
                        fault().toByteArray(),
                    )
                } else {
                    val payload = when (action) {
                        "GetTransportInfo" ->
                            "<CurrentTransportState>PLAYING</CurrentTransportState>" +
                                "<CurrentTransportStatus>OK</CurrentTransportStatus>" +
                                "<CurrentSpeed>1</CurrentSpeed>"
                        "GetPositionInfo" ->
                            "<TrackDuration>00:02:00</TrackDuration><RelTime>00:00:15</RelTime>"
                        else -> ""
                    }
                    TinyHttpServer.Reply(
                        200,
                        mapOf("Content-Type" to "text/xml"),
                        envelope(action, payload).toByteArray(),
                    )
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `设置地址时带 SOAPAction 并转义 URL`() {
        DlnaClient(renderer).setAvTransportUri("http://192.168.1.2:1234/a.mp4?x=1&y=2")

        assertEquals(
            "urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI",
            lastAction,
        )
        assertTrue(lastBody.contains("<CurrentURI>http://192.168.1.2:1234/a.mp4?x=1&amp;y=2</CurrentURI>"))
        assertTrue(lastBody.contains("<CurrentURIMetaData>"))
        assertTrue(lastBody.contains("DIDL-Lite"))
    }

    @Test
    fun `读取电视状态与进度`() {
        val client = DlnaClient(renderer)
        assertEquals("PLAYING", client.transportInfo().state)
        val position = client.positionInfo()
        assertEquals(15_000L, position.positionMs)
        assertEquals(120_000L, position.durationMs)
    }

    @Test
    fun `电视返回 UPnP 错误时抛出可读消息`() {
        failNext = true
        val client = DlnaClient(renderer)
        var message = ""
        try {
            client.play()
        } catch (expected: IOException) {
            message = expected.message.orEmpty()
        }
        assertTrue("应当带错误码与描述：$message", message.contains("701"))
        assertTrue(message.contains("Transition not available"))
    }

    private fun envelope(action: String, payload: String): String =
        "<?xml version=\"1.0\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">" +
            "<s:Body><u:${action}Response xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
            payload +
            "</u:${action}Response></s:Body></s:Envelope>"

    private fun fault(): String =
        "<?xml version=\"1.0\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">" +
            "<s:Body><s:Fault><detail><UPnPError>" +
            "<errorCode>701</errorCode>" +
            "<errorDescription>Transition not available</errorDescription>" +
            "</UPnPError></detail></s:Fault></s:Body></s:Envelope>"
}
