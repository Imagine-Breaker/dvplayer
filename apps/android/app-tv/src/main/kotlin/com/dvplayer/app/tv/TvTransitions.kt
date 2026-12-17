package com.dvplayer.app.tv

import android.app.Activity
import android.content.Context
import android.os.Build
import com.dvplayer.ui.tv.TvJankDowngrade
import com.dvplayer.ui.tv.TvMotion

/**
 * Activity 级页面切换转场，口径与页内切换（[TvMotion]）一致：
 *
 * - 进详情：淡入为主 + 从前进方向（右侧）轻推入；出详情：反向淡出
 *   （向右侧轻微推回 + 淡出）。
 * - 进出播放页：淡入接管 / 淡出交还，纯淡入无位移。窗口级转场不阻塞
 *   起播：SurfaceView 的 surface 不等转场结束，视频该多快多快。
 * - 系统减少动态效果开启时全部退化为直接切换；掉帧降档后详情页的
 *   位移形态降为纯淡入（[TvJankDowngrade]）。
 * - 转场期间不锁输入；快速返回由系统打断未完成的转场，无需额外处理。
 *
 * 平台接口分两路：
 * - API 34+：[Activity.overrideActivityTransition]。目标页在 onCreate
 *   注册自己的 OPEN（进场）与 CLOSE（退场）动画，发起方不用关心。
 * - API 34 以下：[Activity.overridePendingTransition] 兜底。发起方在
 *   startActivity 之后立即注册进场动画；退场页在 finish() 之后立即
 *   注册退场动画（各 [open*] / [*AfterFinish] 方法）。
 */
internal object TvTransitions {

    /** 详情页进场 / 退场动画资源；掉帧降档后换纯淡入形态。 */
    private fun detailEnter(context: Context): Int =
        if (TvJankDowngrade.downgraded) R.anim.tv_detail_enter_fade else R.anim.tv_detail_enter

    private fun detailExit(context: Context): Int =
        if (TvJankDowngrade.downgraded) R.anim.tv_detail_exit_fade else R.anim.tv_detail_exit

    // ------------------------------------------------------------ API 34+：目标页自注册

    /**
     * 详情页在 onCreate 调用：注册本页的 OPEN / CLOSE 转场。
     * API 34 以下是空操作（走 [openDetail] / [closeDetailAfterFinish] 兜底）。
     */
    fun registerDetailTransitions(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val reduce = TvMotion.isReduceMotion(activity)
        activity.overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_OPEN,
            if (reduce) 0 else detailEnter(activity),
            0,
        )
        activity.overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_CLOSE,
            0,
            if (reduce) 0 else detailExit(activity),
        )
    }

    /**
     * 播放页在 onCreate 调用：注册本页的 OPEN / CLOSE 转场。
     * API 34 以下是空操作（走 [openPlayback] / [closePlaybackAfterFinish] 兜底）。
     */
    fun registerPlaybackTransitions(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val reduce = TvMotion.isReduceMotion(activity)
        activity.overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_OPEN,
            if (reduce) 0 else R.anim.tv_playback_enter,
            0,
        )
        activity.overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_CLOSE,
            0,
            if (reduce) 0 else R.anim.tv_playback_exit,
        )
    }

    // ------------------------------------------------------------ API 34 以下兜底

    /**
     * 发起方在 startActivity 打开详情页之后立即调用。
     * API 34+ 是空操作（详情页已在 onCreate 自注册 OPEN）。
     */
    @Suppress("DEPRECATION") // overridePendingTransition 是 API 34 以下的唯一兜底。
    fun openDetail(from: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val enter = if (TvMotion.isReduceMotion(from)) 0 else detailEnter(from)
        from.overridePendingTransition(enter, 0)
    }

    /**
     * 发起方在 startActivity 打开播放页之后立即调用。
     * API 34+ 是空操作（播放页已在 onCreate 自注册 OPEN）。
     */
    @Suppress("DEPRECATION")
    fun openPlayback(from: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val enter = if (TvMotion.isReduceMotion(from)) 0 else R.anim.tv_playback_enter
        from.overridePendingTransition(enter, 0)
    }

    /**
     * 详情页在 super.finish() 之后立即调用（BACK / 代码退出都经 [Activity.finish]）。
     * API 34+ 是空操作（CLOSE 已在 onCreate 自注册）。
     */
    @Suppress("DEPRECATION")
    fun closeDetailAfterFinish(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val exit = if (TvMotion.isReduceMotion(activity)) 0 else detailExit(activity)
        activity.overridePendingTransition(0, exit)
    }

    /**
     * 播放页在 super.finish() 之后立即调用。
     * API 34+ 是空操作（CLOSE 已在 onCreate 自注册）。
     */
    @Suppress("DEPRECATION")
    fun closePlaybackAfterFinish(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val exit = if (TvMotion.isReduceMotion(activity)) 0 else R.anim.tv_playback_exit
        activity.overridePendingTransition(0, exit)
    }
}