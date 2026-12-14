package com.dvplayer.ui.phone.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 播放亮度会话缓存（条目 367）：
 * 起播亮度 = 用户调整过的缓存值 ?: 默认最高；缓存只活在进程内存里，
 * 再次调整覆盖旧值，清除（clear）只用于模拟进程重启。
 */
class PlaybackBrightnessTest {

    @After
    fun resetCache() {
        PlaybackBrightnessCache.clear()
    }

    @Test
    fun `没调整过时起播用默认最高亮度`() {
        assertEquals(DEFAULT_PLAYBACK_BRIGHTNESS, playbackStartBrightness(null), 0f)
        assertEquals(1f, playbackStartBrightness(null), 0f)
    }

    @Test
    fun `有缓存时起播沿用调整值`() {
        assertEquals(0.35f, playbackStartBrightness(0.35f), 0f)
    }

    @Test
    fun `用户调整后起播亮度跟随缓存`() {
        PlaybackBrightnessCache.rememberUserAdjustment(0.4f)
        assertEquals(0.4f, PlaybackBrightnessCache.startBrightness, 0f)
    }

    @Test
    fun `再次调整覆盖旧值`() {
        PlaybackBrightnessCache.rememberUserAdjustment(0.4f)
        PlaybackBrightnessCache.rememberUserAdjustment(0.7f)
        assertEquals(0.7f, PlaybackBrightnessCache.startBrightness, 0f)
    }

    @Test
    fun `同一进程内多次起播沿用同一调整值`() {
        PlaybackBrightnessCache.rememberUserAdjustment(0.3f)
        // 模拟退出再进播放页 / 换集：缓存没有清除入口，两次起播决策一致。
        assertEquals(0.3f, PlaybackBrightnessCache.startBrightness, 0f)
        assertEquals(0.3f, PlaybackBrightnessCache.startBrightness, 0f)
    }

    @Test
    fun `缓存值夹在合法区间`() {
        PlaybackBrightnessCache.rememberUserAdjustment(1.4f)
        assertEquals(1f, PlaybackBrightnessCache.startBrightness, 0f)
        PlaybackBrightnessCache.rememberUserAdjustment(-0.2f)
        assertEquals(0f, PlaybackBrightnessCache.startBrightness, 0f)
    }

    @Test
    fun `清除缓存模拟进程重启后恢复默认最高`() {
        PlaybackBrightnessCache.rememberUserAdjustment(0.25f)
        PlaybackBrightnessCache.clear()
        assertEquals(1f, PlaybackBrightnessCache.startBrightness, 0f)
    }
}