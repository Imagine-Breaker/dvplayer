package com.dvplayer.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 遥控器导航键路由口径的单测：菜单键开合抽屉、设置键码进应用内设置页、
 * 其余键放行。设置键收 175 / 176 两种上报口径（当前 compileSdk 常量是 176，
 * 部分平台文档与遥控器固件按 175 上报），这条口径被遥控器与系统策略的
 * 差异踩过，钉住防回归。
 */
class TvKeysTest {

    @Test
    fun `菜单键路由到抽屉`() {
        assertEquals(TvNavKey.Drawer, tvNavKeyFor(82))
    }

    @Test
    fun `设置键两种上报口径都路由到设置页`() {
        assertEquals(TvNavKey.SettingsPage, tvNavKeyFor(175))
        assertEquals(TvNavKey.SettingsPage, tvNavKeyFor(176))
        assertTrue(175 in SETTINGS_KEY_CODES)
        assertTrue(176 in SETTINGS_KEY_CODES)
    }

    @Test
    fun `方向键与其余键不放行给导航路由`() {
        // 方向键集合只用于「用户接管焦点」判定，不进导航路由。
        assertEquals(4, DPAD_KEY_CODES.size)
        assertFalse(tvNavKeyFor(20) != null)
        assertNull(tvNavKeyFor(20))
        assertNull(tvNavKeyFor(4))
        assertNull(tvNavKeyFor(0))
    }
}