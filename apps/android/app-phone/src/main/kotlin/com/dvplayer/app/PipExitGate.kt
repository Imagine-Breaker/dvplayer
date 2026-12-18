package com.dvplayer.app

/**
 * 「点小窗 × 关闭」判定状态机（纯 Kotlin，无 Android 依赖，可单测）。
 *
 * 背景：用户点系统 PiP 小窗上的 × 时，系统只把 Activity 送去后台、并不 finish()；
 * 若不主动释放，引擎 / 前台服务 / MediaSession 都会残留，音频在后台继续放。
 * 但「点小窗回全屏」和「点 × 关窗」都会触发 onPictureInPictureModeChanged(false)，
 * 且它与 onStop / onResume 的先后系统不保证，所以要组合多个回调判定
 * 「退出 PiP 后有没有回到前台」——只有退了 PiP 又没回前台才停播。
 *
 * 三种情形里只有一种该停：
 * - 点小窗回全屏：退 PiP 后会走 onResume（回到前台）→ 不停，继续播。
 * - 按 Home 进后台 / 进 PiP 小窗续播：根本没退 PiP（pending 不会被置位）→ 不停。
 * - 点 × 关小窗：退了 PiP 且停在后台（onStop 或宽限期兜底）→ 停。
 *
 * 用法（由 Activity 的生命周期回调驱动，[PlaybackActivity]）：
 * - [onPipExit]：onPictureInPictureModeChanged(false) 时调；返回 true 就启动宽限期定时器。
 * - [onResume]：onResume 时调；返回 true 就取消定时器（回了前台，继续播）。
 * - [onStop]：onStop 时调；返回 true 就立即停（退了 PiP 又进后台 = 点了 ×）。
 * - [onGraceElapsed]：定时器到期时调；返回 true 就兜底停（onStop 没来，仍不在前台）。
 *
 * 线程约束：只在主线程由生命周期回调驱动，无需同步。
 */
internal class PipExitGate {

    /** 已退出 PiP、还在等「是否回到前台」的确认。 */
    var pending: Boolean = false
        private set

    /**
     * 退出了 PiP（onPictureInPictureModeChanged(false)）。
     * 已在退出流程（[android.app.Activity.isFinishing]）里就不必再判定。
     * @return 是否应启动宽限期定时器兜底。
     */
    fun onPipExit(finishing: Boolean): Boolean {
        if (finishing) return false
        pending = true
        return true
    }

    /**
     * 回到前台（onResume）= 点小窗回全屏。
     * @return 是否应取消宽限期定时器。
     */
    fun onResume(): Boolean {
        if (!pending) return false
        pending = false
        return true
    }

    /**
     * 进了后台（onStop）：pending 仍在说明是「退了 PiP 又进后台」= 点了 × 关窗。
     * 只按 Home 进后台 / 正常后台时 pending 为 false，不走这里，现状行为不变。
     * @return 是否应立即停播退出。
     */
    fun onStop(finishing: Boolean): Boolean {
        if (!pending || finishing) return false
        pending = false
        return true
    }

    /**
     * 宽限期到期。[inForeground] 为 Activity 当前是否在前台。
     * pending 仍在且不在前台 = 点了 ×（onStop 没来），兜底停播。
     * @return 是否应停播退出。
     */
    fun onGraceElapsed(inForeground: Boolean): Boolean {
        if (!pending) return false
        pending = false
        return !inForeground
    }
}