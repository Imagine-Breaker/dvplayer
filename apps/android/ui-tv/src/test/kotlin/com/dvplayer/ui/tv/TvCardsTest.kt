package com.dvplayer.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 卡片剩余时间角标的短写法单测：不到 1 小时按分钟报，超过按
 * 「小时 + 分」。观看页记录卡与首页续播卡共用这个口径。
 */
class TvCardsTest {

    @Test
    fun `不到一分钟也报剩 1 分钟`() {
        assertEquals("剩 1 分钟", remainingLabel(0))
        assertEquals("剩 1 分钟", remainingLabel(30))
        assertEquals("剩 1 分钟", remainingLabel(59))
    }

    @Test
    fun `一小时以下按分钟整除报`() {
        assertEquals("剩 1 分钟", remainingLabel(60))
        assertEquals("剩 2 分钟", remainingLabel(120))
        assertEquals("剩 59 分钟", remainingLabel(3599))
    }

    @Test
    fun `一小时以上报小时加分`() {
        assertEquals("剩 1 小时 0 分", remainingLabel(3600))
        assertEquals("剩 1 小时 1 分", remainingLabel(3660))
        assertEquals("剩 2 小时 30 分", remainingLabel(9000))
    }

    @Test
    fun `负数按不到一分钟报`() {
        // 调用方传入「时长 - 位置」，位置越界时可能为负：口径与 0 一致。
        assertEquals("剩 1 分钟", remainingLabel(-5))
    }
}
