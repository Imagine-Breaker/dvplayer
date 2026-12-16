package com.dvplayer.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 档位选择弹层状态的单测：构造参数原样持有，选中回调把下标递出去。
 * 弹层本体的焦点行为在 UI 层，这里只钉状态契约。
 */
class TvDialogsTest {

    @Test
    fun `构造参数原样持有`() {
        val state = TvPickerState(
            title = "缓存时长",
            subtitle = "影响播放缓冲",
            options = listOf("256 MB", "512 MB", "无限制"),
            selected = 1,
            onPick = {},
        )
        assertEquals("缓存时长", state.title)
        assertEquals("影响播放缓冲", state.subtitle)
        assertEquals(listOf("256 MB", "512 MB", "无限制"), state.options)
        assertEquals(1, state.selected)
    }

    @Test
    fun `选中回调递出下标`() {
        val picked = mutableListOf<Int>()
        val state = TvPickerState(
            title = "t",
            subtitle = null,
            options = listOf("a", "b", "c"),
            selected = 0,
            onPick = { picked += it },
        )
        state.onPick(2)
        assertEquals(listOf(2), picked)
    }

    @Test
    fun `构造本身不触发回调`() {
        var called = false
        TvPickerState(
            title = "t",
            subtitle = null,
            options = listOf("a"),
            selected = 0,
            onPick = { called = true },
        )
        assertFalse(called)
    }
}
