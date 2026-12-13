package com.dvplayer.ui.phone.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.dvplayer.data.DvRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * 详情页整页氛围色（观感基准 = 桌面 Windows `SeriesPage` +
 * `AmbientTint`，docs/UI-DESIGN.md v3 §8）：从详情图（缺省用海报）提一张
 * 主色，把整页滚动内容的纯白 / 纯黑底换成「页面底色压氛围主色」的纵向
 * wash——颜色跟着影片走。
 *
 * 取色策略与桌面 `AmbientTint.Sample` 同一套（32×32 取样网格、均值提亮、
 * 发灰借最饱和点、饱和度 ×2、亮度封顶 0.60），只混图里自己的颜色，
 * 不引入新色相。深浅两档 wash 强度见 [ambientWashAlpha]。
 */

/** 氛围色缓存：按图片路径存（一张图一个 Color，开销可忽略），换条目不重算。
 * internal：手机 [PosterFieldBackdrop] 单管道（取图一次两用）也读写这层缓存，
 * 与平板 [rememberAmbientColor] 同键同口径。 */
internal val ambientCache = object : LruCache<String, Color>(256) {}

/**
 * 取图回调：(缓存键, 目标解码宽) → 位图。默认走 core repo（媒体库条目）；
 * 发现页外部资料页的图在 TMDB / 豆瓣（DiscoverApi 带代理取数），注入自己的
 * loader 即可复用同一套取色 / wash / 预合成链路（背景机制共用，
 * 别复制一份漂移）。
 */
internal typealias BitmapLoader = suspend (key: String, widthPx: Int) -> Bitmap?

/**
 * 详情页氛围色：[path] 是详情图（backdrop 缺省海报）。按 64px 宽取小图
 * 取样（32×32 网格足够），解码与取样都在后台线程；结果按路径缓存。
 *
 * 没图 / 图无效返回 null——调用方回纯色底，不强加氛围色（无图兜底）。
 */
@Composable
fun rememberAmbientColor(
    repo: DvRepository,
    path: String?,
    /** 非 null 时用注入的取图回调（发现页 TMDB / 豆瓣图），否则走 core repo。 */
    loader: BitmapLoader? = null,
): Color? {
    var color by remember(path) { mutableStateOf<Color?>(null) }
    // loader 是调用方每次组合新建的 lambda，不能进 LaunchedEffect 的键
    // （否则每次重组都重启取色）；用 rememberUpdatedState 拿最新实例。
    val loaderState = rememberUpdatedState(loader)
    LaunchedEffect(repo, path) {
        color = null
        val key = path?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        ambientCache.get(key)?.let {
            color = it
            return@LaunchedEffect
        }
        val raw = loaderState.value?.let { it(key, 64) } ?: repo.bitmap(key, 64)
        raw ?: return@LaunchedEffect
        val sampled = withContext(Dispatchers.Default) { sampleAmbientColor(raw) }
        if (sampled != null) ambientCache.put(key, sampled)
        color = sampled
    }
    return color
}

/**
 * 从位图提氛围主色：32×32 重绘后每 4 像素取一个取样点（共 64 个），
 * 网格与桌面 `AmbientTint.Sample` 一致。位图太小（< 2px）返回 null。
 */
internal fun sampleAmbientColor(src: Bitmap): Color? {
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
 * 整页氛围 wash 的 alpha，随内容位置 [t]（0 = 滚动内容顶部，1 = 底部）变化。
 * 三档与桌面 `SeriesPage.BuildAmbientWash` 对齐：深色 40% → 30% → 25.5%，
 * 浅色 30% → 22% → 18.7%。
 *
 * 桌面浅色在底部渐隐到透明（它下面还垫一层中性玻璃 [AmbientGlassBrush]）；
 * Android 没有那层，验收要求「滚到底也无纯白 / 纯黑」，所以浅色底部同样
 * 保留一档氛围——否则滚到底露出的还是纯页面底色。
 */
internal fun ambientWashAlpha(isDark: Boolean, t: Float): Float {
    val high = if (isDark) 0.40f else 0.30f
    val low = if (isDark) 0.30f else 0.22f
    val tt = t.coerceIn(0f, 1f)
    return if (tt <= 0.5f) {
        high + (low - high) * (tt / 0.5f)
    } else {
        low + (low * 0.85f - low) * ((tt - 0.5f) / 0.5f)
    }
}

/**
 * 整页氛围 wash：氛围主色压页面底色，纵向渐变铺满整个滚动内容
 * （滚动到底也是氛围色，不是纯白 / 纯黑）。画在详情页滚动内容的底色上。
 */
fun ambientWashBrush(ambient: Color, isDark: Boolean): Brush = Brush.verticalGradient(
    0f to ambient.copy(alpha = ambientWashAlpha(isDark, 0f)),
    0.5f to ambient.copy(alpha = ambientWashAlpha(isDark, 0.5f)),
    1f to ambient.copy(alpha = ambientWashAlpha(isDark, 1f)),
)

/** 位置 [t] 处 wash 的合成色：页面底色与氛围主色按 wash alpha 插值。 */
internal fun ambientWashColor(
    background: Color,
    ambient: Color,
    isDark: Boolean,
    t: Float,
): Color = lerpColor(background, ambient, ambientWashAlpha(isDark, t))