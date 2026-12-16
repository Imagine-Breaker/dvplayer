package com.dvplayer.ui.tv

import com.dvplayer.core.MediaDetail
import com.dvplayer.core.Person
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 详情页新增区块的纯逻辑口径：标记已看钮文字、演职人员卡角色文字。
 * 两条都与手机侧详情页同口径（动作行「标记已看 / 已观看」两态、
 * 角色缺省 role 再 job），钉住防两端漂移。
 */
class TvDetailTest {

    @Test
    fun `标记已看钮两态文字与手机侧同口径`() {
        assertEquals("标记已看", detailWatchedLabel(watched = false))
        assertEquals("已观看", detailWatchedLabel(watched = true))
    }

    @Test
    fun `角色文字优先 role 缺省取 job`() {
        val both = Person(id = "p1", name = "甲", role = "饰 男主", job = "Actor")
        assertEquals("饰 男主", personRoleLabel(both))
        val onlyJob = Person(id = "p2", name = "乙", job = "导演")
        assertEquals("导演", personRoleLabel(onlyJob))
    }

    @Test
    fun `角色与职位都缺或为空时不显示角色行`() {
        assertNull(personRoleLabel(Person(id = "p3", name = "丙")))
        assertNull(personRoleLabel(Person(id = "p4", name = "丁", role = "  ", job = "")))
    }

    @Test
    fun `源进度文字与手机侧同口径`() {
        assertEquals("未看", sourceProgressLabel(0.0))
        assertEquals("未看", sourceProgressLabel(0.01))
        assertEquals("看过 42%", sourceProgressLabel(0.42))
        assertEquals("看过 100%", sourceProgressLabel(1.0))
    }

    // ------------------------------------------------------------ 详情元信息

    @Test
    fun `detailMeta 全字段用中点连接`() {
        val d = MediaDetail(
            id = "m1",
            title = "电影",
            kind = "movie",
            rating = 8.5,
            releaseDate = "2024-05-01",
            runtimeSeconds = 7200,
            resolution = "4K",
            colorRange = "HDR",
            status = "已上映",
        )
        assertEquals("★ 8.5 · 2024 · 2 小时 · 4K · HDR · 已上映", detailMeta(d))
    }

    @Test
    fun `detailMeta 缺哪项跳哪项`() {
        // 全空：空串，不摆空连接点。
        assertEquals("", detailMeta(MediaDetail(id = "m2", title = "电影", kind = "movie")))
        // 评分 0、空日期、0 时长、空白分辨率 / 色彩范围、0 季集、空白状态都跳。
        val d = MediaDetail(
            id = "m3",
            title = "电影",
            kind = "movie",
            rating = 0.0,
            releaseDate = "",
            runtimeSeconds = 0,
            resolution = "  ",
            colorRange = "",
            seasonCount = 0,
            episodeCount = 0,
            status = " ",
        )
        assertEquals("", detailMeta(d))
    }

    @Test
    fun `detailMeta 年份只取前四位`() {
        val d = MediaDetail(
            id = "m4",
            title = "剧集",
            kind = "series",
            releaseDate = "2024-05-01",
            runtimeSeconds = 5400,
            seasonCount = 2,
            episodeCount = 24,
        )
        assertEquals("2024 · 1 小时 30 分 · 2 季 · 24 集", detailMeta(d))
    }

    @Test
    fun `runtimeLabel 一小时进位`() {
        assertEquals("0 分钟", runtimeLabel(0))
        assertEquals("0 分钟", runtimeLabel(59))
        assertEquals("1 分钟", runtimeLabel(60))
        assertEquals("59 分钟", runtimeLabel(3599))
        // 整小时不带「0 分」。
        assertEquals("1 小时", runtimeLabel(3600))
        assertEquals("1 小时 1 分", runtimeLabel(3660))
        assertEquals("2 小时", runtimeLabel(7200))
    }

    @Test
    fun `kindLabel 映射中文且未知类型原样兜底`() {
        assertEquals("电影", kindLabel("movie"))
        assertEquals("剧集", kindLabel("series"))
        assertEquals("剧集", kindLabel("season"))
        assertEquals("剧集", kindLabel("episode"))
        assertEquals("视频", kindLabel("video"))
        // 核心新增类型不炸：原样展示。
        assertEquals("music", kindLabel("music"))
    }
}
