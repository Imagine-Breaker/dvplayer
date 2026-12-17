package com.dvplayer.ui.phone.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 章节刻度派生与命中 / 抽稀（Windows ChaptersTests / macOS ChaptersTests 同构，
 * 覆盖同一组场景；Android 引擎层已把 chapter-list 解析成 [PlayerChapter]，
 * 没有解析层用例）：
 * 1. 刻度绘制清单：起点为 0 的首章不画、越界不画、密集抽稀；
 * 2. 点击命中：刻度附近取最近章、半径外不命中、无章节不命中；
 * 3. 点按 / 拖动的移动阈值判定。
 */
class ChaptersTest {

    // MARK: - 刻度绘制清单

    @Test
    fun `drawable skips zero-start chapter`() {
        // 起点为 0 的首章不画刻度（进度条左缘就是起点），后面的章照画。
        val chapters = listOf(
            PlayerChapter(0, "OP", 0),
            PlayerChapter(1, "本文", 9_000),
            PlayerChapter(2, "ED", 27_000),
        )
        val drawn = ChapterRules.drawableChapters(chapters, 30_000, 300f, 3f)
        assertEquals(listOf(1, 2), drawn.map { it.index })
    }

    @Test
    fun `drawable boundary of zero-start threshold`() {
        // 起点 ≤ 0.05s（50ms）的首章不画；比它大的照画（和桌面 0.05s 同界）。
        val chapters = listOf(
            PlayerChapter(0, "早", 0),
            PlayerChapter(1, "边界", ChapterRules.ZERO_START_MS),
            PlayerChapter(2, "晚一点", ChapterRules.ZERO_START_MS + 1),
        )
        val drawn = ChapterRules.drawableChapters(chapters, 30_000, 300f, 3f)
        assertEquals(listOf(2), drawn.map { it.index })
    }

    @Test
    fun `drawable drops out-of-range chapters`() {
        val chapters = listOf(
            PlayerChapter(0, "早", -5_000),
            PlayerChapter(1, "晚", 999_000),
        )
        assertEquals(
            emptyList<PlayerChapter>(),
            ChapterRules.drawableChapters(chapters, 30_000, 300f, 3f),
        )
    }

    @Test
    fun `drawable thins dense chapters`() {
        // 300px 宽、30 秒：每 0.1 秒一章 = 每 1px 一章，远小于 3px 最小间距，
        // 抽稀后相邻刻度间距必须 >= 3px。
        val chapters = (0 until 300).map {
            PlayerChapter(it, "c$it", it * 100L)
        }
        val drawn = ChapterRules.drawableChapters(chapters, 30_000, 300f, 3f)
        assertTrue(drawn.size > 1)
        assertTrue(drawn.size < chapters.size)
        var last: Float? = null
        for (chapter in drawn) {
            val x = ChapterRules.tickX(chapter.startMs, 30_000, 300f)
            last?.let { assertTrue(x - it >= 3f) }
            last = x
        }
    }

    @Test
    fun `drawable empty without duration or width`() {
        val chapters = listOf(PlayerChapter(1, "x", 9_000))
        assertEquals(
            emptyList<PlayerChapter>(),
            ChapterRules.drawableChapters(chapters, 0, 300f, 3f),
        )
        assertEquals(
            emptyList<PlayerChapter>(),
            ChapterRules.drawableChapters(chapters, 30_000, 0f, 3f),
        )
        assertEquals(
            emptyList<PlayerChapter>(),
            ChapterRules.drawableChapters(emptyList(), 30_000, 300f, 3f),
        )
    }

    // MARK: - 点击命中

    @Test
    fun `hit finds nearest tick`() {
        // 300px 宽、30 秒：章起点 9s / 27s 落在 90 / 270px。
        val chapters = listOf(
            PlayerChapter(0, "OP", 0),
            PlayerChapter(1, "本文", 9_000),
            PlayerChapter(2, "ED", 27_000),
        )
        assertEquals(1, ChapterRules.hitChapterIndex(chapters, 30_000, 92f, 300f, 6f))
        assertEquals(2, ChapterRules.hitChapterIndex(chapters, 30_000, 268f, 300f, 6f))
        // 起点为 0 的章也算命中目标（点最左边 = 回到开头）。
        assertEquals(0, ChapterRules.hitChapterIndex(chapters, 30_000, 2f, 300f, 6f))
    }

    @Test
    fun `hit picks nearest among dense`() {
        // 两条刻度挨着时取更近的那条。
        val chapters = listOf(
            PlayerChapter(0, "A", 10_000),
            PlayerChapter(1, "B", 10_500),
        )
        // 300px 宽、30 秒：10s=100px、10.5s=105px；103px 离 B 更近。
        assertEquals(1, ChapterRules.hitChapterIndex(chapters, 30_000, 103f, 300f, 6f))
        assertEquals(0, ChapterRules.hitChapterIndex(chapters, 30_000, 101f, 300f, 6f))
    }

    @Test
    fun `hit outside radius misses`() {
        val chapters = listOf(PlayerChapter(1, "本文", 9_000))
        // 90px 处有刻度；半径 6px 外不命中（按普通点击 seek 处理）。
        assertNull(ChapterRules.hitChapterIndex(chapters, 30_000, 97f, 300f, 6f))
        assertNull(ChapterRules.hitChapterIndex(chapters, 30_000, 83f, 300f, 6f))
        // 半径内命中（边界值算命中）。
        assertEquals(
            1,
            ChapterRules.hitChapterIndex(chapters, 30_000, 90f + 6f, 300f, 6f),
        )
    }

    @Test
    fun `hit empty chapters misses`() {
        // 无章节视频：任何位置都不命中，交互与现状完全一致。
        assertNull(ChapterRules.hitChapterIndex(emptyList(), 30_000, 90f, 300f, 6f))
        assertNull(ChapterRules.hitChapterIndex(emptyList(), 0, 90f, 300f, 6f))
        assertNull(
            ChapterRules.hitChapterIndex(
                listOf(PlayerChapter(0, "a", 0)), 0, 90f, 300f, 6f,
            ),
        )
    }

    // MARK: - 点按 / 拖动判定

    @Test
    fun `tap movement threshold`() {
        val threshold = 5f
        // 阈值 5px 内算点按：拖动不受影响。
        assertTrue(
            ChapterRules.isTapMovement(100f, 9f, 103f, 9f, threshold),
        )
        assertTrue(ChapterRules.isTapMovement(100f, 9f, 100f, 9f, threshold))
        assertFalse(ChapterRules.isTapMovement(100f, 9f, 108f, 9f, threshold))
        assertFalse(ChapterRules.isTapMovement(100f, 9f, 100f, 30f, threshold))
    }
}