package com.dvplayer.ui.phone.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 视频区横滑 seek 的换算。
 *
 * 老实现是「手指在屏幕上的位置 = 全片进度」（`totalX / width * durationMs`），
 * 在 1:43 的片子上整屏宽就代表整片：手指挪 200px 跳 6 分钟，片头附近轻轻
 * 一划直接归零。现在整屏宽 ≈ 2 分钟，且始终在当前位置上增减。
 *
 * 屏幕宽度取真机横屏的 3216px，时长取 1:43:06。
 */
class SeekGestureTest {

    private val width = 3216f
    private val duration = 6_186_000L

    /** 200px 在 3216px 屏上约占 6.2% 屏宽 ≈ 7.5 秒。 */
    private val px200 = 7_462L

    @Test
    fun `片头附近左滑一小段不会归零`() {
        // 用户最烦的那个：0:20 处左滑 200px，应该停在 0:12 左右。
        assertEquals(20_000L - px200, gestureSeekTarget(20_000, -200f, width, duration))
    }

    @Test
    fun `同一段滑动在片子中段也只减少几秒`() {
        // 中段（50 分钟）左滑 200px 也只减少 7.5 秒，老实现会跳十分钟。
        assertEquals(3_000_000L - px200, gestureSeekTarget(3_000_000, -200f, width, duration))
    }

    @Test
    fun `整屏宽度约等于两分钟`() {
        assertEquals(600_000L - GESTURE_SEEK_SPAN_MS, gestureSeekTarget(600_000, -width, width, duration))
        assertEquals(600_000L + GESTURE_SEEK_SPAN_MS, gestureSeekTarget(600_000, width, width, duration))
    }

    @Test
    fun `短视频按整片时长换算`() {
        // 1 分钟的片子，整屏滑到底就该到头。
        assertEquals(0L, gestureSeekTarget(30_000, -width, width, 60_000))
        assertEquals(60_000L, gestureSeekTarget(30_000, width, width, 60_000))
    }

    @Test
    fun `右滑到头夹在片尾`() {
        assertEquals(duration, gestureSeekTarget(duration - 10_000, width, width, duration))
    }

    @Test
    fun `左滑到头夹在开头`() {
        assertEquals(0L, gestureSeekTarget(3_000, -width, width, duration))
    }

    @Test
    fun `时长未知时不动`() {
        // 内核还没报出时长，不能因为分母为 0 就跳一大截。
        assertEquals(5_000L, gestureSeekTarget(5_000, -200f, width, 0L))
    }

    @Test
    fun `宽度为 0 时保持原位`() {
        assertEquals(5_000L, gestureSeekTarget(5_000, -200f, 0f, duration))
    }
}
