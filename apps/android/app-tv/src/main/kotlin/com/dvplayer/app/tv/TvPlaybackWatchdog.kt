package com.dvplayer.app.tv

/**
 * 黑屏看门狗的判定口径（常量 + 纯函数，单测钉住）。
 *
 * noVideo 表示「视频真的没出」，以内核的真实出帧信号为准，不按片源规格或
 * 解码方式猜：
 * - Media3：onVideoSize 回调响过 = 解码器出过帧；
 * - mpv：`vo-configured`（视频输出已创建并配置成功）且解码帧尺寸已知
 *   （video-params，即 MpvPlayer.videoSize()）。
 *
 * 旧口径按「4K + 落到软解」猜「不出画」：真盒实测软解 4K 可以出画（只是
 * 不流畅），猜错会盖出与事实不符的解释层。
 */
internal object TvPlaybackWatchdog {

    /** 起播后的判定点：到点仍没有真实出帧就判 noVideo。 */
    const val CHECK_DELAY_MS = 8_000L

    /** noVideo 置起后的观察间隔：画面后到（慢起播）时撤回解释层。 */
    const val POLL_INTERVAL_MS = 1_000L

    /** 继续观察的上限：到点仍没出帧就保持解释层、停止轮询。 */
    const val FOLLOW_LIMIT_MS = 30_000L
}

/**
 * 黑屏看门狗判定（单测钉住）。三条同时成立才算 noVideo：
 *
 * 1. 没有播放错误——错误走错误层（有重试入口），不叠黑屏解释层；
 * 2. 片源应有视频轨——mediaInfo 没有视频轨是纯音频，「没画面」不是故障；
 *    探测失败（[sourceHasVideo] 为 false）同样不判，未知片源不误报；
 * 3. 内核的真实出帧信号还没建立。
 *
 * 判定不是起播判定点的一次性结果：观察窗口内每秒重评，画面后到即把
 * noVideo 撤回——noVideo 始终表示「视频真的没出（现在）」，不表示「永远不会出」。
 */
internal fun watchdogNoVideo(
    errorPresent: Boolean,
    sourceHasVideo: Boolean,
    videoOutputEstablished: Boolean,
): Boolean = !errorPresent && sourceHasVideo && !videoOutputEstablished