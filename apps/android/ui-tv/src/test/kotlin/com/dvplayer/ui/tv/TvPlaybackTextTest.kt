package com.dvplayer.ui.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 黑屏解释层文案单测：按真实片源信息组织，不硬编码片种、不断言没证实的原因。
 *
 * 回归钉：旧文案写死「Dolby Vision P5 4K 碟：这台设备的解码器显示不了画面」——
 * 真盒验证时片源是 HDR10 非 DV（文案与片源不符），且设备软解 4K 实际出画
 * （「解码器显示不了画面」与事实不符）。
 */
class TvPlaybackTextTest {

    private val dvSpec = TvSpec(
        kernel = "mpv",
        resolution = "3840×2160 · 23.976fps",
        dynamicRange = "Dolby Vision",
        note = null,
    )
    private val hdr10Spec = TvSpec(
        kernel = "mpv",
        resolution = "3840×2160 · 23.976fps",
        dynamicRange = null,
        note = null,
    )

    @Test
    fun `非 DV 片源不写 Dolby Vision`() {
        val text = noVideoExplanation(hdr10Spec, "hevc")
        assertFalse("非 DV 片源不得写成 Dolby Vision", text.contains("Dolby Vision"))
        assertTrue("要带真实编码", text.contains("hevc"))
        assertTrue("要带真实分辨率", text.contains("3840×2160"))
    }

    @Test
    fun `DV 片源点明 Dolby Vision`() {
        val text = noVideoExplanation(dvSpec, "hevc")
        assertTrue("DV 片源要说明是 Dolby Vision", text.contains("Dolby Vision"))
        assertTrue(text.contains("hevc"))
    }

    @Test
    fun `不断言解码器显示不了画面`() {
        // 旧文案的归因断言：没证实就不说。noVideo 只表示「视频没出」。
        assertFalse(noVideoExplanation(dvSpec, "hevc").contains("解码器显示不了画面"))
        assertFalse(noVideoExplanation(hdr10Spec, "hevc").contains("解码器显示不了画面"))
        assertFalse(noVideoExplanation(null, null).contains("解码器显示不了画面"))
    }

    @Test
    fun `不硬编码 Dolby Vision P5 碟`() {
        // 旧文案写死「Dolby Vision P5 4K 碟」：任何片源下都不得再出现该硬编码。
        assertFalse(noVideoExplanation(dvSpec, "hevc").contains("Dolby Vision P5"))
        assertFalse(noVideoExplanation(hdr10Spec, "hevc").contains("Dolby Vision P5"))
        assertFalse(noVideoExplanation(null, null).contains("Dolby Vision P5"))
    }

    @Test
    fun `片源信息拿不到时退通用文案`() {
        val text = noVideoExplanation(null, null)
        assertTrue("至少要说明没出画面", text.contains("没有出画面"))
        assertFalse("没有信息时不挂空括号", text.contains("（）"))
    }

    @Test
    fun `空白编码与分辨率不占位`() {
        val text = noVideoExplanation(TvSpec(kernel = "mpv", resolution = "  ", dynamicRange = null, note = null), "  ")
        assertFalse(text.contains("（"))
        assertTrue(text.contains("没有出画面"))
    }
}