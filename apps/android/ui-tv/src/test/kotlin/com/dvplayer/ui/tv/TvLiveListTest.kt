package com.dvplayer.ui.tv

import com.dvplayer.core.IptvProgramme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 直播频道列表纯逻辑口径（同手机侧 IptvScreen）：EPG 预览行的「正在播 /
 * 下一档」判定、钟点与最近刷新文案、延迟分档阈值、批量上限与防抖窗口。
 * 文案变化会被这里拦下。
 */
class TvLiveListTest {

    // 固定「现在」：按宿主时区构造 12:00 整（HH:mm 断言与宿主时区无关地
    // 成立），所有时刻都由它做相对偏移。
    private val now = java.util.Calendar.getInstance().apply {
        set(2026, java.util.Calendar.DECEMBER, 16, 12, 0, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val oneHour = 3_600_000L

    private fun programme(
        title: String,
        startOffsetMs: Long,
        endOffsetMs: Long? = null,
    ) = IptvProgramme(
        title = title,
        startMs = now + startOffsetMs,
        endMs = endOffsetMs?.let { now + it },
    )

    // ------------------------------------------------------------ 预览行

    @Test
    fun `preview line shows current programme with time range`() {
        val line = tvLivePreviewLine(
            listOf(programme("新闻联播", -oneHour, oneHour)),
            now,
            now,
        )
        assertEquals("正在播：新闻联播", line?.substringBefore("  "))
        assert(line!!.contains("–")) { "应带起止钟点：$line" }
    }

    @Test
    fun `preview line without end time drops the range`() {
        val line = tvLivePreviewLine(listOf(programme("无终场节目", -600_000)), now, now)
        assertEquals("正在播：无终场节目", line)
    }

    @Test
    fun `preview line falls back to the next upcoming programme`() {
        val line = tvLivePreviewLine(
            listOf(
                programme("已结束", -2 * oneHour, -oneHour),
                programme("即将播出", oneHour, 2 * oneHour),
            ),
            now,
            now,
        )
        assertEquals("下一档：即将播出", line?.substringBefore("  "))
    }

    @Test
    fun `preview line picks the latest running programme`() {
        // 两档同时在播（重叠数据）：取最后一档（同手机 lastOrNull 口径）。
        val line = tvLivePreviewLine(
            listOf(
                programme("甲台节目", -2 * oneHour, oneHour),
                programme("乙台节目", -oneHour, oneHour),
            ),
            now,
            now,
        )
        assert(line!!.startsWith("正在播：乙台节目")) { "实际：$line" }
    }

    @Test
    fun `preview line is null for empty or fully past items`() {
        assertNull(tvLivePreviewLine(null, now, now))
        assertNull(tvLivePreviewLine(emptyList(), now, now))
        assertNull(
            tvLivePreviewLine(listOf(programme("旧节目", -3 * oneHour, -2 * oneHour)), now, now),
        )
    }

    @Test
    fun `preview line defaults one hour when end time missing for range check`() {
        // 无 endMs 的节目按 1 小时折算仍在播；超过 1 小时则视为已结束。
        assertNull(tvLivePreviewLine(listOf(programme("久远的", -2 * oneHour)), now, now))
        assert(tvLivePreviewLine(listOf(programme("刚开播", -30 * 60000)), now, now)
            ?.startsWith("正在播：刚开播") == true)
    }

    // ------------------------------------------------------------ 钟点与时间文案

    @Test
    fun `clock shows only hour-minute for today`() {
        assertEquals("12:00", tvLiveClock(now, now))
    }

    @Test
    fun `clock carries the date across days`() {
        val tomorrow = now + 24 * 3_600_000L
        val line = tvLiveClock(tomorrow, now)
        // 跨天给 MM-dd HH:mm：比当天的 HH:mm 长出日期前缀，钟点仍是整点。
        assert(line.length > "12:00".length) { "跨天应带日期：$line" }
        assert(line.endsWith("12:00")) { "钟点应保留：$line" }
    }

    @Test
    fun `time label marks never refreshed`() {
        assertEquals("从未刷新", tvLiveTimeLabel(0))
        assertEquals("从未刷新", tvLiveTimeLabel(-1))
        val label = tvLiveTimeLabel(now)
        assert(label.matches(Regex("\\d{2}-\\d{2} \\d{2}:\\d{2}"))) { "实际：$label" }
    }

    // ------------------------------------------------------------ 延迟分档

    @Test
    fun `latency tone thresholds match phone`() {
        assertEquals(TvLiveLatencyTone.Fast, tvLiveLatencyTone(0))
        assertEquals(TvLiveLatencyTone.Fast, tvLiveLatencyTone(199))
        assertEquals(TvLiveLatencyTone.Normal, tvLiveLatencyTone(200))
        assertEquals(TvLiveLatencyTone.Normal, tvLiveLatencyTone(599))
        assertEquals(TvLiveLatencyTone.Slow, tvLiveLatencyTone(600))
        assertEquals(TvLiveLatencyTone.Slow, tvLiveLatencyTone(9999))
    }

    // ------------------------------------------------------------ 批量口径

    @Test
    fun `batch limits and debounce window match phone`() {
        assertEquals(50, tvLiveEpgLimit)
        assertEquals(24, tvLiveProbeLimit)
        assertEquals(280L, tvLiveQueryDebounceMs)
    }

    // ------------------------------------------------------------ 台标限长读流

    @Test
    fun `bounded read returns payload under the limit`() {
        val payload = ByteArray(40 * 1024) { (it % 251).toByte() }
        val read = readBoundedLogo(payload.inputStream(), 64 * 1024)
        assert(read != null && read.contentEquals(payload)) { "限长内应原样返回" }
    }

    @Test
    fun `bounded read rejects payload over the limit`() {
        val payload = ByteArray(70 * 1024)
        assertNull(readBoundedLogo(payload.inputStream(), 64 * 1024))
    }
}