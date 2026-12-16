package com.dvplayer.ui.phone.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.clickableNoRipple

/**
 * 敏感输入框「脱敏 ↔ 明文」查看切换的共用件。
 *
 * 约定（凭据脱敏回显）：
 * - 每个框持一份独立的显隐状态，默认脱敏；
 * - 点眼睛只在脱敏 / 明文之间切换【显示】，输入框的值自始至终不变；
 * - 不设二次验证。
 *
 * 脱敏形态分两种：常规凭据用 [androidx.compose.ui.text.input.PasswordVisualTransformation]
 * 按实际长度打点；网盘 Cookie 这类长凭据用 [FixedMaskVisualTransformation] 固定遮罩，
 * 不随长度打点、也不暴露字符数。
 */

/** 返回（当前是否明文, 切换回调）。默认脱敏；切换只改显示、不改值。 */
@Composable
fun rememberSecretReveal(): Pair<Boolean, () -> Unit> {
    val revealedState = remember { mutableStateOf(false) }
    return revealedState.value to { revealedState.value = !revealedState.value }
}

/**
 * 输入框右侧的眼睛按钮。图标跟随当前显隐状态：脱敏时是闭眼斜杠（EyeOff），
 * 明文时是睁眼（Eye），与「我的媒体」里显隐切换同一套画法。
 */
@Composable
fun SecretRevealToggle(
    revealed: Boolean,
    onToggle: () -> Unit,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .semantics {
                contentDescription = if (revealed) "隐藏敏感信息" else "显示敏感信息"
            }
            .clickableNoRipple(onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        DvGlyph(
            glyph = if (revealed) DvGlyph.Eye else DvGlyph.EyeOff,
            tint = tint,
            sizeDp = 16,
        )
    }
}

/**
 * 长凭据（网盘 Cookie 这类整段粘贴的值）的固定遮罩：只要非空就显示固定一段圆点，
 * 不按实际长度打点、也不暴露字符数，避免超长值打出满屏圆点还泄了长度。
 *
 * 该框以粘贴为主、不做逐字符编辑；遮罩与原文长度不一致，偏移映射只能做保守钳制
 * （见 [OffsetMapping] 两个方向的 coerce），点眼睛切回明文即可核对或修改。
 */
class FixedMaskVisualTransformation(
    private val mask: String = DEFAULT_FIXED_MASK,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.length == 0) {
            return TransformedText(AnnotatedString(""), IdentityOffsetMapping)
        }
        val logicalLength = text.length
        val visualLength = mask.length
        return TransformedText(
            AnnotatedString(mask),
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int =
                    offset.coerceIn(0, visualLength)

                override fun transformedToOriginal(offset: Int): Int =
                    offset.coerceIn(0, logicalLength)
            },
        )
    }

    private companion object {
        // 固定 12 个圆点：只表达「已填写」，不随值变化。
        const val DEFAULT_FIXED_MASK = "••••••••••••"

        // 空值时遮罩也为空，偏移恒等。
        val IdentityOffsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = offset
            override fun transformedToOriginal(offset: Int): Int = offset
        }
    }
}