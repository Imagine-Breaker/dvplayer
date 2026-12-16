package com.dvplayer.ui.tv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme

/**
 * 敏感值（密码 / 令牌这类）脱敏回显的共用件：[tvSecretEcho] 是打点口径，
 * [TvSecretEyeToggle] 是明文切换目标。
 *
 * 脱敏只影响显示、不改值：存储与提交始终走原值。编辑 / 设置界面打开时
 * 已存凭据以 [tvSecretEcho] 的形态回显（非空白），未填写保持空白。
 */

/**
 * 脱敏回显口径：[revealed] 为假按实际长度打点，点数上限 [maxDots]
 * （更长的值交给显示省略号，不打满屏圆点）；为真原样返回。
 * 空串恒回空串——没填就没有可回显的值。
 */
internal fun tvSecretEcho(value: String, revealed: Boolean, maxDots: Int = 32): String =
    if (revealed) value else "•".repeat(value.length.coerceAtMost(maxDots))

/**
 * 敏感输入框右侧的眼睛切换按钮（脱敏 ↔ 明文）：TV 上是焦点目标——
 * focusable 进 DPAD 焦点链，OK（DPAD 中心 / ENTER）经 preview 直落
 * [onToggle]（叠了 focusable 后 clickable 的键 click 不触发，两条路都
 * 保住，同 TvLiveScreen 焦点单元的口径）；触摸点击走 clickable。
 *
 * 切换只翻调用方的回显态，不碰值；OK 切换后焦点仍在本按钮，可再按切回。
 * 语义带 contentDescription（「显示明文」/「隐藏明文」），测试与无障碍
 * 按状态定位。
 */
@Composable
internal fun TvSecretEyeToggle(
    revealed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
                ) {
                    onToggle()
                    true
                } else {
                    false
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onToggle)
            .tvFocusRing(focused, shape)
            .semantics { contentDescription = if (revealed) "隐藏明文" else "显示明文" }
            .padding(horizontal = 7.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        DvGlyph(
            if (revealed) DvGlyph.EyeOff else DvGlyph.Eye,
            tint = if (focused) palette.text else palette.muted,
            sizeDp = 16,
        )
    }
}