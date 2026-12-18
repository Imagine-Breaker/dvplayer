package com.dvplayer.design

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 细轨道滑块：3dp 轨道 + 12dp 实心圆点。
 *
 * 不用 Material 的 Slider——它自带 48dp 高、粗轨道和 Material 3 的「把手」形状，
 * 放在这套设置页里像另一个 App 的控件。这里按下即定位、横向拖动跟手，
 * 拖动时每帧回调，松手再回调一次 [onRelease]（调用方据此落盘）。
 *
 * 手势只接横向位移：竖划整段让给父级滚动（设置页里滑块成排，吞竖划会吞掉
 * 整页滚动）；方向由超过 touch slop 的第一段位移决定，没移动就抬手算点按定位。
 */
@Composable
fun DvSlider(
    progress: Float,
    onProgress: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onRelease: () -> Unit = {},
    tint: Color? = null,
    thumbSize: Dp = 12.dp,
) {
    val p = DvTheme.palette
    val color = tint ?: p.accent
    var trackWidth by remember { mutableIntStateOf(0) }
    val value = progress.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            // 拖拽面 28dp 太小，抬到 44dp（设置页自定义色 / 投送页共用）。
            .height(44.dp)
            .padding(horizontal = thumbSize / 2)
            .onSizeChanged { trackWidth = it.width }
            .pointerInput(trackWidth) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    var horizontal = false
                    var yielded = false
                    var moved = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        if (!horizontal) {
                            if (abs(dy) > slop && abs(dy) >= abs(dx)) {
                                // 竖划：整段让给父级滚动，这里不消费任何事件。
                                yielded = true
                                break
                            }
                            if (abs(dx) > slop && abs(dx) > abs(dy)) horizontal = true
                        }
                        if (horizontal) {
                            moved = true
                            change.consume()
                            val span = trackWidth.coerceAtLeast(1)
                            onProgress((change.position.x / span).coerceIn(0f, 1f))
                        }
                    }
                    if (yielded) return@awaitEachGesture
                    if (horizontal) {
                        onRelease()
                    } else if (!moved) {
                        // 点按：抬手前没移动过，按按下位置直接定位。
                        val span = trackWidth.coerceAtLeast(1)
                        onProgress((down.position.x / span).coerceIn(0f, 1f))
                        onRelease()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(DvRadius.Capsule))
                .background(p.surfaceAlt),
        )
        if (value > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(value)
                    .height(3.dp)
                    .clip(RoundedCornerShape(DvRadius.Capsule))
                    .background(color),
            )
        }
        Box(
            Modifier
                .offset {
                    IntOffset(
                        ((trackWidth - thumbSize.roundToPx()) * value).roundToInt(),
                        0,
                    )
                }
                .size(thumbSize)
                .clip(CircleShape)
                .background(p.text),
        )
    }
}
