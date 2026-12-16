package com.dvplayer.ui.tv

import com.dvplayer.core.IptvProgramme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 直播频道列表的纯逻辑口径：EPG 预览行、时间文案、延迟分档。
 *
 * 与手机侧 IptvScreen 同源（手机是语义基准）：预览行「正在播 / 下一档」、
 * 最近刷新时间、「从未刷新」、延迟颜色分档（<200ms 好 / ≥600ms 差）。
 * 批量口径也一致：EPG 取前 50 个频道、延迟测速取前 24 个。纯函数 JVM
 * 单测钉住（TvLiveListTest），文案变化会被那里拦下。
 */

/** EPG 预览的批量上限（同手机侧：前 50 个频道）。 */
internal const val tvLiveEpgLimit = 50

/** 延迟测速的批量上限（同手机侧：前 24 个频道）。 */
internal const val tvLiveProbeLimit = 24

/** 搜索词防抖窗口（毫秒，同手机侧 IptvScreen 的 280ms）。 */
internal const val tvLiveQueryDebounceMs = 280L

/** 延迟分档：行内延迟值的语义色（好 / 常规 / 差）。 */
internal enum class TvLiveLatencyTone { Fast, Normal, Slow }

/**
 * 延迟毫秒 → 分档（同手机侧阈值）：<200ms [TvLiveLatencyTone.Fast]，
 * ≥600ms [TvLiveLatencyTone.Slow]，其余 [TvLiveLatencyTone.Normal]。
 */
internal fun tvLiveLatencyTone(latencyMs: Long): TvLiveLatencyTone = when {
    latencyMs < 200 -> TvLiveLatencyTone.Fast
    latencyMs >= 600 -> TvLiveLatencyTone.Slow
    else -> TvLiveLatencyTone.Normal
}

/**
 * EPG 预览行文案（同手机侧 previewLine）：有正在播的节目给「正在播：标题
 * 起–止」（无结束时间只给标题），否则给下一个未开播档「下一档：标题 起」；
 * 没有可用节目返回 null。[nowMs] 显式入参便于测试。
 */
internal fun tvLivePreviewLine(
    items: List<IptvProgramme>?,
    nowMs: Long,
    todayMs: Long,
): String? {
    if (items.isNullOrEmpty()) return null
    val current = items.lastOrNull { item ->
        val end = item.endMs ?: (item.startMs + 3_600_000)
        item.startMs <= nowMs && end > nowMs
    }
    if (current != null) {
        val end = current.endMs?.let { tvLiveClock(it, todayMs) }
        return if (end != null) {
            "正在播：${current.title}  ${tvLiveClock(current.startMs, todayMs)}–$end"
        } else {
            "正在播：${current.title}"
        }
    }
    val next = items.firstOrNull { it.startMs > nowMs } ?: return null
    return "下一档：${next.title}  ${tvLiveClock(next.startMs, todayMs)}"
}

/** 钟点文案（同手机侧 clock）：今天只给 HH:mm，跨天给 MM-dd HH:mm。 */
internal fun tvLiveClock(ms: Long, todayMs: Long): String {
    val todayFormat = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val today = todayFormat.format(Date(todayMs))
    val day = todayFormat.format(Date(ms))
    val pattern = if (day == today) "HH:mm" else "MM-dd HH:mm"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
}

/** 最近刷新时间文案（同手机侧 timeLabel）：从未刷新 / MM-dd HH:mm。 */
internal fun tvLiveTimeLabel(ms: Long): String {
    if (ms <= 0) return "从未刷新"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}