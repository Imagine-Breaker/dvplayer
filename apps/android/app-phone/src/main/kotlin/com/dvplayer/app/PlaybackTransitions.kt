package com.dvplayer.app

import android.app.Activity
import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * 播放页的窗口级换页过渡：进入时淡入接管，退出时淡出交还。
 *
 * 播放页是独立 Activity，页面级切换只能落在窗口上：新窗口从主界面淡入（接管），
 * 退场时淡出回主界面（交还）。起播本身不等动画，内核照常并行起播。
 *
 * 系统关闭动画时（开发者选项动画缩放任一为 0，或无障碍「移除动画」开启，
 * 与 Compose 侧 [com.dvplayer.ui.phone.ui.PhoneTransitions] 同一判定）
 * 退化为直接切换。
 */
internal object PlaybackTransitions {

    /**
     * 进入播放页：播放页窗口淡入盖在主界面上。
     * 紧跟 startActivity 之后调用。
     */
    fun open(activity: Activity) {
        if (animationsDisabled(activity)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN,
                R.anim.dv_playback_enter,
                0,
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.dv_playback_enter, 0)
        }
    }

    /**
     * 离开播放页：播放页窗口淡出交还主界面。
     * 紧跟 finish 之后调用。
     */
    fun close(activity: Activity) {
        if (animationsDisabled(activity)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                0,
                R.anim.dv_playback_exit,
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, R.anim.dv_playback_exit)
        }
    }

    /** 系统是否关闭了动画：三条动画缩放（窗口 / 过渡 / 动画程序时长）任一为 0。 */
    private fun animationsDisabled(context: Context): Boolean = runCatching {
        val resolver = context.contentResolver
        listOf(
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f),
            Settings.Global.getFloat(resolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f),
            Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f),
        ).any { it <= 0f }
    }.getOrDefault(false)
}
