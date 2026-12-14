package com.dvplayer.ui.tv

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import com.dvplayer.data.DvRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * TV 端氛围取色：口径与手机 ui/AmbientColor.kt 完全
 * 一致（其本身与桌面 `AmbientTint.Sample` 同一策略，docs/UI-DESIGN.md §8.1）——
 * 32×32 取样网格、均值提亮、发灰借最饱和点、饱和度 ×2、亮度封顶 0.60，
 * 只混图里自己的颜色、不引入新色相。
 *
 * 为什么是 TV 本地一份：氛围机制现居 ui-phone（internal），TV 壳按
 * ADR-0013 不依赖手机模块；把它搬进 :design 属于跨端共享机制重构（要动
 * 手机侧引用），超出本任务「手机端不动」的边界，故先做同算法的 TV 副本。
 * 后续若要统一进 :design，由架构任务收编，别在这儿再发散第三套。
 */

/** 氛围色缓存：按图片路径存（一张图一个 Color），换条目不重算。与手机 ambientCache 同键同口径。 */
private val tvAmbientCache = object : LruCache<String, Color>(256) {}

/**
 * 氛围主色：[path] 是展示图（剧照缺省海报）。按 64px 宽取小图取样
 * （32×32 网格足够），解码与取样都在后台线程；结果按路径缓存。
 *
 * 没图 / 图无效返回 null——调用方回纯色底，不强加氛围色（无图兜底）。
 */
@Composable
internal fun rememberAmbientTint(repo: DvRepository, path: String?): Color? {
    var color by remember(path) { mutableStateOf<Color?>(null) }
    LaunchedEffect(repo, path) {
        color = null
        val key = path?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        tvAmbientCache.get(key)?.let {
            color = it
            return@LaunchedEffect
        }
        val raw = repo.bitmap(key, 64) ?: return@LaunchedEffect
        val sampled = withContext(Dispatchers.Default) { sampleAmbientTint(raw) }
        if (sampled != null) tvAmbientCache.put(key, sampled)
        color = sampled
    }
    return color
}

/** 从位图提氛围主色：32×32 重绘后每 4 像素取一个取样点（共 64 个）。位图太小（< 2px）返回 null。 */
internal fun sampleAmbientTint(src: Bitmap): Color? {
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
 * 氛围主色的纯计算（与手机 ambientPrimaryFromSwatches / 桌面 AmbientTint.Sample 同策略）：
 *
 * 1. 取样均值提亮 1.28 倍（封顶 1）作主色；
 * 2. 发灰（通道差小，低于均值差的 0.35 倍）时借最饱和的取样点（×1.05），
 *    按 55/45 混进主色——灰图的底色才不至于是一片中性灰；
 * 3. 绕亮度把通道差 ×2（拉开口径：黄 / 白这类低色差画面不提饱和度，氛围会发灰）；
 * 4. 亮度封顶 0.60——过亮的氛围不像光，像一块白。
 *
 * 全程只对图里已有的颜色做插值 / 缩放，不引入新色相。
 */
internal fun ambientPrimaryFromSwatches(swatches: List<Color>): Color? {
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
 * 首页下部 wash 的色料：页面底色压氛围主色（RGB 线性插值）。手机首页是
 * 视口锚定的 wash 层（顶 = wash(0.5) 合成色、向视口底加深），TV 同口径在
 * TvHome 里组 brush；无图回退时 tint = 页面底色，wash 恒等于底色。
 */
internal fun Color.mixedWith(color: Color, t: Float): Color = Color(
    red + (color.red - red) * t,
    green + (color.green - green) * t,
    blue + (color.blue - blue) * t,
)

/**
 * 手机 ambientWashAlpha 深色档同口径（TV 仅深色）：t=0→0.40、0.5→0.30、
 * 1→0.255。 wash 是「底色压氛围主色」的轻 tint，不是高饱和混色——
 * 0.5/0.7/1.0 的强混会让行区看上去像纯色块，
 * 深色档 0.25–0.40 才有手机那种氛围玻璃感。
 */
internal fun tvAmbientWashAlpha(t: Float): Float {
    val tt = t.coerceIn(0f, 1f)
    return if (tt <= 0.5f) {
        0.40f + (0.30f - 0.40f) * (tt / 0.5f)
    } else {
        0.30f + (0.30f * 0.85f - 0.30f) * ((tt - 0.5f) / 0.5f)
    }
}

/** 详情页底部压暗的终点色：氛围主色压暗到近黑（暗部带上影片主色）；无氛围色时回纯黑。 */
internal fun detailScrimEnd(ambient: Color?): Color =
    if (ambient == null) Color.Black
    else Color(ambient.red * 0.25f, ambient.green * 0.25f, ambient.blue * 0.25f)
