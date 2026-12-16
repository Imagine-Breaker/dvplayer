package com.dvplayer.ui.tv

import com.dvplayer.core.IptvSubscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 直播订阅表单纯逻辑的单测：配置链接校验（[tvLiveUrlError]）、刷新间隔
 * 九档与文案（[tvLiveIntervals] / [tvRefreshLabel]）、表单默认值与
 * 落回订阅的 trim 口径。这些决定表单里「保存前拦下什么、落盘什么」，
 * 口径与手机侧 IptvEditSheet 同源，文案变化会被这里钉住。
 */
class TvLiveFormTest {

    // ------------------------------------------------------------ 配置链接校验

    @Test
    fun `空链接报请填写`() {
        assertEquals("请填写配置链接。", tvLiveUrlError(""))
        assertEquals("请填写配置链接。", tvLiveUrlError("   "))
    }

    @Test
    fun `非 HTTP-S 链接报前缀错`() {
        assertEquals("配置链接必须是 HTTP(S) 地址。", tvLiveUrlError("ftp://a.m3u"))
        assertEquals("配置链接必须是 HTTP(S) 地址。", tvLiveUrlError("example.com/live.m3u"))
        assertEquals("配置链接必须是 HTTP(S) 地址。", tvLiveUrlError("htp://a.m3u"))
    }

    @Test
    fun `HTTP-S 链接通过校验`() {
        assertNull(tvLiveUrlError("http://a.m3u"))
        assertNull(tvLiveUrlError("https://example.com/live.m3u?token=x"))
        // 同手机侧：先 trim 再校验，前后空格不拦。
        assertNull(tvLiveUrlError("  https://example.com/live.m3u  "))
    }

    // ------------------------------------------------------------ 刷新间隔档位

    @Test
    fun `刷新间隔是九档`() {
        assertEquals(listOf(15, 30, 60, 180, 360, 720, 1440, 2880, 10080), tvLiveIntervals)
    }

    @Test
    fun `间隔文案按天小时分钟取整档`() {
        assertEquals("每 15 分钟", tvRefreshLabel(15))
        assertEquals("每 1 小时", tvRefreshLabel(60))
        assertEquals("每 3 小时", tvRefreshLabel(180))
        assertEquals("每 12 小时", tvRefreshLabel(720))
        assertEquals("每 1 天", tvRefreshLabel(1440))
        assertEquals("每 2 天", tvRefreshLabel(2880))
        assertEquals("每 7 天", tvRefreshLabel(10080))
    }

    // ------------------------------------------------------------ 表单默认值

    @Test
    fun `新增表单默认值对齐核心订阅`() {
        val values = tvLiveFormValuesOf(null)
        assertEquals("", values.url)
        assertEquals("", values.name)
        assertEquals("", values.epgUrl)
        assertEquals("", values.userAgent)
        assertEquals("", values.referer)
        assertEquals("", values.proxy)
        // 默认开自动刷新、间隔 1440 分钟（同 IptvSubscription 的默认）。
        assertTrue(values.autoRefresh)
        assertEquals(24 * 60, values.refreshMinutes)
        assertFalse(values.headersForSource)
        assertFalse(values.hidePreview)
        assertFalse(values.hideLatency)
        assertFalse(values.hideLogo)
        assertFalse(values.hideGroups)
    }

    @Test
    fun `编辑表单以订阅为种子`() {
        val sub = IptvSubscription(
            id = "s1",
            name = "我的订阅",
            url = "https://a.m3u",
            epgUrl = "https://e.xml",
            userAgent = "ua",
            referer = "rf",
            proxy = "http://127.0.0.1:7890",
            headersForSource = true,
            autoRefresh = false,
            refreshMinutes = 30,
            hidePreview = true,
            hideLatency = true,
            hideLogo = true,
            hideGroups = true,
        )
        val values = tvLiveFormValuesOf(sub)
        assertEquals(sub.url, values.url)
        assertEquals(sub.name, values.name)
        assertEquals(sub.epgUrl, values.epgUrl)
        assertEquals(sub.userAgent, values.userAgent)
        assertEquals(sub.referer, values.referer)
        assertEquals(sub.proxy, values.proxy)
        assertTrue(values.headersForSource)
        assertFalse(values.autoRefresh)
        assertEquals(30, values.refreshMinutes)
        assertTrue(values.hidePreview)
        assertTrue(values.hideLatency)
        assertTrue(values.hideLogo)
        assertTrue(values.hideGroups)
    }

    @Test
    fun `表单值落回订阅按手机口径 trim 且保留其余字段`() {
        val sub = IptvSubscription(
            id = "s1",
            name = "旧名",
            url = "https://old.m3u",
            // 多行自定义 Header 本期表单不编辑：落盘时原样保留。
            headers = "X-A=1\nX-B=2",
            lastStatus = "ready",
        )
        val saved = sub.withFormValues(
            TvLiveFormValues(
                url = "  https://a.m3u  ",
                name = "  新名  ",
                epgUrl = "   ",
                userAgent = " ua ",
                referer = " rf ",
                proxy = " http://p ",
                headersForSource = true,
                autoRefresh = false,
                refreshMinutes = 10080,
                hideGroups = true,
            ),
        )
        assertEquals("https://a.m3u", saved.url)
        assertEquals("新名", saved.name)
        // 纯空白的可选字段 trim 成空串（= 不填）。
        assertEquals("", saved.epgUrl)
        assertEquals("ua", saved.userAgent)
        assertEquals("rf", saved.referer)
        assertEquals("http://p", saved.proxy)
        assertTrue(saved.headersForSource)
        assertFalse(saved.autoRefresh)
        assertEquals(10080, saved.refreshMinutes)
        assertTrue(saved.hideGroups)
        // 表单不碰的字段原样保留。
        assertEquals("s1", saved.id)
        assertEquals("X-A=1\nX-B=2", saved.headers)
        assertEquals("ready", saved.lastStatus)
    }
}