package com.dvplayer.data

import com.dvplayer.core.MediaDetail
import com.dvplayer.core.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HomeFeed hero 补全映射（TV 首页信息区对齐手机端）。
 *
 * [heroOf] 是纯数据映射（MediaItem + 可选详情 → HomeHero），不碰 repo /
 * Android，直接单测。口径对齐手机 SourceHomeScreen.heroOf：评分不进 meta
 * （独立 ★ 徽章）、chips = 类型 genres、横版图优先。
 */
class HomeFeedHeroTest {

    private fun item(
        id: String = "i1",
        title: String = "标题",
        kind: String = "movie",
        posterPath: String? = null,
        backdropPath: String? = null,
        year: Int? = null,
        releaseDate: String? = null,
        overview: String? = null,
        rating: Double? = null,
        episodeCount: Int? = null,
    ) = MediaItem(
        id = id,
        title = title,
        kind = kind,
        sourceId = "src",
        posterPath = posterPath,
        backdropPath = backdropPath,
        year = year,
        releaseDate = releaseDate,
        overview = overview,
        rating = rating,
        episodeCount = episodeCount,
    )

    private fun detail(
        id: String = "i1",
        title: String = "标题",
        kind: String = "movie",
        originalTitle: String? = null,
        overview: String? = null,
        posterPath: String? = null,
        backdropPath: String? = null,
        rating: Double? = null,
        releaseDate: String? = null,
        episodeCount: Int? = null,
        genres: List<String> = emptyList(),
    ) = MediaDetail(
        id = id,
        title = title,
        kind = kind,
        originalTitle = originalTitle,
        overview = overview,
        posterPath = posterPath,
        backdropPath = backdropPath,
        rating = rating,
        releaseDate = releaseDate,
        episodeCount = episodeCount,
        genres = genres,
    )

    @Test
    fun metaJoinsYearKindEpisodesAndExcludesRating() {
        val entry = heroOf(
            item(kind = "tv", year = 2024, episodeCount = 12, rating = 8.3),
            null,
        )
        // 评分不进 meta：hero 上有独立 ★ 徽章（同手机口径）。
        assertEquals("2024 · 剧集 · 12 集", entry.hero.meta)
        assertEquals(8.3, entry.hero.rating, 0.0)
    }

    @Test
    fun metaPrefersDetailReleaseDateAndRating() {
        val entry = heroOf(
            item(kind = "movie", year = 1999, rating = 7.0),
            detail(releaseDate = "2024-05-01", rating = 9.1, episodeCount = 3),
        )
        assertEquals("2024 · 电影 · 3 集", entry.hero.meta)
        assertEquals(9.1, entry.hero.rating, 0.0)
    }

    @Test
    fun metaSkipsMissingPieces() {
        val entry = heroOf(item(kind = "video"), null)
        assertEquals("视频", entry.hero.meta)
        // 类型 / 年份 / 集数全缺：meta 为空串，UI 不渲染该行。
        val bare = heroOf(item(kind = "unknown-kind"), null)
        assertEquals("", bare.hero.meta)
        // 未知 kind 的 kicker 兜底「推荐」。
        assertEquals("推荐", bare.hero.kicker)
    }

    @Test
    fun chipsComeFromGenresAndDropBlanks() {
        val entry = heroOf(
            item(),
            detail(genres = listOf("动作", "  ", "科幻", "", "剧情")),
        )
        assertEquals(listOf("动作", "科幻", "剧情"), entry.hero.chips)
    }

    @Test
    fun chipsEmptyWithoutDetailGenres() {
        // 列表项没有 genres：基础卡阶段 chips 为空，UI 不渲染 chips 行。
        val entry = heroOf(item(), null)
        assertTrue(entry.hero.chips.isEmpty())
    }

    @Test
    fun originalTitleAndOverviewPassThrough() {
        val entry = heroOf(
            item(overview = "列表简介"),
            detail(originalTitle = "The Title", overview = "详情简介"),
        )
        assertEquals("The Title", entry.hero.originalTitle)
        assertEquals("详情简介", entry.hero.overview)
        // 详情没有简介时回退列表项的。
        val fallback = heroOf(item(overview = "列表简介"), detail())
        assertEquals("列表简介", fallback.hero.overview)
        // 两边都没有：null，UI 不渲染简介行。
        assertNull(heroOf(item(), detail()).hero.overview)
    }

    @Test
    fun imagePrefersBackdropOverPoster() {
        assertEquals(
            "d-backdrop",
            heroOf(item(backdropPath = "i-backdrop"), detail(backdropPath = "d-backdrop")).hero.image,
        )
        assertEquals(
            "i-backdrop",
            heroOf(item(backdropPath = "i-backdrop"), detail()).hero.image,
        )
        assertEquals(
            "d-poster",
            heroOf(item(posterPath = "i-poster"), detail(posterPath = "d-poster")).hero.image,
        )
        assertEquals(
            "i-poster",
            heroOf(item(posterPath = "i-poster"), null).hero.image,
        )
    }

    @Test
    fun entryCarriesSortFields() {
        // HeroEntry 的 backdrop / overview / rating 供排序（不进 UI 状态）。
        val entry = heroOf(
            item(kind = "movie", year = 2024),
            detail(backdropPath = "bd", overview = "ov", rating = 8.8),
        )
        assertEquals("bd", entry.backdrop)
        assertEquals("ov", entry.overview)
        assertEquals(8.8, entry.rating, 0.0)
    }
}
