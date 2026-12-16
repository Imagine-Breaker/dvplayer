package com.dvplayer.ui.tv

import com.dvplayer.core.IptvSubscription

/**
 * 直播订阅表单的纯逻辑口径：字段集、校验、刷新间隔档位与文案。
 *
 * 与手机侧 IptvEditSheet 同源（手机是语义基准）：配置链接必填、
 * 校验非空 + http(s) 前缀；名称留空用核心默认「直播订阅」；刷新间隔
 * 九档（15 分钟 – 7 天）。多行自定义 Header 首期不做，表单只留
 * User-Agent / Referer / 代理。口径全部是纯函数，JVM 单测钉住
 * （TvLiveFormTest），文案变化会被那里拦下。
 */

/** 刷新间隔九档（分钟），同手机侧：15 分钟 – 7 天。 */
internal val tvLiveIntervals = listOf(15, 30, 60, 180, 360, 720, 1440, 2880, 10080)

/** 间隔文案（同手机侧 refreshLabel 口径）：整天优先、再小时、否则分钟。 */
internal fun tvRefreshLabel(minutes: Int): String = when {
    minutes % (24 * 60) == 0 -> "每 ${minutes / (24 * 60)} 天"
    minutes % 60 == 0 -> "每 ${minutes / 60} 小时"
    else -> "每 $minutes 分钟"
}

/**
 * 配置链接保存前校验（同手机侧口径）：trim 后非空 + http(s) 前缀。
 * null = 通过，否则是表单里就地给出的报错文案。
 */
internal fun tvLiveUrlError(address: String): String? {
    val text = address.trim()
    return when {
        text.isEmpty() -> "请填写配置链接。"
        !text.startsWith("http://") && !text.startsWith("https://") -> "配置链接必须是 HTTP(S) 地址。"
        else -> null
    }
}

/**
 * 表单全部可编辑字段的值。字段集同手机侧 IptvEditSheet（多行自定义
 * Header 首期不做）；默认值对齐 [IptvSubscription]（自动刷新开、1440 分钟）。
 */
data class TvLiveFormValues(
    val url: String = "",
    val name: String = "",
    val epgUrl: String = "",
    val userAgent: String = "",
    val referer: String = "",
    val proxy: String = "",
    val headersForSource: Boolean = false,
    val autoRefresh: Boolean = true,
    val refreshMinutes: Int = 24 * 60,
    val hidePreview: Boolean = false,
    val hideLatency: Boolean = false,
    val hideLogo: Boolean = false,
    val hideGroups: Boolean = false,
)

/** 以订阅为种子生成表单值；null（新增）给全默认。 */
internal fun tvLiveFormValuesOf(initial: IptvSubscription?): TvLiveFormValues = TvLiveFormValues(
    url = initial?.url.orEmpty(),
    name = initial?.name.orEmpty(),
    epgUrl = initial?.epgUrl.orEmpty(),
    userAgent = initial?.userAgent.orEmpty(),
    referer = initial?.referer.orEmpty(),
    proxy = initial?.proxy.orEmpty(),
    headersForSource = initial?.headersForSource ?: false,
    autoRefresh = initial?.autoRefresh ?: true,
    refreshMinutes = initial?.refreshMinutes ?: 24 * 60,
    hidePreview = initial?.hidePreview ?: false,
    hideLatency = initial?.hideLatency ?: false,
    hideLogo = initial?.hideLogo ?: false,
    hideGroups = initial?.hideGroups ?: false,
)

/**
 * 表单值落回订阅：trim 口径同手机侧（名称 / 链接 / 节目单 / UA /
 * Referer / 代理）。多行 Header、id、频道缓存等表单不碰的字段原样保留。
 */
internal fun IptvSubscription.withFormValues(values: TvLiveFormValues): IptvSubscription = copy(
    name = values.name.trim(),
    url = values.url.trim(),
    epgUrl = values.epgUrl.trim(),
    userAgent = values.userAgent.trim(),
    referer = values.referer.trim(),
    proxy = values.proxy.trim(),
    headersForSource = values.headersForSource,
    autoRefresh = values.autoRefresh,
    refreshMinutes = values.refreshMinutes,
    hidePreview = values.hidePreview,
    hideLatency = values.hideLatency,
    hideLogo = values.hideLogo,
    hideGroups = values.hideGroups,
)

/**
 * 表单里的一个可输入字段：决定键盘的符号层与中文层（同 [TvSourceField]
 * 的口径）。名称开拼音候选层（要能输中文），其余字段开符号层（地址 /
 * 代理要打得出了 `. : /`）。
 */
internal enum class TvLiveField(
    val label: String,
    val symbols: Boolean = true,
    val chinese: Boolean = false,
) {
    Url("配置链接"),
    Name("配置名称", symbols = false, chinese = true),
    Epg("节目单地址"),
    UserAgent("User-Agent"),
    Referer("Referer"),
    Proxy("代理"),
}