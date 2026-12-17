package com.dvplayer.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 页级切换动画：淡入为主 + 轻微垂直位移，[pageKey] 每次变化播一次。
 *
 * - 旧页直接移除、新页从透明淡入（纯淡入，不做交叉淡化——低端机更轻）。
 * - 系统减少动态效果开启时直接显示；掉帧降档后只保留淡入、去掉位移。
 * - 动画期间不锁输入：中途换目标时旧动画直接取消、新页从头淡入
 *   （连点取最新目标，不排队不崩溃）。
 *
 * 位移 / 透明度都走 [graphicsLayer]，只改合成不改布局，列表测量不受影响。
 *
 * @param pageKey 页面标识；变化即视为一次换页。
 */
@Composable
fun TvPageSwitch(
    pageKey: Any,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    val level = remember(pageKey) {
        TvMotion.level(TvMotion.isReduceMotion(context), TvJankDowngrade.downgraded)
    }
    if (level == TvMotionLevel.INSTANT) {
        Box(modifier, content = content)
        return
    }
    key(pageKey) {
        val alpha = remember { Animatable(0f) }
        val shift = remember { Animatable(TvMotion.PAGE_SHIFT_DP.toFloat()) }
        LaunchedEffect(Unit) {
            coroutineScope {
                // 帧间隔采样只挂在带位移的档位上，且走 Compose 帧时钟
                // （withFrameNanos）：真机上就是逐 vsync 帧采样，掉帧判定
                // 与 [JankTracker] 口径不变；单测环境里它随虚拟时钟挂起，
                // 不独立占用 Android looper（Choreographer 自续投在
                // Robolectric 下会把主线程空转占满）。动画结束即取消。
                val sampler = if (level == TvMotionLevel.SHIFT) launch {
                    val tracker = JankTracker()
                    var lastFrameNs = -1L
                    while (true) {
                        withFrameNanos { ns ->
                            if (lastFrameNs >= 0L && tracker.feed((ns - lastFrameNs) / 1_000_000L)) {
                                TvJankDowngrade.mark()
                            }
                            lastFrameNs = ns
                        }
                    }
                } else null
                try {
                    launch {
                        alpha.animateTo(1f, tween(TvMotion.PAGE_DURATION_MS, easing = FastOutSlowInEasing))
                    }
                    shift.animateTo(0f, tween(TvMotion.PAGE_DURATION_MS, easing = FastOutSlowInEasing))
                } finally {
                    // 中途被取消（快速换页）或动画走完：采样协程一起收。
                    sampler?.cancel()
                }
            }
        }
        Box(
            modifier.graphicsLayer {
                this.alpha = alpha.value
                // translationY 是像素（Float）：dp 经 Density 换算。
                translationY = if (level == TvMotionLevel.SHIFT) shift.value.dp.toPx() else 0f
            },
            content = content,
        )
    }
}