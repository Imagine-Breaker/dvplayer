package com.dvplayer.ui.phone.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * 换页过渡动画的统一规格（四端共值，见 docs/UI-DESIGN.md「换页过渡」一节）。
 *
 * 淡入为主、轻微位移 10–20dp、时长 150–250ms，缓动用与按压反馈同一条减速曲线
 * （[FastOutSlowInEasing]）。覆盖三类页面级切换：
 *
 * - 主导航换页：纯淡入 + 轻微垂直位移；
 * - 进出详情页：进 = 从前进方向轻推入，出 = 反向淡出；
 * - 进出播放页：窗口级淡入接管 / 淡出交还（实现在 app-phone 的 PlaybackTransitions）。
 *
 * 系统关闭动画时（开发者选项动画缩放任一为 0，或无障碍「移除动画」开启）
 * 全部退化为直接切换，见 [rememberPageTransitionsEnabled]。
 */
object PhoneTransitions {

    /** 淡入 / 推入时长（ms）。 */
    const val ENTER_MS = 200

    /** 快速淡出时长（ms）。 */
    const val EXIT_MS = 160

    /** 位移量级：16dp，落在 10–20dp 的规格区间内。 */
    val OFFSET = 16.dp

    /** 减速曲线，与设计语言里按压回弹用的同一条。 */
    val EASING = FastOutSlowInEasing

    /**
     * 系统是否关闭了动画：开发者选项的三条动画缩放（窗口 / 过渡 / 动画程序时长）
     * 任一为 0 即视为关闭；无障碍「移除动画」写的也是这三条，同一判定覆盖。
     */
    fun systemAnimationsDisabled(context: Context): Boolean = runCatching {
        val resolver = context.contentResolver
        listOf(
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f),
            Settings.Global.getFloat(resolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f),
            Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f),
        ).any { it <= 0f }
    }.getOrDefault(false)
}

/**
 * 换页动画是否启用。系统关闭动画时返回 false，三类页面级切换都退化为直接切换。
 */
@Composable
fun rememberPageTransitionsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) { !PhoneTransitions.systemAnimationsDisabled(context) }
}

/** 主导航换页：新页淡入 + 轻微上移，旧页快速淡出（纯淡入为主，不做水平推入）。 */
fun tabSwitchTransform(offsetPx: Int): ContentTransform =
    (fadeIn(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING)) +
        slideInVertically(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING)) { offsetPx })
        .togetherWith(fadeOut(tween(PhoneTransitions.EXIT_MS, easing = PhoneTransitions.EASING)))

/** 栈进页（进详情等）：新页淡入 + 从右侧轻推入，旧页淡出。 */
fun routePushTransform(offsetPx: Int): ContentTransform =
    (fadeIn(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING)) +
        slideInHorizontally(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING)) { offsetPx })
        .togetherWith(fadeOut(tween(PhoneTransitions.EXIT_MS, easing = PhoneTransitions.EASING)))

/** 栈退页（出详情等）：新页淡入，被退的页向右退出 + 淡出（与推入相反的方向）。 */
fun routePopTransform(offsetPx: Int): ContentTransform =
    fadeIn(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING))
        .togetherWith(
            slideOutHorizontally(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING)) { offsetPx } +
                fadeOut(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING)),
        )

/** 栈顶替换（换源等，深度不变）：纯淡入淡出，无位移。 */
fun routeFadeTransform(): ContentTransform =
    fadeIn(tween(PhoneTransitions.ENTER_MS, easing = PhoneTransitions.EASING))
        .togetherWith(fadeOut(tween(PhoneTransitions.EXIT_MS, easing = PhoneTransitions.EASING)))
