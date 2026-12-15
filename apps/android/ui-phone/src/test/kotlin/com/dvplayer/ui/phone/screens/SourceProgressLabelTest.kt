package com.dvplayer.ui.phone.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 详情页「资源」卡进度文字口径（item 409，与 TV 端 sourceProgressLabel
 * 同一条，钉住防两端漂移）：progress > 0.01 给「看过 x%」、否则「未看」。
 * 标记已看后 core 的 item_sources 按 is_watched 兜底回 progress=1.0
 * （飞牛标已看会把续播点 ts 清零），源卡必须显示「看过 100%」，
 * 不能被清零的 ts 打回「未看」。
 */
class SourceProgressLabelTest {

    @Test
    fun `标记已看后满进度显示看过百分之百`() {
        assertEquals("看过 100%", sourceProgressLabel(1.0))
    }

    @Test
    fun `部分进度显示看过百分比`() {
        assertEquals("看过 42%", sourceProgressLabel(0.42))
    }

    @Test
    fun `无进度显示未看`() {
        assertEquals("未看", sourceProgressLabel(0.0))
        // 0.01 及以下按未看（与 TV 端同阈）。
        assertEquals("未看", sourceProgressLabel(0.01))
    }
}