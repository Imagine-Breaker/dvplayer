package com.dvplayer.ui.tv

import com.dvplayer.core.CloudAccount
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 网盘账号展示名的单测：有用户名显用户名，空白退到 userId
 * （扫码登录早期账号信息可能只有 id）。
 */
class TvCloudLoginTest {

    @Test
    fun `有用户名显用户名`() {
        assertEquals("张三", CloudAccount(userId = "u1", userName = "张三").display())
    }

    @Test
    fun `用户名空白退到 userId`() {
        assertEquals("u1", CloudAccount(userId = "u1", userName = "").display())
        assertEquals("u1", CloudAccount(userId = "u1", userName = "   ").display())
    }

    @Test
    fun `两者都空显空串`() {
        assertEquals("", CloudAccount().display())
    }
}
