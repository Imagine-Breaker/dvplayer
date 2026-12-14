package com.dvplayer.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.design.DvTheme

/**
 * TV 屏幕键盘：搜索等输入场景的 DPAD 全程可操作输入，不依赖 IME。
 *
 * 布局照 TV 端常见虚拟键盘：数字行 + QWERTY 三行 + 功能行（空格 / 清空 / 搜索）。
 * 每个键都是焦点目标：方向键移焦、OK 落键；焦点环 2dp 主色永不隐藏
 * （搜索键是主色填充，焦点环改用白色才看得见，是唯一例外）。
 *
 * 只出小写字母与数字：搜索词大小写不敏感（服务端归一），中文输入需要
 * IME / 拼音表，不在本轮范围（见交付说明的遗留缺口）。
 *
 * [symbols] 给地址 / 目录 / 凭据类输入加一层符号开关（功能行的「符号」键）：
 * 打开后字母三行换成常用符号行（`. : / - _ @ # +`），再按回「字母」。
 * 搜索页不传这个参数，键盘保持原样。[confirmLabel] 是主键文案
 * （搜索页是「搜索」，表单里是「完成」）。
 */
@Composable
fun TvKeyboard(
    onType: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    symbols: Boolean = false,
    confirmLabel: String = "搜索",
) {
    val keyWidth = 70.dp
    val keyHeight = 50.dp
    val gap = 7.dp
    // 初始焦点落第一个键：进搜索页 / 点开输入时焦点已经在键盘上，少按一次键。
    val firstKey = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        runCatching { firstKey.requestFocus() }
    }
    // 符号层开关：只在 [symbols] 场景出现；关掉键盘后状态随组合销毁。
    var symbolMode by remember { mutableStateOf(false) }
    // 切到不开符号层的字段（如端口）时复位符号层：否则层还开着，
    // 切换键却不渲染（symbols=false），按键又被字母层过滤，回不去。
    // 口径钉在纯函数 [resetSymbolMode]（有单测钉住，行为零变化）。
    androidx.compose.runtime.LaunchedEffect(symbols) {
        symbolMode = resetSymbolMode(symbols, symbolMode)
    }
    Column(
        modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TvKeyRow(
            keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            width = keyWidth,
            height = keyHeight,
            gap = gap,
            firstFocusRequester = firstKey,
            onKey = onType,
        )
        Spacer(Modifier.height(gap))
        if (symbolMode) {
            // 符号行：地址 / 端口 / 目录 / 凭据要用的字符一次给齐。
            TvKeyRow(
                keys = listOf(".", ":", "/", "-", "_", "@", "#", "+"),
                width = 88.dp,
                height = keyHeight,
                gap = gap,
                onKey = onType,
            )
        } else {
            TvKeyRow(
                keys = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                width = keyWidth,
                height = keyHeight,
                gap = gap,
                onKey = onType,
            )
            Spacer(Modifier.height(gap))
            TvKeyRow(
                keys = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
                width = keyWidth,
                height = keyHeight,
                gap = gap,
                onKey = onType,
            )
        }
        Spacer(Modifier.height(gap))
        if (symbolMode) {
            // 符号模式：退格加宽一档好按，空格占满剩余宽度。
            Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                TvKey(label = "⌫", width = 280.dp, height = keyHeight, onClick = onBackspace)
                TvKey(label = "空格", width = 460.dp, height = keyHeight, onClick = { onType(" ") })
            }
        } else {
            // 最后一行字母 + 退格：退格加宽一档，遥控器上误触少。
            Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                TvKeyRow(
                    keys = listOf("z", "x", "c", "v", "b", "n", "m"),
                    width = keyWidth,
                    height = keyHeight,
                    gap = gap,
                    onKey = onType,
                )
                Spacer(Modifier.width(gap))
                TvKey(
                    label = "⌫",
                    width = keyWidth + 24.dp,
                    height = keyHeight,
                    onClick = onBackspace,
                )
            }
            Spacer(Modifier.height(gap))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            if (!symbolMode) {
                TvKey(label = "空格", width = 280.dp, height = keyHeight, onClick = { onType(" ") })
            }
            TvKey(label = "清空", width = 130.dp, height = keyHeight, onClick = onClear)
            if (symbols) {
                TvKey(
                    label = if (symbolMode) "字母" else "符号",
                    width = 110.dp,
                    height = keyHeight,
                    onClick = { symbolMode = toggleSymbolMode(symbols, symbolMode) },
                )
            }
            TvKey(label = confirmLabel, width = 150.dp, height = keyHeight, accent = true, onClick = onSearch)
        }
    }
}

/**
 * 符号层「符号 / 字母」切换键的纯口径：字段支持符号层（[symbols]=true）
 * 才翻转，不支持恒为关（该场景切换键本就不渲染，这里是双保险）。
 * 有单测钉住，防止回归。
 */
internal fun toggleSymbolMode(symbols: Boolean, symbolMode: Boolean): Boolean =
    if (symbols) !symbolMode else false

/**
 * [symbols] 参数变化后的符号层复位纯口径：字段不支持符号层时层必须复位
 * ——否则层还开着、切换键却不渲染（symbols=false），按键又被字母层过滤，
 * 用户回不到字母层（评审修过的回归点，单测钉住）。
 * 字段支持时保留当前层状态：实际流转里离开无符号层字段时层已复位，
 * 进入有符号层字段时这里拿到的恒是 false，行为与原 `symbolMode = false` 一致。
 */
internal fun resetSymbolMode(symbols: Boolean, symbolMode: Boolean): Boolean =
    if (symbols) symbolMode else false

@Composable
private fun TvKeyRow(
    keys: List<String>,
    width: Dp,
    height: Dp,
    gap: Dp,
    onKey: (String) -> Unit,
    firstFocusRequester: FocusRequester? = null,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
        keys.forEachIndexed { index, key ->
            TvKey(
                label = key,
                width = width,
                height = height,
                onClick = { onKey(key) },
                focusRequester = firstFocusRequester?.takeIf { index == 0 },
            )
        }
    }
}

/**
 * 单个键：玻璃底 + 焦点态 2dp 主色环（永不隐藏）。accent 键（搜索）是
 * 主色填充，焦点环改白色描边——主色环压主色底看不见。
 */
@Composable
private fun TvKey(
    label: String,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    accent: Boolean = false,
    focusRequester: FocusRequester? = null,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .width(width)
            .height(height)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(
                when {
                    accent -> palette.accent
                    focused -> palette.glassPill
                    else -> palette.glass
                },
                shape,
            )
            .then(
                if (focused) {
                    Modifier.border(2.dp, if (accent) Color.White else palette.accent, shape)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (accent) palette.onAccent else palette.text,
            fontSize = if (accent || label.length == 1) 17.sp else 13.sp,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
