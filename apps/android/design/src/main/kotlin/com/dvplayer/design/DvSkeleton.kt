package com.dvplayer.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 骨架屏方块：呼吸明暗，不用横扫的高光（低端机上一整排渐变位移会掉帧）。
 *
 * 只画底色，尺寸和圆角由调用方给，这样海报、hero、文字条都是同一个呼吸节奏。
 */
@Composable
fun DvSkeleton(
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
) {
    val p = DvTheme.palette
    val transition = rememberInfiniteTransition(label = "skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    val base = if (p.isDark) Color.White else Color.Black
    val alpha = (if (p.isDark) 0.07f else 0.055f) * pulse
    Box(
        modifier
            .clip(RoundedCornerShape(corner))
            .background(base.copy(alpha = alpha)),
    )
}
