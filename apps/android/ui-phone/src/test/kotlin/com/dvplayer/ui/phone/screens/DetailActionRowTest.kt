package com.dvplayer.ui.phone.screens

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 操作行等宽列口径：收藏 / 从头播放 / 标记已看 /
 * 轨道钮四列等宽 [ActionColumnWidth] = 56dp，轨道钮标签写死「音轨」/「字幕」。
 *
 * 断言覆盖：4 钮态总宽 248dp 不超 360dp 小屏可用宽（320dp）——等宽列在常见
 * 屏宽上都不换行不截断；最长标签「从头播放 / 标记已看」（四字 @ Micro ≈ 46dp）
 * 在 56dp 列里完整放下；等宽列不窄于圆钮直径 44dp（圆钮不被裁）。
 */
class DetailActionRowTest {

    @Test
    fun `四钮态总宽不超360dp小屏可用宽`() {
        // 4×56 + 3×8 = 248dp；360dp 屏扣左右 20dp 边距 = 320dp 可用。
        assertEquals(248.dp, actionRowWidth(columnCount = 4))
        assertTrue(actionRowWidth(4) <= 320.dp)
    }

    @Test
    fun `五钮态总宽不超360dp小屏可用宽`() {
        // 5×56 + 4×8 = 312dp；360dp 屏扣左右 20dp 边距 = 320dp 可用。
        assertEquals(312.dp, actionRowWidth(columnCount = 5))
        assertTrue(actionRowWidth(5) <= 320.dp)
    }

    @Test
    fun `三钮态总宽184dp`() {
        // 3×56 + 2×8 = 184dp。
        assertEquals(184.dp, actionRowWidth(columnCount = 3))
    }

    @Test
    fun `等宽列不窄于圆钮直径`() {
        // 列宽窄于圆钮 44dp 时圆钮本身会被裁。
        assertTrue(ActionColumnWidth >= 44.dp)
    }

    @Test
    fun `最长固定标签在等宽列里完整放下`() {
        // 「从头播放 / 标记已看」四字 CJK @ Micro（11.5sp）行宽 ≈ 46dp，
        // 56dp 等宽列留 ~10dp 余量，完整不截断。
        assertTrue(ActionColumnWidth >= 46.dp)
    }

    @Test
    fun `零钮返回零宽`() {
        assertEquals(0.dp, actionRowWidth(columnCount = 0))
    }
}