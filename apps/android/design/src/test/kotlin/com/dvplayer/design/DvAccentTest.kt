package com.dvplayer.design

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 主题色派生：换一个主色不能把文字对比度换没了。
 *
 * 这里用真实的调色板背景做基准（深色 `#05070C` / 浅色 `#F3F5F9`），而不是写死
 * 两个数字——以后调背景色，测试会跟着一起变。
 */
class DvAccentTest {

    private val palettes = listOf(DvPalettes.Dark, DvPalettes.Light)

    @Test
    fun `每个预设色在深浅两套里都够 4_5 比 1`() {
        for (preset in DvAccentPreset.entries) {
            for (palette in palettes) {
                val colors = DvAccent.derive(preset.color, palette.isDark, palette.background)
                val ink = DvColorMath.contrastRatio(colors.ink.toArgb(), palette.background.toArgb())
                val onFill = DvColorMath.contrastRatio(
                    colors.onFill.toArgb(),
                    colors.fill.toArgb(),
                )
                assertTrue(
                    "${preset.id} @ ${if (palette.isDark) "dark" else "light"}：文字色对比度 $ink",
                    ink >= DvColorMath.MinTextContrast,
                )
                assertTrue(
                    "${preset.id} @ ${if (palette.isDark) "dark" else "light"}：填充上文字 $onFill",
                    onFill >= DvColorMath.MinTextContrast,
                )
            }
        }
    }

    @Test
    fun `浅色下亮琥珀会被压暗，深色下冷蓝会被提亮`() {
        val light = DvPalettes.Light
        val amber = DvAccent.derive(DvAccentPreset.Amber.color, isDark = false, background = light.background)
        val amberFill = DvColorMath.relativeLuminance(DvAccentPreset.Amber.argb)
        assertTrue(
            "琥珀在浅色下应该比原色暗",
            DvColorMath.relativeLuminance(amber.ink.toArgb()) < amberFill,
        )

        val dark = DvPalettes.Dark
        val blue = DvAccent.derive(DvAccentPreset.Blue.color, isDark = true, background = dark.background)
        val blueFill = DvColorMath.relativeLuminance(DvAccentPreset.Blue.argb)
        assertTrue(
            "冷蓝在深色下应该比原色亮",
            DvColorMath.relativeLuminance(blue.ink.toArgb()) > blueFill,
        )
    }

    @Test
    fun `主色本身够对比度时原样当文字色`() {
        // 深色主题 + 琥珀：原色对近黑背景已经过 4.5，不该被改。
        val dark = DvPalettes.Dark
        val colors = DvAccent.derive(DvAccentPreset.Amber.color, isDark = true, background = dark.background)
        assertEquals(DvAccentPreset.Amber.argb, colors.ink.toArgb())
    }

    @Test
    fun `选中块底色按主题给 10 和 14 透明度`() {
        val dark = DvPalettes.Dark
        val light = DvPalettes.Light
        assertEquals(
            0.14f,
            DvAccent.derive(DvAccentPreset.Amber.color, true, dark.background).soft.alpha,
            0.01f,
        )
        assertEquals(
            0.10f,
            DvAccent.derive(DvAccentPreset.Amber.color, false, light.background).soft.alpha,
            0.01f,
        )
    }

    @Test
    fun `自定义颜色存取一致`() {
        val stored = DvAccent.encodeCustom(0x123456)
        assertEquals("custom:123456", stored)
        assertEquals(0xFF123456.toInt(), DvAccent.baseOf(stored).toArgb())
        assertEquals(0x123456, DvAccent.customHex(stored)?.and(0xFFFFFF))
        assertTrue("自定义不挂预设", DvAccent.presetOf(stored) == null)
    }

    @Test
    fun `认不出的值回默认色`() {
        val default = DvAccent.Default.color.toArgb()
        assertEquals(default, DvAccent.baseOf(null).toArgb())
        assertEquals(default, DvAccent.baseOf("").toArgb())
        assertEquals(default, DvAccent.baseOf("bogus").toArgb())
        assertEquals(default, DvAccent.baseOf("custom:zzzzzz").toArgb())
        assertEquals(default, DvAccent.baseOf("custom:12345").toArgb())
    }

    @Test
    fun `预设 id 和桌面端保持一致`() {
        // 桌面端 AccentTheme.swift 的 rawValue，改这里等于改存储格式。
        assertEquals(
            listOf("amber", "orange", "red", "purple", "blue", "cyan", "green"),
            DvAccentPreset.entries.map { it.id },
        )
    }
}
