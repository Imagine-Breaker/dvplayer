package com.dvplayer.ui.phone.screens

import com.dvplayer.core.MediaDetail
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
}
