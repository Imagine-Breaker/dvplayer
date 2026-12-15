package com.dvplayer.design

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * 整页氛围色取色算法（手机 / TV 单一来源）：观感基准 =
 * 桌面 Windows `SeriesPage` + `AmbientTint`（docs/UI-DESIGN.md v3 §8）。
 * 从展示图（详情图 / 剧照 / 海报）提一张主色，把整页滚动内容的纯白 / 纯黑底
 * 换成「页面底色压氛围主色」的 wash——颜色跟着影片走。
 *
 * 取色策略与桌面 `AmbientTint.Sample` 同一套（32×32 取样网格、均值提亮、
 * 发灰借最饱和点、饱和度 ×2、亮度封顶 0.60），只混图里自己的颜色，
 * 不引入新色相。
 *
 * 为什么住 :design：氛围机制此前手机（ui-phone ui/AmbientColor.kt）与 TV
 * （ui-tv TvAmbient.kt）各一份同算法副本，改一处漏一处（取色策略历史上调过
 * 多次，审计 B1）。收编到这里后两端都只调本文件：手机侧 wash / brush /
 * 缓存管道留在 ui-phone，TV 侧 composable / wash 档位留在 ui-tv，算法只有
 * 这一份。逐值搬移、行为零变化；wash 深浅两档强度见 [ambientWashAlpha]。
 */

/**
 * 从位图提氛围主色：32×32 重绘后每 4 像素取一个取样点（共 64 个），
 * 网格与桌面 `AmbientTint.Sample` 一致。位图太小（< 2px）返回 null。
 */
fun sampleAmbientColor(src: Bitmap): Color? {
    if (src.width < 2 || src.height < 2) return null
    val small = Bitmap.createScaledBitmap(src, 32, 32, true)
    val px = IntArray(32 * 32)
    small.getPixels(px, 0, 32, 0, 0, 32, 32)
    if (small !== src) small.recycle()
    val swatches = ArrayList<Color>(64)
    var y = 0
    while (y < 32) {
        var x = 0
        while (x < 32) {
            val c = px[y * 32 + x]
            swatches += Color(
                red = ((c shr 16) and 0xFF) / 255f,
                green = ((c shr 8) and 0xFF) / 255f,
                blue = (c and 0xFF) / 255f,
            )
            x += 4
        }
        y += 4
    }
    return ambientPrimaryFromSwatches(swatches)
}

/**
 * 氛围主色的纯计算（桌面 `AmbientTint.Sample` 同策略，拆成纯函数便于单测）：
 *
 * 1. 取样均值提亮 1.28 倍（封顶 1）作主色；
 * 2. 发灰（通道差小，低于均值差的 0.35 倍）时借最饱和的取样点（×1.05），
 *    按 55/45 混进主色——灰图的底色才不至于是一片中性灰；
 * 3. 绕亮度把通道差 ×2（拉开口径：黄 / 白这类低色差画面不提饱和度，
 *    氛围会发灰成「底色带」，桌面端三轮用户反馈定下的口径）；
 * 4. 亮度封顶 0.60——过亮的氛围不像光，像一块白。
 *
 * 全程只对图里已有的颜色做插值 / 缩放，不引入新色相。
 */
fun ambientPrimaryFromSwatches(swatches: List<Color>): Color? {
    if (swatches.isEmpty()) return null
    var sr = 0f
    var sg = 0f
    var sb = 0f
    for (s in swatches) {
        sr += s.red
        sg += s.green
        sb += s.blue
    }
    val n = swatches.size.toFloat()
    val mr = sr / n
    val mg = sg / n
    val mb = sb / n

    var pr = min(mr * 1.28f, 1f)
    var pg = min(mg * 1.28f, 1f)
    var pb = min(mb * 1.28f, 1f)

    val meanDelta = (max(mr, max(mg, mb)) - min(mr, min(mg, mb))) * 0.35f
    var bestDelta = meanDelta
    var ar = pr
    var ag = pg
    var ab = pb
    for (s in swatches) {
        val delta = max(s.red, max(s.green, s.blue)) - min(s.red, min(s.green, s.blue))
        if (delta > bestDelta) {
            bestDelta = delta
            ar = min(s.red * 1.05f, 1f)
            ag = min(s.green * 1.05f, 1f)
            ab = min(s.blue * 1.05f, 1f)
        }
    }
    if (bestDelta > 0.10f) {
        pr = pr * 0.55f + ar * 0.45f
        pg = pg * 0.55f + ag * 0.45f
        pb = pb * 0.55f + ab * 0.45f
    }

    var lum = 0.2126f * pr + 0.7152f * pg + 0.0722f * pb
    pr = (lum + (pr - lum) * 2f).coerceIn(0f, 1f)
    pg = (lum + (pg - lum) * 2f).coerceIn(0f, 1f)
    pb = (lum + (pb - lum) * 2f).coerceIn(0f, 1f)
    lum = 0.2126f * pr + 0.7152f * pg + 0.0722f * pb
    if (lum > 0.60f) {
        val k = 0.60f / lum
        pr *= k
        pg *= k
        pb *= k
    }
    return Color(pr, pg, pb)
}

/**
 * 整页氛围 wash 的 alpha，随内容位置 [t]（0 = 滚动内容顶部，1 = 底部）变化。
 * 三档与桌面 `SeriesPage.BuildAmbientWash` 对齐：深色 40% → 30% → 25.5%，
 * 浅色 30% → 22% → 18.7%。
 *
 * 桌面浅色在底部渐隐到透明（它下面还垫一层中性玻璃）；Android 没有那层，
 * 验收要求「滚到底也无纯白 / 纯黑」，所以浅色底部同样保留一档氛围——否则
 * 滚到底露出的还是纯页面底色。TV 端仅深色档（见 ui-tv tvAmbientWashAlpha，
 * 即本函数的 isDark = true 特例）。
 */
fun ambientWashAlpha(isDark: Boolean, t: Float): Float {
    val high = if (isDark) 0.40f else 0.30f
    val low = if (isDark) 0.30f else 0.22f
    val tt = t.coerceIn(0f, 1f)
    return if (tt <= 0.5f) {
        high + (low - high) * (tt / 0.5f)
    } else {
        low + (low * 0.85f - low) * ((tt - 0.5f) / 0.5f)
    }
}
