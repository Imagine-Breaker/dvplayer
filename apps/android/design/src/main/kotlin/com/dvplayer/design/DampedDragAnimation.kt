package com.dvplayer.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * tabbar 选中胶囊的动画状态机，照搬 Kyant0/AndroidLiquidGlass 的
 * `DampedDragAnimation`（`utils/DampedDragAnimation.kt`），只去掉了拖动用的
 * 手势 modifier——这里只做点击切换，位置由外部 [animateToValue] 驱动。
 *
 * 之所以整段照搬而不是自己调参数：点击时的观感几乎全部来自这里的几个弹簧
 * 常数和「按下 → 滑到位 → 松开」的时序。自己拍参数时要么滑得太快看不见，
 * 要么放大过头，而这里的组合是调过的。
 *
 * 关键时序（[animateToValue]）：
 * 1. `press()`：胶囊先鼓起来（[pressedScale]），这一步是立刻的；
 * 2. `valueAnimation` 用 [valueAnimationSpec] 滑到目标位置；
 * 3. `release()`：等胶囊**真的快到位**了才缩回原尺寸。
 *
 * 所以滑动全程胶囊是「鼓着的」，即使底色对比不强，也能看出它从哪儿来。
 */
class DampedDragAnimation(
    private val animationScope: CoroutineScope,
    initialValue: Float,
    private val valueRange: ClosedRange<Float>,
    private val visibilityThreshold: Float,
    private val initialScale: Float = 1f,
    /** 按下时胶囊放大到多少。参考实现是 78/56 ≈ 1.39。 */
    private val pressedScale: Float = 78f / 56f,
) {
    // 下面几个 spring 全部是参考实现的原值，不要随手改：
    // stiffness 1000 + dampingRatio 1 是临界阻尼，滑动不回头、也不拖沓。
    private val valueAnimationSpec = spring<Float>(1f, 1000f, visibilityThreshold)
    private val velocityAnimationSpec = spring<Float>(0.5f, 300f, visibilityThreshold * 10f)
    private val pressProgressAnimationSpec = spring<Float>(1f, 1000f, 0.001f)
    private val scaleXAnimationSpec = spring<Float>(0.6f, 250f, 0.001f)
    private val scaleYAnimationSpec = spring<Float>(0.7f, 250f, 0.001f)

    private val valueAnimation = Animatable(initialValue, visibilityThreshold)
    private val velocityAnimation = Animatable(0f, 5f)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val scaleXAnimation = Animatable(initialScale, 0.001f)
    private val scaleYAnimation = Animatable(initialScale, 0.001f)

    private val mutatorMutex = MutatorMutex()
    private val velocityTracker = VelocityTracker()

    /** 当前停在哪个位置（0..count-1，可以是小数）。 */
    val value: Float get() = valueAnimation.value
    val targetValue: Float get() = valueAnimation.targetValue
    /** 0..1，按下 / 放开的进度。驱动透镜折射强度、内阴影、高光。 */
    val pressProgress: Float get() = pressProgressAnimation.value
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    val velocity: Float get() = velocityAnimation.value

    fun press() {
        velocityTracker.resetTracking()
        animationScope.launch {
            launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(pressedScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(pressedScale, scaleYAnimationSpec) }
        }
    }

    fun release() {
        animationScope.launch {
            withFrameNanos { }
            // 还没滑到位就先等着：等到离目标小于 2.5% 再缩回，否则胶囊会
            // 「一边滑一边缩」，看着像半路泄气。
            if (value != targetValue) {
                val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
                snapshotFlow { valueAnimation.value }
                    .filter { abs(it - targetValue) < threshold }
                    .first()
            }
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(initialScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(initialScale, scaleYAnimationSpec) }
        }
    }

    /** 拖动时用：位置跟着手指走，并记录速度（速度驱动拉伸）。 */
    fun updateValue(value: Float) {
        val target = value.coerceIn(valueRange)
        animationScope.launch {
            launch { valueAnimation.animateTo(target, valueAnimationSpec) { updateVelocity() } }
        }
    }

    /**
     * 点击切换：先鼓起，再滑到 [value]，快到位时缩回。
     *
     * 注意这里必须用 `coroutineScope { }` 把子动画包起来：
     * 之前直接写 `mutate { launch { ... } }`，`launch` 挂到的是外层 scope，
     * 不受 [MutatorMutex] 管，连点时前一个动画还在跑、后一个又启动，两个动画
     * 抢同一个 `Animatable`，胶囊会从中间位置直接跳到终点（日志里 0.02 → 1.90
     * 只隔一帧）。包进 `coroutineScope` 后，新的点击取消旧的整组动画，位置
     * 永远连续。
     */
    fun animateToValue(value: Float) {
        animationScope.launch {
            mutatorMutex.mutate {
                coroutineScope {
                    press()
                    val target = value.coerceIn(valueRange)
                    launch { valueAnimation.animateTo(target, valueAnimationSpec) }
                    if (velocity != 0f) {
                        launch { velocityAnimation.animateTo(0f, velocityAnimationSpec) }
                    }
                    release()
                }
            }
        }
    }

    private fun updateVelocity() {
        velocityTracker.addPosition(
            System.nanoTime() / 1_000_000,
            Offset(value, 0f),
        )
        val targetVelocity =
            velocityTracker.calculateVelocity().x / (valueRange.endInclusive - valueRange.start)
        animationScope.launch { velocityAnimation.animateTo(targetVelocity, velocityAnimationSpec) }
    }
}
