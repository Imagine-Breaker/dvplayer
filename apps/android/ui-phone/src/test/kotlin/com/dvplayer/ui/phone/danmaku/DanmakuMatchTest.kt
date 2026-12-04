package com.dvplayer.ui.phone.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuMatchTest {

    @Test
    fun `集号命中不会误伤两位数`() {
        assertTrue(DanmakuMatch.matchesEpisode("第1话", 1))
        assertTrue(DanmakuMatch.matchesEpisode("第 2 集", 2))
        // 「第1」不能命中「第10」：数字后面还是数字就不算。
        assertFalse(DanmakuMatch.matchesEpisode("第10话", 1))
    }

    @Test
    fun `优先按标题命中集号`() {
        val body = """
            {"animes":[{"animeTitle":"某剧","type":"tvseries","episodes":[
              {"episodeId":101,"episodeTitle":"第1话"},
              {"episodeId":102,"episodeTitle":"第2话"}
            ]}]}
        """.trimIndent()
        assertEquals(102, DanmakuMatch.episodeIdFromSearch(body, 2))
    }

    @Test
    fun `无标题命中时退回索引再退回第一条`() {
        val body = """
            {"animes":[{"episodeId":0,"animeTitle":"某剧","episodes":[
              {"episodeId":201},
              {"episodeId":202},
              {"episodeId":203}
            ]}]}
        """.trimIndent()
        assertEquals(202, DanmakuMatch.episodeIdFromSearch(body, 2))
        // 超出条数 → 第一条
        assertEquals(201, DanmakuMatch.episodeIdFromSearch(body, 9))
    }

    @Test
    fun `没有 animes 返回 null`() {
        assertNull(DanmakuMatch.episodeIdFromSearch("""{"animes":[]}""", 1))
        assertNull(DanmakuMatch.episodeIdFromSearch("oops", 1))
    }

    @Test
    fun `电影只认 type movie 且片名归一化相等`() {
        val body = """
            {"animes":[
              {"animeTitle":"进击的巨人 剧场版","type":"movie","episodes":[{"episodeId":900}]},
              {"animeTitle":"进击的巨人","type":"tvseries","episodes":[{"episodeId":1}]}
            ]}
        """.trimIndent()
        assertEquals(900, DanmakuMatch.movieEpisodeIdFromSearch(body, "进击的巨人剧场版"))
        assertNull(DanmakuMatch.movieEpisodeIdFromSearch(body, "进击的巨人"))
    }
}
