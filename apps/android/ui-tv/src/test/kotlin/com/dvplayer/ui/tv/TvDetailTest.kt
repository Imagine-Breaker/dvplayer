package com.dvplayer.ui.tv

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
}
