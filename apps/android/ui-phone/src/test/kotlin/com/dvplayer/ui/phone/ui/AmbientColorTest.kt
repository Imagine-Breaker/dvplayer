package com.dvplayer.ui.phone.ui

import androidx.compose.ui.graphics.Color
import com.dvplayer.design.ambientPrimaryFromSwatches
import com.dvplayer.design.ambientWashAlpha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 详情页整页氛围色的纯计算。
 *
 * 取色策略与桌面 `AmbientTint.Sample` 同一套：均值提亮 1.28、发灰借最饱和
 * 点、饱和度 ×2、亮度封顶 0.60；wash 三档 alpha 与桌面 BuildAmbientWash 对齐。
 * 位图取样（sampleAmbientColor）依赖 android.graphics.Bitmap，留给真机验证；
 * 这里覆盖不依赖框架的算法部分。
 */
class AmbientColorTest {

    private fun gray(v: Float) = Color(v, v, v)

    private fun lum(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

    // —— ambientPrimaryFromSwatches ——

    /** 纯灰：均值 0.5 提亮 1.28 = 0.64，超亮度封顶 → 压回 0.6 的中性灰。 */
    @Test
    fun grayIsBrightenedToCap() {
        val c = ambientPrimaryFromSwatches(List(64) { gray(0.5f) })
        assertTrue(c != null)
        assertEquals(0.60f, c!!.red, 0.01f)
        assertEquals(c.red, c.green, 0.001f)
        assertEquals(c.red, c.blue, 0.001f)
    }

    /** 纯白：全程提亮封顶后仍是最亮的一档灰（0.6），不会真的白成底色带。 */
    @Test
    fun whiteIsCappedAtLuminanceLimit() {
        val c = ambientPrimaryFromSwatches(List(64) { gray(1f) })
        assertTrue(c != null)
        assertTrue(lum(c!!) <= 0.601f)
        assertEquals(c.red, c.green, 0.001f)
        assertEquals(c.green, c.blue, 0.001f)
    }

    /** 近黑图：提亮后仍是暗灰，氛围压暗底不刺眼。 */
    @Test
    fun nearBlackStaysDark() {
        val c = ambientPrimaryFromSwatches(List(64) { gray(0.05f) })
        assertTrue(c != null)
        assertEquals(0.064f, c!!.red, 0.01f)
        assertEquals(c.red, c.green, 0.001f)
    }

    /** 发灰画面里有一块高饱和红：借最饱和取样点，出来的是红光不是灰。 */
    @Test
    fun grayWithSaturatedAccentBorrowsIt() {
        val swatches = List(63) { gray(0.5f) } + Color(0.9f, 0.1f, 0.1f)
        val c = ambientPrimaryFromSwatches(swatches)
        assertTrue(c != null)
        // 不借饱和点的话结果是灰（r≈g≈b）；借了以后红通道显著领先。
        assertTrue(c!!.red > 0.9f)
        assertTrue(c.red - c.green > 0.5f)
        assertTrue(c.red - c.blue > 0.5f)
        assertEquals(c.green, c.blue, 0.001f)
    }

    /** 暖棕画面：饱和度 ×2 把通道差拉大（0.4 → ~0.9），蓝通道被压到 0。 */
    @Test
    fun saturationIsAmplified() {
        val warm = Color(0.6f, 0.4f, 0.2f)
        val c = ambientPrimaryFromSwatches(List(64) { warm })
        assertTrue(c != null)
        assertTrue(c!!.red > c.green)
        assertTrue(c.green > c.blue)
        assertTrue(c.red - c.blue > 0.6f) // 输入通道差 0.4，输出被拉大
        assertTrue(c.blue < 0.02f)
        assertTrue(lum(c) <= 0.601f)
    }

    /** 亮黄画面：饱和度拉满后亮度超封顶，等比压回 0.60。 */
    @Test
    fun brightSaturatedIsCapped() {
        val c = ambientPrimaryFromSwatches(List(64) { Color(1f, 0.9f, 0.2f) })
        assertTrue(c != null)
        assertTrue(lum(c!!) <= 0.601f)
        assertTrue(c.red > c.blue)
    }

    /** 空取样：没图可取，回 null（调用方回纯色底）。 */
    @Test
    fun emptySwatchesReturnNull() {
        assertTrue(ambientPrimaryFromSwatches(emptyList()) == null)
    }

    // —— ambientWashAlpha / ambientWashColor ——

    /** 深色 wash：40% → 30% → 25.5%，单调不升、两端与桌面 BuildAmbientWash 对齐。 */
    @Test
    fun darkWashAlphaCurve() {
        assertEquals(0.40f, ambientWashAlpha(isDark = true, t = 0f), 0.001f)
        assertEquals(0.35f, ambientWashAlpha(isDark = true, t = 0.25f), 0.001f)
        assertEquals(0.30f, ambientWashAlpha(isDark = true, t = 0.5f), 0.001f)
        assertEquals(0.255f, ambientWashAlpha(isDark = true, t = 1f), 0.001f)
        var prev = 1f
        var t = 0f
        while (t <= 1.0001f) {
            val a = ambientWashAlpha(isDark = true, t = t)
            assertTrue(a <= prev + 0.0001f)
            prev = a
            t += 0.1f
        }
    }

    /** 浅色 wash：30% → 22% → 18.7%。底部保留一档氛围（滚到底不露纯页面底色）。 */
    @Test
    fun lightWashAlphaKeepsTintAtBottom() {
        assertEquals(0.30f, ambientWashAlpha(isDark = false, t = 0f), 0.001f)
        assertEquals(0.22f, ambientWashAlpha(isDark = false, t = 0.5f), 0.001f)
        assertEquals(0.187f, ambientWashAlpha(isDark = false, t = 1f), 0.001f)
        assertTrue(ambientWashAlpha(isDark = false, t = 1f) > 0.05f)
    }

    /** wash 合成色 = 页面底色与氛围主色按 wash alpha 插值。 */
    @Test
    fun washColorIsLerpWithWashAlpha() {
        val bg = Color(1f, 1f, 1f)
        val amb = Color(0f, 0f, 0f)
        val c = ambientWashColor(bg, amb, isDark = true, t = 0f)
        // lerp(白, 黑, 0.40) = 0.6 灰。
        assertEquals(0.6f, c.red, 0.001f)
        assertEquals(0.6f, c.green, 0.001f)
        assertEquals(0.6f, c.blue, 0.001f)
    }

    /** t 越界按端点夹住，不抛异常。 */
    @Test
    fun washAlphaClampsOutOfRange() {
        assertEquals(ambientWashAlpha(true, 0f), ambientWashAlpha(true, -1f), 0.0001f)
        assertEquals(ambientWashAlpha(false, 1f), ambientWashAlpha(false, 2f), 0.0001f)
    }
}