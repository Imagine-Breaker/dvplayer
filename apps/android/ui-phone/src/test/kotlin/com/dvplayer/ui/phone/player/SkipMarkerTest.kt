package com.dvplayer.ui.phone.player

import com.dvplayer.core.PlayRecord
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 片头片尾标记：什么时候该跳、什么时候不该跳，以及按剧记忆的落盘。
 *
 * 这里只测纯逻辑，不需要设备；「跳过去以后画面怎样」由真机验证。
 */
class SkipMarkerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val duration = 20 * 60_000L

    @Test
    fun `起播点在片头里才跳`() {
        val marker = SkipMarker(introEndMs = 90_000)
        assertEquals(90_000L, marker.introTarget(5_000, duration))
        // 续播点已经在片头后面：不动，别把用户刚看到的位置弹回片头。
        assertNull(marker.introTarget(95_000, duration))
        // 正好卡在片头结束附近也算已在后面。
        assertNull(marker.introTarget(89_800, duration))
    }

    @Test
    fun `没标记就不跳`() {
        assertNull(SkipMarker().introTarget(0, duration))
    }

    @Test
    fun `误触标记不跳`() {
        // 1 秒以内的「片头」基本是手抖。
        assertNull(SkipMarker(introEndMs = 800).introTarget(0, duration))
        // 贴着片尾的标记一跳就播完，也不能跳。
        assertNull(SkipMarker(introEndMs = duration - 500).introTarget(0, duration))
    }

    @Test
    fun `片尾区间才浮按钮`() {
        val marker = SkipMarker(outroStartMs = 19 * 60_000L)
        assertFalse(marker.inOutro(18 * 60_000L, duration))
        assertTrue(marker.inOutro(19 * 60_000L, duration))
        assertTrue(marker.inOutro(19 * 60_000L + 30_000, duration))
        assertFalse(SkipMarker().inOutro(19 * 60_000L, duration))
    }

    @Test
    fun `按时长未知也不误判`() {
        // 时长还没报出来（网络流起播）：片尾判断只看位置。
        val marker = SkipMarker(outroStartMs = 60_000)
        assertTrue(marker.inOutro(61_000, 0))
    }

    @Test
    fun `关掉开关后标记不生效`() {
        val marker = SkipMarker(
            introEndMs = 90_000,
            outroStartMs = 19 * 60_000L,
            enabled = false,
        )
        assertNull(marker.introTarget(0, duration))
        assertFalse(marker.inOutro(19 * 60_000L, duration))
    }

    @Test
    fun `开关与片尾模式会落盘`() {
        val file = File(tmp.root, "skip-markers.json")
        val store = SkipMarkerStore(file)
        store.save(
            "series-a",
            SkipMarker(introEndMs = 90_000, enabled = false, autoOutro = true),
        )
        val loaded = store.marker("series-a")
        assertFalse(loaded.enabled)
        assertTrue(loaded.autoOutro)
        assertEquals(90_000L, loaded.introEndMs)
    }

    @Test
    fun `从季 id 进来时优先用记录里的剧名`() {
        // 继续观看 / 季页把季 id 当 series，选集标题是季名；记录里的
        // seriesTitle 才是剧名，不能让同一部剧按季拆键。
        assertEquals(
            "伪装恋爱",
            skipMarkerKey(
                itemId = "s-1:e-1",
                episodeSeriesTitle = "伪装恋爱 · 第 1 季",
                recordSeriesTitle = "伪装恋爱",
                recordTitle = "第 3 集",
            ),
        )
    }

    @Test
    fun `从剧 id 进来没有记录时用剧名`() {
        assertEquals(
            "伪装恋爱",
            skipMarkerKey(
                itemId = "s-1:e-1",
                episodeSeriesTitle = "伪装恋爱",
                recordSeriesTitle = null,
                recordTitle = null,
            ),
        )
    }

    @Test
    fun `电影没有剧名时退回条目 id`() {
        assertEquals(
            "s-1:m-1",
            skipMarkerKey(
                itemId = "s-1:m-1",
                episodeSeriesTitle = null,
                recordSeriesTitle = null,
                recordTitle = null,
            ),
        )
    }

    @Test
    fun `季 id 起播时用同季任一记录的剧名`() {
        // 季详情页 / 继续观看第一次播某一集：当前集还没记录，同季别的集有。
        val records = listOf(
            PlayRecord(itemId = "s-1:e-1", title = "第 1 集", sourceId = "s-1", seriesTitle = "伪装恋爱", parentId = "s-1@1"),
            PlayRecord(itemId = "s-2:e-9", title = "第 9 集", sourceId = "s-2", seriesTitle = "另一部剧", parentId = "s-2@2"),
        )
        assertEquals("伪装恋爱", recordSeriesTitleFor(records, "s-1:e-2", "s-1@1"))
    }

    @Test
    fun `当前集有自己的记录时优先它`() {
        val records = listOf(
            PlayRecord(itemId = "s-1:e-1", title = "第 1 集", sourceId = "s-1", seriesTitle = "季里别的集", parentId = "s-1@1"),
            PlayRecord(itemId = "s-1:e-2", title = "第 2 集", sourceId = "s-1", seriesTitle = "这部剧", parentId = "s-1@1"),
        )
        assertEquals("这部剧", recordSeriesTitleFor(records, "s-1:e-2", "s-1@1"))
    }

    @Test
    fun `没有季上下文时不拿 parentId 为空的记录当剧名`() {
        // 电影 / 合集记录的 parentId 为空，不能因为 seriesId 为空就撞上。
        val records = listOf(
            PlayRecord(itemId = "s-1:m-1", title = "某部电影", sourceId = "s-1", seriesTitle = "合集名"),
        )
        assertNull(recordSeriesTitleFor(records, "s-1:e-2", null))
    }

    @Test
    fun `标记按剧落盘并合并`() {
        val file = File(tmp.root, "skip-markers.json")
        val store = SkipMarkerStore(file)

        store.save("series-a", SkipMarker(introEndMs = 90_000))
        store.save("series-b", SkipMarker(outroStartMs = 1_200_000))
        store.save("series-a", SkipMarker(introEndMs = 90_000, outroStartMs = 1_200_000))

        assertEquals(SkipMarker(90_000, 1_200_000), store.marker("series-a"))
        assertEquals(SkipMarker(outroStartMs = 1_200_000), store.marker("series-b"))
        assertEquals(SkipMarker(), store.marker("unknown"))
        assertEquals(2, store.load().size)
    }

    @Test
    fun `清空标记会把键删掉`() {
        val file = File(tmp.root, "skip-markers.json")
        val store = SkipMarkerStore(file)
        store.save("series-a", SkipMarker(introEndMs = 90_000))
        store.save("series-a", SkipMarker())
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `文件坏了当没标过`() {
        val file = File(tmp.root, "skip-markers.json")
        file.writeText("{ 这不是 json")
        assertEquals(SkipMarker(), SkipMarkerStore(file).marker("series-a"))
    }
}
