package com.dvplayer.ui.phone.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 源显示名的占位判断。
 *
 * 回归点：从「飞牛影视」改成 Emby 后，旧默认名不能被当成用户取的名字，
 * 否则核心换了真名也写不回配置（清空名称同样拿不回来）。
 */
class SourceNamesTest {

    @Test
    fun `空名字算占位`() {
        assertTrue(SourceNames.isPlaceholder("", "emby"))
        assertTrue(SourceNames.isPlaceholder("   ", "emby"))
    }

    @Test
    fun `产品名算占位`() {
        assertTrue(SourceNames.isPlaceholder("Emby", "emby"))
        assertTrue(SourceNames.isPlaceholder("emby", "emby"))
        assertTrue(SourceNames.isPlaceholder("Jellyfin", "jellyfin"))
    }

    @Test
    fun `旧表单默认名算占位`() {
        assertTrue(SourceNames.isPlaceholder("飞牛影视", "emby"))
        assertTrue(SourceNames.isPlaceholder("飞牛影视", "jellyfin"))
        assertTrue(SourceNames.isPlaceholder("服务器", "emby"))
        assertTrue(SourceNames.isPlaceholder("本地文件", "local"))
    }

    @Test
    fun `用户取的名字不算占位`() {
        assertFalse(SourceNames.isPlaceholder("我的客厅", "emby"))
        assertFalse(SourceNames.isPlaceholder("KiwiEmby", "emby"))
        assertFalse(SourceNames.isPlaceholder("客厅 Emby", "emby"))
        // 产品名只对自家类型算占位
        assertFalse(SourceNames.isPlaceholder("Emby", "jellyfin"))
    }
}
