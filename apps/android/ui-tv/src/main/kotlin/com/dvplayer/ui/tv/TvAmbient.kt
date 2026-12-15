package com.dvplayer.ui.tv

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import com.dvplayer.data.DvRepository
import com.dvplayer.design.ambientWashAlpha
import com.dvplayer.design.sampleAmbientColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * TV 端氛围取色的 TV 特有部分：TV 壳按 ADR-0013 不依赖手机模块，取色算法
 * （32×32 取样网格、均值提亮、发灰借最饱和点、饱和度 ×2、亮度封顶 0.60，
 * 与桌面 `AmbientTint.Sample` 同一策略，docs/UI-DESIGN.md §8.1）是手机 / TV
 * 单一来源，住在 :design 的 DvAmbient.kt（别在这儿再发散
 * 副本）；本文件只留 TV 特有管道——TV 的取色 composable / 缓存、仅深色的
 * wash 档位、详情页压暗终点色。只混图里自己的颜色、不引入新色相。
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
        val sampled = withContext(Dispatchers.Default) { sampleAmbientColor(raw) }
        if (sampled != null) tvAmbientCache.put(key, sampled)
        color = sampled
    }
    return color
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
 * TV wash 档位 = 手机 [ambientWashAlpha]（:design 单一来源）的深色档特例
 * （TV 仅深色）：t=0→0.40、0.5→0.30、1→0.255，越界钳制同口径。
 * wash 是「底色压氛围主色」的轻 tint，不是高饱和混色——
 * 0.5/0.7/1.0 的强混会让行区看上去像纯色块，
 * 深色档 0.25–0.40 才有手机那种氛围玻璃感。
 */
internal fun tvAmbientWashAlpha(t: Float): Float = ambientWashAlpha(isDark = true, t)

/** 详情页底部压暗的终点色：氛围主色压暗到近黑（暗部带上影片主色）；无氛围色时回纯黑。 */
internal fun detailScrimEnd(ambient: Color?): Color =
    if (ambient == null) Color.Black
    else Color(ambient.red * 0.25f, ambient.green * 0.25f, ambient.blue * 0.25f)
