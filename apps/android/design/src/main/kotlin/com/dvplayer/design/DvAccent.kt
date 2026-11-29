package com.dvplayer.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * 预设主题色：和桌面端 `AccentTheme.swift` 同一组、同一 hex，id 也保持一致
 * （设置里存的就是这个 id，将来两端同步设置能对得上）。
 */
enum class DvAccentPreset(val id: String, val label: String, val argb: Int) {
    Amber("amber", "琥珀", 0xFFFFB020.toInt()),
    Orange("orange", "橙", 0xFFF97316.toInt()),
    Rose("red", "玫红", 0xFFE11D48.toInt()),
    Purple("purple", "紫", 0xFF7C3AED.toInt()),
    Blue("blue", "蓝", 0xFF2563EB.toInt()),
    Cyan("cyan", "青", 0xFF0891B2.toInt()),
    Green("green", "绿", 0xFF22C55E.toInt()),
    ;

    companion object {
        fun byId(id: String?): DvAccentPreset? = entries.firstOrNull { it.id == id?.trim() }
    }
}

/** 预设色板的 Compose 颜色。放在这里而不是枚举里，枚举保持纯 Kotlin（可单测）。 */
val DvAccentPreset.color: Color get() = Color(argb)

/**
 * 一个主色派生出来的四个角色。
 *
 * - [fill]：填充（按钮、进度条、选中块）；
 * - [ink]：文字 / 图标（已保证对页面背景 ≥ 4.5:1）；
 * - [soft]：选中块 / 图标底的低透明度填充；
 * - [onFill]：填充上的文字（深字还是白字，按对比度自动选）。
 */
class DvAccentColors(
    val fill: Color,
    val ink: Color,
    val soft: Color,
    val onFill: Color,
)

/**
 * 主题色的存储格式与派生。
 *
 * 设置里只存一个字符串：预设 id（`amber` / `orange` / …）或 `custom:RRGGBB`。
 * 和桌面端 `accentColor` 的写法一致。
 */
object DvAccent {

    /** 默认主题色：冷冽玻璃这套走蓝。要跟桌面端默认（琥珀）一致就改成 Amber。 */
    val Default = DvAccentPreset.Blue

    private const val CustomPrefix = "custom:"

    fun defaultBase(): Color = Default.color

    /** 设置里存的值 → 主色。认不出就回默认。 */
    fun baseOf(stored: String?): Color {
        val preset = DvAccentPreset.byId(stored)
        if (preset != null) return preset.color
        val custom = customHex(stored)
        if (custom != null) return Color(custom)
        return defaultBase()
    }

    fun presetOf(stored: String?): DvAccentPreset? = DvAccentPreset.byId(stored)

    /** `custom:RRGGBB` 里的 RRGGBB；不是这种格式返回 null。 */
    fun customHex(stored: String?): Int? {
        val raw = stored?.trim().orEmpty()
        if (!raw.startsWith(CustomPrefix)) return null
        val hex = raw.removePrefix(CustomPrefix)
        if (hex.length != 6 || hex.any { it.digitToIntOrNull(16) == null }) return null
        return (0xFF shl 24) or hex.toInt(16)
    }

    fun encode(preset: DvAccentPreset): String = preset.id

    fun encodeCustom(argb: Int): String = CustomPrefix + "%06X".format(argb and 0xFFFFFF)

    /**
     * 主色 → 四个角色。
     *
     * [background] 用当前主题的页面底色：同一个主色在深浅两套里要派生出不同的
     * 文字色，浅色下压暗、深色下提亮。
     */
    fun derive(base: Color, isDark: Boolean, background: Color): DvAccentColors {
        val baseArgb = base.toArgb()
        val backgroundArgb = background.toArgb()
        return DvAccentColors(
            fill = base,
            ink = Color(DvColorMath.inkFor(baseArgb, backgroundArgb, preferLight = isDark)),
            soft = base.copy(alpha = if (isDark) 0.14f else 0.10f),
            onFill = Color(DvColorMath.onFill(baseArgb)),
        )
    }
}
