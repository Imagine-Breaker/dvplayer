package com.dvplayer.ui.phone.screens

import com.dvplayer.core.MediaDetail
import com.dvplayer.core.MediaItem
import com.dvplayer.core.PlayRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 详情页上溯整部剧的纯逻辑。
 *
 * 「继续观看」记录只带季 id，不先上溯就只有一季（和桌面端优化前一样）。
 * 这里只盯最容易写错的几种入口：季、单集、以及根本不用上溯的电影 / 剧。
 */
class DetailSeasonTest {

    private fun detail(id: String, kind: String, parentId: String? = null) = MediaDetail(
        id = id,
        title = id,
        kind = kind,
        parentId = parentId,
    )

    @Test
    fun `季详情上溯到剧并选中原来那一季`() {
        val season = detail("s2", "season", parentId = "show")
        val series = detail("show", "series")
        assertEquals("show" to "s2", seriesTarget(season, series, "s2"))
    }

    @Test
    fun `单集详情上溯两层到剧并选中所在季`() {
        val episode = detail("e5", "episode", parentId = "s2")
        val season = detail("s2", "season", parentId = "show")
        assertEquals("show" to "s2", seriesTarget(episode, season, "e5"))
    }

    @Test
    fun `单集直接挂在剧下时没有季可选`() {
        val episode = detail("e5", "episode", parentId = "show")
        val series = detail("show", "series")
        assertEquals("show" to null, seriesTarget(episode, series, "e5"))
    }

    @Test
    fun `电影和剧本身不用上溯`() {
        val movie = detail("m1", "movie", parentId = "somewhere")
        assertNull(seriesTarget(movie, detail("somewhere", "folder"), "m1"))
        val series = detail("show", "series", parentId = "library")
        assertNull(seriesTarget(series, detail("library", "folder"), "show"))
    }

    @Test
    fun `父级指向自己时不算上溯`() {
        val season = detail("s1", "season", parentId = "s1")
        assertNull(seriesTarget(season, detail("s1", "season"), "s1"))
    }

    // —— 续播集：详情页要和继续观看卡显示同一集 ——

    private fun episode(id: String, number: Int, progress: Double = 0.0) = MediaItem(
        id = id,
        title = "第 $number 集",
        kind = "episode",
        sourceId = "s1",
        progress = progress,
        episodeNumber = number,
    )

    private fun record(id: String, progress: Double) = PlayRecord(
        itemId = id,
        title = id,
        sourceId = "s1",
        positionSeconds = (progress * 1000).toLong(),
        durationSeconds = 1000,
    )

    @Test
    fun `入口那一集优先，哪怕进度是 0`() {
        val episodes = listOf(episode("e1", 1, 0.3), episode("e2", 2))
        val records = listOf(record("e1", 0.3))
        assertEquals("e2", pickResumeEpisode(episodes, records, "e2")?.id)
    }

    @Test
    fun `没有入口时认最近播放的一集，而不是第一条看到一半的`() {
        val episodes = listOf(episode("e1", 1, 0.2), episode("e2", 2, 0.5))
        // records 已按 lastPlayed 倒序：e2 比 e1 新。
        val records = listOf(record("e2", 0.5), record("e1", 0.2))
        assertEquals("e2", pickResumeEpisode(episodes, records, "series")?.id)
    }

    @Test
    fun `看完的记录不续播，退回看到一半的那一集`() {
        val episodes = listOf(episode("e1", 1, 0.2), episode("e2", 2, 1.0))
        val records = listOf(record("e2", 1.0), record("e1", 0.2))
        assertEquals("e1", pickResumeEpisode(episodes, records, "series")?.id)
    }

    @Test
    fun `记录对不上这一季时退回进度扫描`() {
        val episodes = listOf(episode("e1", 1), episode("e2", 2, 0.4))
        val records = listOf(record("other-season", 0.6))
        assertEquals("e2", pickResumeEpisode(episodes, records, "series")?.id)
    }
}
