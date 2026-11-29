package com.dvplayer.design

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 主题色的数学部分：全部按 ARGB Int 算，不依赖 Compose / Android，纯 JVM 可测。
 *
 * 为什么需要它：预设里亮琥珀 `#FFB020` 在白底只有 1.9:1，直接当正文色不合格。
 * 设置里换色只存一个主色，文字色 / 图标色 / 选中块底色都在这里派生，换色不用
 * 手调一整套色板（和桌面端 `AccentPalette` 同一套口径）。
 */
internal object DvColorMath {

    /** 正文文字的最低对比度（WCAG AA）。 */
    const val MinTextContrast = 4.5

    private const val White = 0xFFFFFFFF.toInt()
    private const val NearBlack = 0xFF0B0D10.toInt()

    fun red(argb: Int): Int = (argb ushr 16) and 0xFF
    fun green(argb: Int): Int = (argb ushr 8) and 0xFF
    fun blue(argb: Int): Int = argb and 0xFF

    private fun linear(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /** WCAG 相对亮度（忽略 alpha：这些颜色都是不透明的填充）。 */
    fun relativeLuminance(argb: Int): Double {
        val r = linear(red(argb))
        val g = linear(green(argb))
        val b = linear(blue(argb))
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(a: Int, b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** 线性混合两色，`t` 是向 [to] 靠的比例；结果保持不透明。 */
    fun blend(from: Int, to: Int, t: Double): Int {
        if (t <= 0.0) return from or (0xFF shl 24)
        if (t >= 1.0) return to or (0xFF shl 24)
        fun mix(a: Int, b: Int) = (a + (b - a) * t).roundToInt().coerceIn(0, 255)
        val r = mix(red(from), red(to))
        val g = mix(green(from), green(to))
        val b = mix(blue(from), blue(to))
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 填充上的文字色：白或近黑，取对比度更高的那个。 */
    fun onFill(argb: Int): Int =
        if (contrastRatio(White, argb) >= contrastRatio(NearBlack, argb)) White else NearBlack

    /**
     * 文字 / 图标用的强调色。
     *
     * 主色对背景够 4.5:1 就直接用；不够就往「远离背景」的方向推（深色主题提亮、
     * 浅色主题压暗），二分找到刚好达标的那一档。推到底（纯白 / 纯黑）仍不达标时
     * 返回推到底的颜色——我们的背景不会出现这种情况，但不留未定义行为。
     */
    fun inkFor(base: Int, background: Int, preferLight: Boolean): Int {
        if (contrastRatio(base, background) >= MinTextContrast) return base
        val target = if (preferLight) White else NearBlack
        var low = 0.0
        var high = 1.0
        repeat(18) {
            val mid = (low + high) / 2
            if (contrastRatio(blend(base, target, mid), background) >= MinTextContrast) {
                high = mid
            } else {
                low = mid
            }
        }
        return blend(base, target, high)
    }
}
