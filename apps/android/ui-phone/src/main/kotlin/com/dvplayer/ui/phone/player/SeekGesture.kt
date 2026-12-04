package com.dvplayer.ui.phone.player

/**
 * 视频区左右滑 seek 的换算跨度：整屏宽度约等于 2 分钟。
 *
 * 不能按整片时长换算（`totalX / width * durationMs`）：1 小时的片子手指挪
 * 2% 屏宽就跳 1 分钟，在片头附近轻轻一划直接回到 0、拖到屏幕末端直接到片尾，
 * 和「从当前位置增减一点」的直觉相反。短视频仍按整片时长算，保证一次滑到头。
 */
const val GESTURE_SEEK_SPAN_MS = 120_000L

/**
 * 横滑 seek 的目标位置：在 [basePositionMs] 上按「整屏宽度 ≈ [GESTURE_SEEK_SPAN_MS]」
 * 增减，并夹在 `[0, durationMs]` 里。
 *
 * [totalX] 是本次拖动累计的横向位移（px，右正左负）。时长未知（0）时原样返回
 * [basePositionMs]（不夹取），调用方也不要提交这次 seek——否则会被夹成 0。
 */
fun gestureSeekTarget(
    basePositionMs: Long,
    totalX: Float,
    widthPx: Float,
    durationMs: Long,
): Long {
    val total = durationMs.coerceAtLeast(0)
    if (widthPx <= 0f || total == 0L) return basePositionMs
    val span = total.coerceAtMost(GESTURE_SEEK_SPAN_MS)
    val target = basePositionMs + (totalX / widthPx * span).toLong()
    return target.coerceIn(0, total)
}
