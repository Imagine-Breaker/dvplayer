package com.dvplayer.ui.tv

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings

/**
 * 页面级切换的动效档位。
 *
 * - [SHIFT]：淡入为主 + 轻微位移（正常档）。
 * - [FADE]：只淡入（掉帧降档后的形态：减掉位移、保留淡入）。
 * - [INSTANT]：直接切换（系统减少动态效果开启时）。
 */
enum class TvMotionLevel { SHIFT, FADE, INSTANT }

/**
 * 页面级切换的动效口径：淡入为主 + 轻微位移，时长与幅度都落在
 * 150-250ms / 10-20dp 区间内；缓动用设计语言的减速曲线
 * （Compose 侧 [androidx.compose.animation.core.FastOutSlowInEasing]，
 * Activity 转场侧 `@android:interpolator/decelerate_quint`）。
 */
object TvMotion {

    /** 页内换页时长（毫秒）。 */
    const val PAGE_DURATION_MS = 200

    /** 页内换页的垂直位移（dp）：内容从下方轻微滑入落位。 */
    const val PAGE_SHIFT_DP = 12

    /** 动画时长比例关闭的判定阈值：小于等于它视为「减少动态效果」开启。 */
    private const val SCALE_OFF_THRESHOLD = 0.05f

    /**
     * 解析动效档位。
     *
     * @param reduceMotion 系统减少动态效果是否开启（动画时长比例为 0）。
     * @param jankDowngraded 本进程是否已发生掉帧降档。
     */
    fun level(reduceMotion: Boolean, jankDowngraded: Boolean): TvMotionLevel = when {
        reduceMotion -> TvMotionLevel.INSTANT
        jankDowngraded -> TvMotionLevel.FADE
        else -> TvMotionLevel.SHIFT
    }

    /**
     * 减少动态效果信号：系统三个动画时长比例（窗口 / 转场 / 属性动画）
     * 任一为 0。平台没有独立的「减少动态效果」开关接口，时长比例关到 0
     * 就是系统级信号；读取失败按未开启处理（保留动画）。
     */
    fun isReduceMotion(context: Context): Boolean = runCatching {
        val cr = context.contentResolver
        scaleOff(cr, Settings.Global.WINDOW_ANIMATION_SCALE) ||
            scaleOff(cr, Settings.Global.TRANSITION_ANIMATION_SCALE) ||
            scaleOff(cr, Settings.Global.ANIMATOR_DURATION_SCALE)
    }.getOrDefault(false)

    private fun scaleOff(cr: ContentResolver, key: String): Boolean =
        Settings.Global.getFloat(cr, key, 1f) <= SCALE_OFF_THRESHOLD
}

/**
 * 进程级掉帧降档标记。
 *
 * [TvPageSwitch] 在换页动画期间逐帧采样帧间隔，检测到连续慢帧即置位；
 * 之后的页面切换（含 Activity 转场）读到它即降为纯淡入。进程内粘滞、
 * 不再回升，避免帧率波动时档位来回跳。
 */
object TvJankDowngrade {

    @Volatile
    var downgraded: Boolean = false
        private set

    internal fun mark() {
        downgraded = true
    }
}

/**
 * 帧间隔追踪器（纯逻辑，可单测）。
 *
 * 连续 [SLOW_STREAK] 个帧间隔超过 [SLOW_FRAME_MS] 即判定设备撑不住
 * 当前动效档位（淡入 + 位移），触发降档。阈值取在 30Hz 显示设备的
 * 正常帧间隔（约 33ms）之上，避免误伤。
 */
internal class JankTracker {

    private var slowStreak = 0
    private var triggered = false

    /** 是否已触发降档（触发后粘滞）。 */
    val isTriggered: Boolean get() = triggered

    /**
     * 喂入一个帧间隔（毫秒，与上一帧的时间差）。
     *
     * @return 本次喂入是否触发了降档。
     */
    fun feed(frameIntervalMs: Long): Boolean {
        if (triggered) return true
        slowStreak = if (frameIntervalMs > SLOW_FRAME_MS) slowStreak + 1 else 0
        if (slowStreak >= SLOW_STREAK) {
            triggered = true
            return true
        }
        return false
    }

    companion object {
        /** 慢帧阈值（毫秒）：帧间隔持续超过它视为掉帧。 */
        const val SLOW_FRAME_MS = 50L

        /** 触发降档所需的连续慢帧数。 */
        const val SLOW_STREAK = 2
    }
}

