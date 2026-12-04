package com.dvplayer.ui.phone.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** 风格名中文映射：飞牛给英文，桌面端界面上显示中文。 */
class GenreLabelTest {

    @Test
    fun `常见 TMDB 风格名映射到中文`() {
        assertEquals("喜剧", genreLabel("Comedy"))
        assertEquals("科幻奇幻", genreLabel("Sci-Fi & Fantasy"))
        assertEquals("动作冒险", genreLabel("Action & Adventure"))
        assertEquals("纪录", genreLabel("Documentary"))
    }

    @Test
    fun `未收录的名字原样显示`() {
        assertEquals("剧情", genreLabel("剧情"))
        assertEquals("Custom", genreLabel("Custom"))
    }
}
