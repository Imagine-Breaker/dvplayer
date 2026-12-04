package com.dvplayer.ui.phone.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuAssTest {

    private fun comment(
        time: Double,
        mode: Int = 1,
        size: Int = 0,
        color: Int = 0xFFFFFF,
        text: String = "弹幕",
    ) = DanmakuComment(time = time, mode = mode, size = size, color = color, text = text)

    @Test
    fun `build 输出 ASS 头与事件`() {
        val ass = DanmakuAss.build(
            listOf(comment(1.0), comment(2.0, mode = 5, text = "顶部"), comment(3.0, mode = 4, text = "底部")),
            areaPercent = 50,
        )
        assertTrue(ass.contains("[Script Info]"))
        assertTrue(ass.contains("[V4+ Styles]"))
        assertTrue(ass.contains("[Events]"))
        assertTrue(ass.contains("Style: DM,"))
        // 三个模式各一条 Dialogue。
        assertEquals(3, ass.lines().count { it.startsWith("Dialogue:") })
        assertTrue(ass.contains("\\move("))
        assertTrue(ass.contains("\\an8"))
        assertTrue(ass.contains("\\an2"))
    }

    @Test
    fun `颜色按 ASS BGR 顺序输出`() {
        // 0xRRGGBB = 红 → &H000000FF&（ASS 是 BGR）
        val ass = DanmakuAss.build(listOf(comment(1.0, color = 0xFF0000)), areaPercent = 100)
        assertTrue(ass.contains("\\c&H000000FF&"))
    }

    @Test
    fun `区域越小滚动行越靠上`() {
        fun maxScrollY(area: Int): Int {
            val ass = DanmakuAss.build(
                (0 until 40).map { comment(it.toDouble()) },
                areaPercent = area,
            )
            return Regex("""\\move\(\d+,(\d+),""").findAll(ass)
                .map { it.groupValues[1].toInt() }
                .maxOrNull() ?: 0
        }
        assertTrue(maxScrollY(25) < maxScrollY(100))
    }

    @Test
    fun `均匀取样保留头尾且不超过上限`() {
        val all = (0 until 2500).map { comment(it.toDouble(), text = "c$it") }
        val sampled = DanmakuAss.uniformSample(all, 1000)
        assertEquals(1000, sampled.size)
        assertEquals(all.first(), sampled.first())
        // 最后一条是抽样出的靠近尾部的一条，时间应接近尾部。
        assertTrue(sampled.last().time > all.last().time - 30)
    }

    @Test
    fun `少于上限时原样返回`() {
        val all = (0 until 10).map { comment(it.toDouble()) }
        assertEquals(all, DanmakuAss.uniformSample(all, 1000))
    }

    @Test
    fun `文本里的花括号和反斜杠被替换`() {
        val ass = DanmakuAss.build(listOf(comment(1.0, text = "a{b}c\\d")), areaPercent = 100)
        assertFalse(ass.contains("a{b}c\\d"))
        assertTrue(ass.contains("a｛b｝c／d"))
    }

    @Test
    fun `空文本被跳过`() {
        val ass = DanmakuAss.build(listOf(comment(1.0, text = "   ")), areaPercent = 100)
        assertEquals(0, ass.lines().count { it.startsWith("Dialogue:") })
    }
}
