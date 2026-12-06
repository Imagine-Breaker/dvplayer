package com.dvplayer.ui.phone.danmaku

import com.dvplayer.ui.phone.player.danmakuContentRect
import com.dvplayer.ui.phone.player.danmakuEventTop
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
    fun `默认排版字号对应面板16px`() {
        val plan = DanmakuAss.plan(listOf(comment(1.0)), areaPercent = 50)
        assertEquals(DanmakuAss.DEFAULT_FONT_SIZE, plan.events.single().size)
        assertEquals(16, DanmakuAss.fontPx(plan.events.single().size))
    }

    @Test
    fun `区域缩小不缩字号`() {
        val comments = listOf(comment(1.0), comment(2.0, size = 12))
        fun sizes(area: Int) = Regex("""\\fs(\d+)""")
            .findAll(DanmakuAss.build(comments, areaPercent = area, fontSize = 48))
            .map { it.groupValues[1] }
            .toSet()
        assertEquals(sizes(100), sizes(25))
        assertTrue(sizes(25).contains("48"))
    }

    @Test
    fun `字号设置就是实际字号`() {
        fun size(fontSize: Int): Int {
            val ass = DanmakuAss.build(
                listOf(comment(1.0)),
                areaPercent = 100,
                fontSize = fontSize,
            )
            return Regex("""\\fs(\d+)""").find(ass)!!.groupValues[1].toInt()
        }
        assertEquals(48, size(48))
        assertEquals(54, size(54))
        assertEquals(18, size(18))
        // 脚本字号范围 18–54，越界值夹住。
        assertEquals(54, size(200))
        assertEquals(18, size(10))
        // 弹幕自带字号按比例跟着变：size=16 → 自带 32，仍是 32。
        assertTrue(DanmakuAss.build(listOf(comment(1.0, size = 16)), 100, 48).contains("\\fs32"))
    }

    @Test
    fun `面板像素与脚本字号互转`() {
        // 按 720p 基准：默认脚本 24 → 16px，范围 18–54 → 12–36px。
        assertEquals(24, DanmakuAss.DEFAULT_FONT_SIZE)
        assertEquals(16, DanmakuAss.fontPx(DanmakuAss.DEFAULT_FONT_SIZE))
        assertEquals(24, DanmakuAss.fontScript(16))
        assertEquals(32, DanmakuAss.fontPx(48))
        assertEquals(12, DanmakuAss.fontPx(18))
        assertEquals(36, DanmakuAss.fontPx(54))
        assertEquals(48, DanmakuAss.fontScript(32))
        assertEquals(18, DanmakuAss.fontScript(12))
        assertEquals(54, DanmakuAss.fontScript(36))
    }

    @Test
    fun `小区域靠多排几行而不是压小字`() {
        val ass = DanmakuAss.build((0 until 40).map { comment(it.toDouble()) }, areaPercent = 25)
        val ys = Regex("""\\move\(\d+,(\d+),""").findAll(ass)
            .map { it.groupValues[1].toInt() }
            .toSet().sorted()
        // 默认脚本 24 行距下限 46，1/4 档（270 脚本像素）排 5 行。
        assertEquals(5, ys.size)
        assertTrue(ys.last() <= 250)
    }

    @Test
    fun `底部弹幕锚点按区域底边且不打穿区域`() {
        val ass = DanmakuAss.build(listOf(comment(1.0, mode = 4)), 25)
        val y = Regex("""\\an2\\pos\(\d+,(\d+)\)""").find(ass)!!.groupValues[1].toInt()
        assertTrue(y > 0)
        assertTrue(y < (DanmakuAss.HEIGHT * 0.25).toInt())
    }

    @Test
    fun `内容矩形按宽高比居中并裁掉黑边`() {
        val r = danmakuContentRect(1200f, 720f, 2.39f, fill = false, stretch = false)
        assertEquals(1200f, r.width, 0.01f)
        assertEquals(1200f / 2.39f, r.height, 0.01f)
        assertEquals(0f, r.offsetX, 0.01f)
        assertTrue(r.offsetY > 0f)

        // Fill 是放大裁切：内容比屏幕高，上下偏移为负。
        val fill = danmakuContentRect(1200f, 720f, 2.39f, fill = true, stretch = false)
        assertEquals(720f * 2.39f, fill.width, 0.01f)
        assertEquals(720f, fill.height, 0.01f)
        assertTrue(fill.offsetX < 0f)
    }

    @Test
    fun `覆盖层顶部和底部锚点换算`() {
        assertEquals(5f, danmakuEventTop(5, 10.0, 1000.0, 60.0, 0.5f), 0.01f)
        // 底部：距底边 20、行距 60，缩放 0.5 后 top = (1000-20-60)*0.5。
        assertEquals(460f, danmakuEventTop(4, 20.0, 1000.0, 60.0, 0.5f), 0.01f)
    }

    @Test
    fun `行距跟随字号避免大字号压行`() {
        val normal = DanmakuAss.plan(listOf(comment(1.0)), 100, 48).lineHeight
        val large = DanmakuAss.plan(listOf(comment(1.0)), 100, 54).lineHeight
        assertTrue(large > normal * 1.1)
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
