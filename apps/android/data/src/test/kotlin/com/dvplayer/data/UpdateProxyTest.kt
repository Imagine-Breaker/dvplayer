package com.dvplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * GitHub 加速代理的纯逻辑：默认值、归一化、域名过滤。
 *
 * 与桌面端（macOS / Windows）同一套语义：只代理 github.com / api.github.com，
 * 空代理 = 直连。联网那部分在 [UpdateCheckerTest] 里说明过，不在单测里跑。
 */
class UpdateProxyTest {

    @Test
    fun `默认加速是 gh-proxy org`() {
        assertEquals("https://gh-proxy.org/", UpdateProxy.DEFAULT)
    }

    @Test
    fun `归一化去空白并补齐结尾斜杠`() {
        assertEquals("", UpdateProxy.normalized(null))
        assertEquals("", UpdateProxy.normalized("   "))
        assertEquals("https://gh-proxy.org/", UpdateProxy.normalized("https://gh-proxy.org"))
        assertEquals("https://gh-proxy.org/", UpdateProxy.normalized(" https://gh-proxy.org/ "))
        assertEquals("http://127.0.0.1:7890/", UpdateProxy.normalized("http://127.0.0.1:7890"))
    }

    @Test
    fun `只代理 GitHub 的地址`() {
        val api = "https://api.github.com/repos/wurxxx/dvplayer/releases/latest"
        val download =
            "https://github.com/wurxxx/dvplayer/releases/download/v1/DVPlayer-Phone-1.0-arm64.apk"
        val proxy = UpdateProxy.DEFAULT

        assertEquals(proxy + api, UpdateProxy.apply(api, proxy))
        assertEquals(proxy + download, UpdateProxy.apply(download, proxy))
        // 前缀没带结尾斜杠也补齐。
        assertEquals("https://gh-proxy.org/" + api, UpdateProxy.apply(api, "https://gh-proxy.org"))
    }

    @Test
    fun `空代理直连且非 GitHub 域名原样返回`() {
        val api = "https://api.github.com/repos/wurxxx/dvplayer/releases/latest"
        assertEquals(api, UpdateProxy.apply(api, null))
        assertEquals(api, UpdateProxy.apply(api, ""))
        assertEquals(api, UpdateProxy.apply(api, "   "))

        // 资产 302 之后的实际下载域名不二次拼前缀。
        val redirected = "https://objects.githubusercontent.com/some/apk"
        assertEquals(redirected, UpdateProxy.apply(redirected, UpdateProxy.DEFAULT))
    }
}