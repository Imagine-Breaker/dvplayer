package com.dvplayer.ui.phone.player

/**
 * 用户没调整过亮度时的起播窗口亮度：最高（100%）。
 * 暗场景 / HDR 在低亮度下观感发灰。
 */
const val DEFAULT_PLAYBACK_BRIGHTNESS = 1f

/**
 * 起播窗口亮度的决策：用户本次进程内手动调整过亮度就沿用 [userBrightness]，
 * 没调整过用 [DEFAULT_PLAYBACK_BRIGHTNESS]。
 */
fun playbackStartBrightness(userBrightness: Float?): Float =
    userBrightness ?: DEFAULT_PLAYBACK_BRIGHTNESS

/**
 * 播放亮度会话缓存（进程级内存，绝不落盘）。
 *
 * 需求（条目 367）：播放时窗口亮度默认最高；用户手动调整亮度（播放页左侧滑动
 * 手势）后把调整值缓存下来，本进程内播放另外的资源（再进播放页 / 页面内换集）
 * 就沿用调整值；只有 app 进程被杀缓存才消失，重新打开 app 恢复自动最高亮度。
 *
 * 因此这里必须是进程级内存持有物：DataStore / SharedPreferences / 文件都不许。
 * 放在 ui-phone 是为了让写入方（[PlayerScreen] 手势）和读取方
 * （app-phone 的 PlaybackActivity 起播）都能直接引用。
 */
object PlaybackBrightnessCache {

    /** 用户最近一次手动调整的亮度；null = 本进程内从未调整过。 */
    @Volatile
    private var userBrightness: Float? = null

    /** 起播窗口亮度：有缓存沿用，否则最高（见 [playbackStartBrightness]）。 */
    val startBrightness: Float
        get() = playbackStartBrightness(userBrightness)

    /**
     * 用户手动调整了亮度（播放页左侧滑动手势）：覆盖缓存。
     * 手势已夹在 [0.02, 1]，这里再兜一次 [0, 1]。
     */
    fun rememberUserAdjustment(value: Float) {
        userBrightness = value.coerceIn(0f, 1f)
    }

    /** 清空缓存（单测模拟「进程重启」用；生产路径没有清除入口）。 */
    fun clear() {
        userBrightness = null
    }
}