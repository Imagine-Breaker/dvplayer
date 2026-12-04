package com.dvplayer.ui.phone.screens

import com.dvplayer.core.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 选集分段的纯逻辑：对齐桌面端 Windows `EpisodeRanges.Build`。 */
class EpisodeRangesTest {

    private fun ep(season: Int, number: Int?) = MediaItem(
        id = "$season-$number",
        title = "E$number",
        kind = "episode",
        sourceId = "s",
        seasonNumber = season,
        episodeNumber = number,
    )

    private fun season(size: Int, start: Int = 1, season: Int = 2) =
        (start until start + size).map { ep(season, it) }

    @Test
    fun `不足 20 集不分段`() {
        assertTrue(buildEpisodeRanges(season(19)).isEmpty())
    }

    @Test
    fun `20 集切 3 段且标签带季号`() {
        assertEquals(
            listOf("S2 1-6", "S2 7-13", "S2 14-20"),
            buildEpisodeRanges(season(20)).map { it.label },
        )
    }

    @Test
    fun `段数按 100 集一段夹到 3 到 10`() {
        assertEquals(3, buildEpisodeRanges(season(100)).size)
        assertEquals(4, buildEpisodeRanges(season(301)).size)
        assertEquals(10, buildEpisodeRanges(season(1000)).size)
    }

    @Test
    fun `绝对编号从真实集号起算`() {
        assertEquals(
            listOf("S2 101-106", "S2 107-113", "S2 114-120"),
            buildEpisodeRanges(season(20, start = 101)).map { it.label },
        )
    }

    @Test
    fun `没有真实集号的段不生成按钮`() {
        val sparse = season(10) + season(10, start = 91)
        assertEquals(listOf("S2 1-33", "S2 67-100"), buildEpisodeRanges(sparse).map { it.label })
    }

    @Test
    fun `每季各算各的并按季号排`() {
        val ranges = buildEpisodeRanges(season(20, season = 2) + season(20, season = 1))
        assertEquals(6, ranges.size)
        assertEquals(listOf(1, 1, 1, 2, 2, 2), ranges.map { it.season })
    }

    @Test
    fun `没有集号的条目不参与分段`() {
        assertTrue(buildEpisodeRanges(listOf(ep(1, null), ep(1, 0))).isEmpty())
    }
}
