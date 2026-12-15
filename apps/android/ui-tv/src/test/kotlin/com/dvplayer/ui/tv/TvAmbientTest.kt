package com.dvplayer.ui.tv

import androidx.compose.ui.graphics.Color
import com.dvplayer.design.ambientPrimaryFromSwatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 氛围取色纯逻辑单测：[ambientPrimaryFromSwatches] 是 :design
 * DvAmbient.kt 的手机 / TV 单一来源实现（前手机/TV 双副本，
 * 取色策略历史上调过多次），这里把四步口径钉死——均值提亮 1.28、发灰借
 * 最饱和点（55/45 混）、绕亮度通道差 ×2、亮度封顶 0.60。算法改了这里会红。
 *
 * 连带钉住 TV 侧三个配套纯函数：[Color.mixedWith]、[tvAmbientWashAlpha]
 * （= 统一 [ambientPrimaryFromSwatches] 所在文件的 ambientWashAlpha 深色档）、
 * [detailScrimEnd]。取样步（:design sampleAmbientColor）依赖 Bitmap，
 * 纯 JVM 测不了，不在本文件范围（取样网格 / 步长由它的 KDoc 与手机侧同
 * 口径约束）。
 */
class TvAmbientTest {

    private fun assertColor(expected: Color, actual: Color?, delta: Float = 1e-4f) {
        assertTrue("期望 $expected 实际 $actual", actual != null)
        assertEquals("red", expected.red, actual!!.red, delta)
        assertEquals("green", expected.green, actual.green, delta)
        assertEquals("blue", expected.blue, actual.blue, delta)
    }

    /** 与实现同款亮度权重：封顶口径要用它验。 */
    private fun luminance(c: Color): Float =
        0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

    // ------------------------------------------------------------ 边界

    @Test
    fun `空取样列表返回 null`() {
        assertNull(ambientPrimaryFromSwatches(emptyList()))
    }

    // ------------------------------------------------------------ 四步口径

    @Test
    fun `中性灰提亮后封顶在亮度 0_60`() {
        // 0.5 灰：×1.28 = 0.64，无饱和可借、无通道差可拉，亮度 0.64 > 0.60
        // 整体缩到 0.60——「过亮的氛围不像光，像一块白」这条规则的钉桩。
        val result = ambientPrimaryFromSwatches(listOf(Color(0.5f, 0.5f, 0.5f)))
        assertColor(Color(0.6f, 0.6f, 0.6f), result)
        assertEquals(0.6f, luminance(result!!), 1e-4f)
    }

    @Test
    fun `纯白压到亮度封顶`() {
        val result = ambientPrimaryFromSwatches(listOf(Color.White))
        assertColor(Color(0.6f, 0.6f, 0.6f), result)
    }

    @Test
    fun `纯红保持纯红`() {
        // 红：提亮封顶 1、借饱和点还是红、×2 把绿蓝压到 0、亮度 0.21 不用封顶。
        val result = ambientPrimaryFromSwatches(listOf(Color.Red))
        assertColor(Color(1f, 0f, 0f), result)
    }

    @Test
    fun `暗灰只提亮不封顶`() {
        // 0.2 灰（8-bit 精确值）：×1.28 = 0.256，亮度远低于 0.60，原样保留。
        val result = ambientPrimaryFromSwatches(listOf(Color(0.2f, 0.2f, 0.2f)))
        assertColor(Color(0.256f, 0.256f, 0.256f), result)
    }

    @Test
    fun `发灰画面借最饱和点拉出主色`() {
        // 灰 + 橙红混合：均值发灰（通道差小），最饱和取样点是橙红（delta 0.8）
        // → 借它按 55/45 混进主色，×2 把蓝压到 0、红顶满。
        // 输入全用 8-bit 精确值（0.2 的倍数）：Color(Float) 构造会把通道量化到
        // 8 位，手算期望要避开量化误差才钉得准。
        val result = ambientPrimaryFromSwatches(
            listOf(Color(0.4f, 0.4f, 0.4f), Color(0.8f, 0.2f, 0f)),
        )
        // 手算：均值 (0.6,0.3,0.2) 提亮 (0.768,0.384,0.256)；借 (0.84,0.21,0)
        // 混 55/45 → (0.8004,0.3057,0.1408)；lum≈0.3990；×2 → (1, 0.2124, 0)。
        assertColor(Color(1f, 0.2124f, 0f), result, delta = 0.01f)
        assertTrue("应显著偏红橙", result!!.red > result.green && result.green > result.blue)
    }

    @Test
    fun `黄色提饱和后亮度仍封顶`() {
        // 黄（低色差画面）：×2 把蓝压到 0、红绿顶满，亮度 0.93 → 缩到 0.60。
        // 这条是「黄 / 白这类低色差画面不提饱和度，氛围会发灰」的修复口径。
        val result = ambientPrimaryFromSwatches(listOf(Color(1f, 0.9f, 0.2f)))
        assertColor(Color(0.6467f, 0.6467f, 0f), result, delta = 2e-3f)
        assertEquals(0f, result!!.blue, 1e-6f)
        assertEquals("亮度封顶 0.60", 0.6f, luminance(result), 1e-3f)
    }

    @Test
    fun `任意亮输入亮度都不超封顶`() {
        // 性质钉：不管输入多亮，输出亮度 ≤ 0.60（封顶规则兜底）。
        val inputs = listOf(
            listOf(Color.White),
            listOf(Color(1f, 0.9f, 0.2f)),
            listOf(Color(0.9f, 0.9f, 0.2f), Color(0.8f, 0.1f, 0.1f)),
            listOf(Color(0.5f, 0.5f, 0.5f)),
        )
        for (swatches in inputs) {
            val result = ambientPrimaryFromSwatches(swatches)!!
            assertTrue("亮度应 ≤ 0.60：$result", luminance(result) <= 0.601f)
        }
    }

    // ------------------------------------------------------------ 配套纯函数

    @Test
    fun `mixedWith 按 t 线性插值`() {
        assertColor(Color(0.5f, 0.5f, 0.5f), Color.Black.mixedWith(Color.White, 0.5f))
        assertColor(Color.Black, Color.Black.mixedWith(Color.White, 0f))
        assertColor(Color.White, Color.Black.mixedWith(Color.White, 1f))
        assertColor(
            Color(0.35f, 0.3f, 0.5f),
            Color(0.2f, 0.4f, 0.6f).mixedWith(Color(0.8f, 0f, 0.2f), 0.25f),
        )
    }

    @Test
    fun `washAlpha 深色三档 0_40 → 0_30 → 0_255`() {
        assertEquals(0.40f, tvAmbientWashAlpha(0f), 1e-6f)
        assertEquals(0.35f, tvAmbientWashAlpha(0.25f), 1e-6f)
        assertEquals(0.30f, tvAmbientWashAlpha(0.5f), 1e-6f)
        assertEquals(0.2775f, tvAmbientWashAlpha(0.75f), 1e-6f)
        assertEquals(0.255f, tvAmbientWashAlpha(1f), 1e-6f)
        // 越界钳制：两端各自钉住。
        assertEquals(0.40f, tvAmbientWashAlpha(-1f), 1e-6f)
        assertEquals(0.255f, tvAmbientWashAlpha(2f), 1e-6f)
    }

    @Test
    fun `详情页压暗终点色无氛围回纯黑`() {
        assertEquals(Color.Black, detailScrimEnd(null))
        assertColor(Color(0.1f, 0.2f, 0.05f), detailScrimEnd(Color(0.4f, 0.8f, 0.2f)))
    }
}