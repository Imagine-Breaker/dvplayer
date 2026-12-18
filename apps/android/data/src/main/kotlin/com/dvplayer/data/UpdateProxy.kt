package com.dvplayer.data

import java.net.URL

/**
 * GitHub 加速代理：拼在 GitHub 地址前面（如
 * `https://gh-proxy.org/https://github.com/...`）。空 = 直连。
 *
 * 与桌面端（macOS / Windows）同一套语义：只代理 host 是 github.com /
 * api.github.com 的地址，别的域名原样返回。
 */
object UpdateProxy {

    /** 默认加速前缀：设置页「下载加速」的缺省值。 */
    const val DEFAULT = "https://gh-proxy.org/"

    /** 去掉首尾空白并补齐结尾斜杠；空串仍为空（= 直连）。 */
    fun normalized(raw: String?): String {
        val value = (raw ?: "").trim()
        if (value.isEmpty()) return ""
        return if (value.endsWith("/")) value else "$value/"
    }

    /** 只代理 GitHub 的地址；别的域名原样返回。 */
    fun apply(url: String, proxy: String?): String {
        val base = normalized(proxy)
        if (base.isEmpty()) return url
        val host = runCatching { URL(url).host }.getOrNull()
        if (host != "github.com" && host != "api.github.com") return url
        return base + url
    }
}