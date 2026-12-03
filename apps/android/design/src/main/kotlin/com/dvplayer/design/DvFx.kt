package com.dvplayer.design

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

/**
 * 按压回弹：按下缩到 [pressed]，松手用弹簧弹回。
 *
 * 全 App 没有涟漪（[clickableNoRipple]），点击反馈全靠这个和透明度变化；
 * 幅度要小（0.96–0.97），大了像 iOS 的「抖」。
 */
@Composable
fun Modifier.pressScale(
    interaction: MutableInteractionSource,
    pressed: Float = 0.97f,
): Modifier {
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressed else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 900f),
        label = "pressScale",
    )
    // 静止时不挂 graphicsLayer：列表里每张卡都带一层离屏层，滚动时白白多一层
    // 合成；只有按下 / 回弹的那一百多毫秒才需要。
    return if (scale == 1f) this else this.scale(scale)
}

/**
 * 首屏错峰淡入：前 [maxIndex] 个元素按 [stepMs] 依次淡入，之后的一起进。
 *
 * 只在元素第一次进入组合时播（`rememberSaveable`），列表滚回来不会重播；
 * 用 `graphicsLayer` 改 alpha 而不是改布局，列表测量不受影响。
 */
@Composable
fun Modifier.appearStagger(
    index: Int,
    maxIndex: Int = 7,
    stepMs: Int = 26,
    durationMs: Int = 240,
): Modifier {
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay((index.coerceIn(0, maxIndex) * stepMs).toLong())
        started = true
    }
    val alpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(durationMs, easing = FastOutSlowInEasing),
        label = "appearStagger",
    )
    // 淡入结束后把层摘掉：列表里几十张卡各留一层，滚动时都是额外的合成开销。
    return if (alpha >= 1f) this else this.graphicsLayer { this.alpha = alpha }
}
