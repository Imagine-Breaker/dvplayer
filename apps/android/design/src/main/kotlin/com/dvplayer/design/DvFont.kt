package com.dvplayer.design

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * 拉丁展示字体：Space Grotesk（SIL OFL 1.1，许可随包在 `assets/licenses/`）。
 *
 * 只用在**数字、英文、小标签**上（`12:04 / 46:00`、`1080p`、`25 fps`、
 * `S01E03`、`LOCAL · …`）：几何骨架、表格数字不跳动，冷冽但不呆板。
 * 汉字这个字体没有，会回落到系统字体——所以中文标题不需要另配一套，
 * 混排时也不会出现方框。
 *
 * 打包的是可变字体（wght 300–700），用 [FontVariation] 按字重取实例；
 * 同一份 137KB 文件覆盖四档，不用塞四个静态字重。
 */
object DvFonts {

    @OptIn(ExperimentalTextApi::class)
    private fun latin(weight: FontWeight, axis: Int): Font = Font(
        resId = R.font.space_grotesk,
        weight = weight,
        style = FontStyle.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(axis)),
    )

    val Latin = FontFamily(
        latin(FontWeight.Normal, 400),
        latin(FontWeight.Medium, 500),
        latin(FontWeight.SemiBold, 600),
        latin(FontWeight.Bold, 700),
    )
}
