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
import com.dvplayer.design.ambientWashAlpha
import com.dvplayer.design.sampleAmbientColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 详情页整页氛围色的手机侧管道（观感基准 = 桌面 Windows `SeriesPage` +
 * `AmbientTint`，docs/UI-DESIGN.md v3 §8）：从详情图（缺省用海报）提一张
 * 主色，把整页滚动内容的纯白 / 纯黑底换成「页面底色压氛围主色」的纵向
 * wash——颜色跟着影片走。
 *
 * 取色算法（32×32 取样网格、均值提亮、发灰借最饱和点、饱和度 ×2、亮度封顶
 * 0.60，与桌面 `AmbientTint.Sample` 同一套）是手机 / TV 单一来源，住在
 * :design 的 DvAmbient.kt（别在这儿再发散副本）；本文件只留
 * 手机特有管道——按路径的取色缓存、repo / 注入 loader 两条取图路径、
 * 整页 wash brush / 合成色。深浅两档 wash 强度见 [ambientWashAlpha]。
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