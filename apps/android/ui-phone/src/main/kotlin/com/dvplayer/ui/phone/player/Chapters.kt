package com.dvplayer.ui.phone.player

import kotlin.math.hypot

/**
 * 章节快照里的一章：[index] 是 0 基章号（内核 `chapter` 属性的同一个数），
 * [startMs] 是该章起点（毫秒，和播放位置同一时间基）。
 *
 * 界面层自己的模型（不依赖 `:player` 的 [com.dvplayer.player.ChapterInfo]），
 * 由 [PlaybackSession] 从引擎快照映射过来；Windows / macOS 端的
 * `Chapters` 纯函数与本文件语义同构。
 */
data class PlayerChapter(
    val index: Int,
    val title: String,
    val startMs: Long,
)

/**
 * 进度条章节刻度的派生与命中规则（纯函数，无状态）：
 * PlayerProgress 的刻度渲染 / 点按命中和单元测试共用。
 *
 * 语义与桌面两端对齐：
 * - 起点 ≤ 0.05s 的首章不画刻度（进度条左缘就是起点）；
 * - 越界（超出时长）的章不画；
 * - 章节密集时抽稀：离上一条不足最小间距的不画，别糊成一条线；
 * - 点击命中：命中半径内取最近的章，半径外按普通点击 seek 处理；
 * - 起点为 0 的首章不画但可命中（点最左边 = 回到开头）；
 * - 手势总移动小于点按阈值才算点按（拖动不受影响）。
 *
 * 长度单位都是像素：dp 常量在调用处按屏幕密度换算（对齐 macOS 的 pt 口径）。
 */
object ChapterRules {

    /** 起点不超过它的章视为片子开头，不画刻度。 */
    const val ZERO_START_MS = 50L

    /** 刻度之间的最小间距（dp）：章节密集时抽稀。 */
    const val MIN_TICK_SPACING_DP = 3

    /** 点击命中半径（dp）：离刻度不超过这个距离算点中该章。 */
    const val TICK_HIT_RADIUS_DP = 6

    /** 手势总移动小于这个值（dp）算点按（区别于拖动）。 */
    const val TAP_MOVEMENT_THRESHOLD_DP = 5

    /** 章起点在宽 [widthPx] 的进度条上的 x 坐标（像素）。 */
    fun tickX(startMs: Long, durationMs: Long, widthPx: Float): Float =
        widthPx * startMs / durationMs

    /**
     * 要画的刻度章：去掉起点为 0 的首章、越界的章，密集时抽稀
     * （离上一条不足 [minSpacingPx] 的不画）。章应按起点升序（内核保证）。
     */
    fun drawableChapters(
        chapters: List<PlayerChapter>,
        durationMs: Long,
        widthPx: Float,
        minSpacingPx: Float,
    ): List<PlayerChapter> {
        if (chapters.isEmpty() || durationMs <= 0 || widthPx <= 0f) return emptyList()
        val drawn = ArrayList<PlayerChapter>(chapters.size)
        var lastX = -Float.MAX_VALUE
        for (chapter in chapters) {
            // 起点为 0 的首章不画：进度条左缘就是起点。
            if (chapter.startMs <= ZERO_START_MS) continue
            val x = tickX(chapter.startMs, durationMs, widthPx)
            // 越界（超出时长）不画；密集时抽稀，别糊成一条线。
            if (x < 0f || x > widthPx || x - lastX < minSpacingPx) continue
            lastX = x
            drawn += chapter
        }
        return drawn
    }

    /**
     * 进度条上的 x（宽 [widthPx] 像素、总长 [durationMs] 毫秒）命中的章：
     * 最近的刻度都不超过 [hitRadiusPx] 才返回章号，多条挨着时取最近的；
     * 否则返回 null（按普通点击 seek 处理）。起点为 0 的首章也算命中目标
     * （点最左边 = 回到开头）。
     */
    fun hitChapterIndex(
        chapters: List<PlayerChapter>,
        durationMs: Long,
        xPx: Float,
        widthPx: Float,
        hitRadiusPx: Float,
    ): Int? {
        if (chapters.isEmpty() || durationMs <= 0 || widthPx <= 0f) return null
        var best: Int? = null
        var bestDistance = hitRadiusPx
        for (chapter in chapters) {
            val distance = kotlin.math.abs(xPx - tickX(chapter.startMs, durationMs, widthPx))
            if (distance <= bestDistance) {
                best = chapter.index
                bestDistance = distance
            }
        }
        return best
    }

    /** 手势总移动小于 [thresholdPx] 才算点按（拖动不受影响）。 */
    fun isTapMovement(startX: Float, startY: Float, endX: Float, endY: Float, thresholdPx: Float): Boolean =
        hypot(endX - startX, endY - startY) < thresholdPx
}