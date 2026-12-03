package com.dvplayer.ui.phone.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dvplayer.design.DvTheme
import com.dvplayer.design.LocalDvWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 首页 hero 处理结果的缓存（按字节计 12 MB）：progressiveFadeCover 要逐行
 * 模糊混合，一张 720×637 的图要几十到两百多毫秒。LazyColumn 把滚出屏幕的
 * hero 释放后，滚回来会重新组合，没有这层缓存就会再算一遍——上下滑动时
 * 正好卡在这里。8 张候选 × ~1.8 MB 也放得下几张。
 */
private val fadeImages = object : android.util.LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

/**
 * 详情 / 首页的大图背景，照 macOS 的 `DetailPage.backdrop` 做：
 *
 * **一张图**，上半清晰、往下逐渐变模糊。清晰和模糊直接在位图里按行混合，
 * 画到屏幕上就是一张普通图片 —— 不再依赖运行时的 `BlendMode.DstIn` 离屏层
 * （API 28 那台机器上那层根本不显示，糊图和清晰图会叠成一张清晰图）。
 *
 * 上面再压一层黑渐变：顶部给返回按钮垫底，中段给白字垫底；最底下淡到页面底色。
 */
@Composable
fun HeroBackdrop(
    path: String?,
    modifier: Modifier = Modifier,
    /** 底边从哪一个高度开始淡向页面底色（0..1）。图越矮，越要早一点淡，不然会切出一条亮边。 */
    bottomFadeStart: Float = 0.68f,
    /** 从哪一个高度开始发虚（0..1）。首页 hero 想多露一点清楚的图，就把它往下调。 */
    blurStart: Float = 0.26f,
    /** 到哪一个高度完全糊掉（0..1）。 */
    blurEnd: Float = 0.68f,
    /**
     * 竖屏比横图窄很多，aspect-fill 会把画面两边裁掉一大块。
     * 打开后按宽度**完整**铺出整张图，图片下方用同一张图的模糊版接住，
     * 最后一段交叉淡化（详情页用）。
     */
    fitWhole: Boolean = false,
    /**
     * 按「距容器顶部多少 dp」指定模糊起点 / 终点，优先于上面的比例参数。
     *
     * 详情页这种内容高度会变的页面用比例不可靠：`fitWhole` 的清晰层高度是
     * 由图片宽高比决定的，容器一变高，按图片高度算出来的比例就飘了
     * （平板上一整屏都不糊）。改成量容器位置，位置就跟着版式走。
     */
    blurStartDp: Dp = Dp.Unspecified,
    blurEndDp: Dp = Dp.Unspecified,
    /**
     * 「从哪儿开始淡到页面底色」：按距容器顶部多少 dp，两个主题共用。
     *
     * 详情页这种内容高度会变的页面，整页比例不可靠：图的下沿、选集的位置
     * 都由版式决定，不跟内容高度走。给了这两个值就不再看 [bottomFadeStart]。
     */
    fadeStartDp: Dp = Dp.Unspecified,
    fadeEndDp: Dp = Dp.Unspecified,
    /**
     * 图只占它「按宽度铺满」的那个高度，原图保持清晰（不模糊、不拉伸），
     * 只在图的下沿一段渐变里淡到页面底色，下面直接是页面底色。
     *
     * 参照 fnOS / iOS 的详情页：横图在竖屏里本来就只有半屏高，
     * 与其把下面的空白拿去「延伸画面」（会变成第二张图或一块色），
     * 不如让图干净地结束，正文排在底色上。
     */
    imageOnly: Boolean = false,
    /** [imageOnly] 模式下图的实际高度，正文靠它决定从哪里开始。 */
    onImageHeight: (Dp) -> Unit = {},
    /**
     * [imageOnly] 模式下，图的下面再接一条**糊到看不出细节的延续**（高度见
     * [GlassTail]）。详情页的信息板是一层半透明渐变压在这条带上，于是颜色从
     * 图里一路流到页面底色，看起来是玻璃，不是一刀切。
     */
    glassTail: Boolean = false,
    /**
     * 用详情页同一套「上清下糊 → 渐隐到页面底色」的逻辑铺满容器（首页 hero 用）。
     *
     * 和 [imageOnly] 的区别是：这里按容器**填满**裁切（cover），因为首页 hero 是
     * 一块固定高度的大图；而不是像详情页那样按图片自身比例铺、正文排在下面。
     *
     * 上半段保持清晰，下半段（从 [progressiveFadeStart] 起）同时做「模糊渐强 +
     * 透明渐强」，到容器底边完全融进页面底色。所以标题压在柔软的画面上、和下面
     * 的列表自然连成一片，不会像「逐行压暗」那样发灰发白。
     */
    progressiveFade: Boolean = false,
    /** [progressiveFade] 模式下，从容器高度的哪个比例开始过渡（0..1，越小过渡越长）。 */
    progressiveFadeStart: Float = 0.5f,
) {
    if (imageOnly) {
        ImageOnlyBackdrop(path, modifier, onImageHeight, glassTail)
        return
    }
    if (progressiveFade) {
        ProgressiveFadeBackdrop(path, modifier, progressiveFadeStart)
        return
    }

    val repo = LocalRepo.current
    val p = DvTheme.palette
    // 换图时不先清空：轮播切到下一张、新图还没解码好时，继续画上一张，
    // 避免中间闪一帧纯底色（那也是一处「突然变了」）。图加载失败就停在上一张。
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    // 图按宽度铺满后的下沿（相对容器高度），用来定位面板和文字。
    var imageBottomRatio by remember(path) { mutableStateOf(0f) }
    // 图的逐行平均色（16 行）。底边过渡的每一档都用「图上同一行的颜色」当
    // 目标色：不是把图淡到一个中间色（那必然经过一段灰），而是让图在自己原
    // 来的颜色上越压越暗。颜色逐行对得上，就看不出过渡从哪一行开始。
    var profile by remember { mutableStateOf<List<Color>>(emptyList()) }

    BoxWithConstraints(modifier.background(p.surfaceAlt)) {
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight
        val density = LocalDensity.current

        // 统一换算成「相对容器高度」的比例：清晰层和模糊层都按同一个坐标混合。
        val startRatio = if (blurStartDp != Dp.Unspecified && heightPx > 0) {
            with(density) { blurStartDp.toPx() } / heightPx
        } else {
            blurStart
        }.coerceIn(0f, 0.98f)
        val endRatio = if (blurEndDp != Dp.Unspecified && heightPx > 0) {
            with(density) { blurEndDp.toPx() } / heightPx
        } else {
            blurEnd
        }.coerceIn(startRatio + 0.01f, 1f)

        LaunchedEffect(path, widthPx, heightPx, startRatio, endRatio, fitWhole) {
            // makeBackdrop 内部最多按 720 px 宽出图，解码到 720 就够。
            val raw = path?.let { repo.bitmap(it, widthPx.coerceAtMost(720)) }
                ?: return@LaunchedEffect
            if (widthPx <= 0 || heightPx <= 0) return@LaunchedEffect
            val fitPx = widthPx.toFloat() * raw.height / raw.width
            imageBottomRatio = (fitPx / heightPx).coerceIn(0.05f, 1f)
            val built = withContext(Dispatchers.Default) {
                makeBackdrop(raw, widthPx, heightPx, startRatio, endRatio, fitWhole)
            }
            image = built.bitmap
            profile = built.profile
        }

        // 图的实际高度（dp）回调给正文，决定文字从哪里开始。
        LaunchedEffect(imageBottomRatio, heightPx) {
            if (imageBottomRatio > 0.05f && heightPx > 0) {
                onImageHeight(with(density) { (heightPx * imageBottomRatio).toDp() })
            }
        }

        image?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                // 位图已经按容器比例裁好，直接拉伸填满，不能再 Crop 一次（会把渐变位置弄错）。
                contentScale = ContentScale.FillBounds,
            )
        }

        // 压暗：顶部给返回按钮，中段给白字，底部继续加深。
        // 浅色主题也一样——剧照本身要保持原样（用户要的是「图别被遮」），
        // 变浅只发生在图的下方，靠下面那层「底边淡到页面底色」完成。
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(imageBottomRatio.coerceAtLeast(0.08f))
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.30f),
                        0.22f to Color.Black.copy(alpha = 0.10f),
                        0.60f to Color.Black.copy(alpha = 0.12f),
                        1f to Color.Black.copy(alpha = 0.16f),
                    ),
                ),
        )

        // 底边：用图自己的逐行颜色把它一段段压暗，最后落到页面底色。
        //
        // 关键在「目标色 = 图上同一行的颜色」。如果目标是一个固定的中间色
        // （平均色、灰、背景色），亮图和目标色之间必然经过一段既不亮也不黑
        // 的灰色，那就是肉眼看到的「突然变了」。逐行取色时，每一行只是比它
        // 自己暗一点，色相一路不断，直到最后几行才换成页面底色。
        //
        // 剧照要留着，只在「白字内容结束之后」开始压暗，再往下的选集 /
        // 媒体信息就是页面底色（浅色主题白、深色主题黑）。按 dp 定位，两个主题
        // 用同一套位置，换主题时过渡带不会上下跳。
        val byDp = fadeStartDp != Dp.Unspecified && fadeEndDp != Dp.Unspecified
        val fadeStartRatio = if (byDp) {
            with(density) { fadeStartDp.toPx() } / heightPx
        } else {
            bottomFadeStart
        }.coerceIn(0f, 0.96f)
        val fadeEndRatio = if (byDp) {
            with(density) { fadeEndDp.toPx() } / heightPx
        } else {
            (fadeStartRatio + (1f - fadeStartRatio) * 0.94f)
        }.coerceIn(fadeStartRatio + 0.02f, 1f)
        // 前 62% 的过渡段是「图 → 压暗的图」，剩下的是「压暗的图 → 页面底色」。
        val glowEnd = fadeStartRatio + (fadeEndRatio - fadeStartRatio) * 0.62f

        val prof = profile
        if (prof.isNotEmpty()) {
            // 换色目标：深色往黑压，浅色往白提。再随过渡进度加深，避免在
            // 过渡起点就整块变暗（那样也会跳一下）。
            fun darken(c: Color, t: Float): Color {
                val k = if (p.isDark) 0.24f + 0.42f * t else 0.22f + 0.46f * t
                return lerpColor(c, if (p.isDark) Color.Black else Color.White, k)
            }
            val steps = 16
            val stops = ArrayList<Pair<Float, Color>>(steps * 2 + 4)
            stops += 0f to Color.Transparent
            stops += fadeStartRatio to Color.Transparent
            for (i in 1..steps) {
                val t = i / steps.toFloat()
                val y = fadeStartRatio + (glowEnd - fadeStartRatio) * t
                val ease = t * t * (3f - 2f * t)
                stops += y to darken(profileAt(prof, y), t).copy(alpha = ease)
            }
            // 第二段：颜色本身从「最后一行压暗后的图色」插值到页面底色，
            // alpha 始终是 1，所以没有第二道 alpha 台阶。
            val tail = darken(profileAt(prof, glowEnd), 1f)
            for (i in 1..steps) {
                val t = i / steps.toFloat()
                val y = glowEnd + (fadeEndRatio - glowEnd) * t
                val ease = t * t * (3f - 2f * t)
                stops += y to lerpColor(tail, p.background, ease)
            }
            if (fadeEndRatio < 0.999f) stops += 1f to p.background
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(*stops.toTypedArray())),
            )
        }
    }
}

/**
 * 手机详情页图高上限（占屏高的比例）。
 *
 * 横图按宽度铺满是 30% 上下，竖版剧照会到整屏；统一压到 30%，一屏里图、
 * 标题、播放键、收藏都能露出来。
 */
private const val ImageMaxFraction = 0.30f

/**
 * 图下方「渐隐到页面底色」的高度（dp）。
 *
 * 参考 Netflix / Apple TV / Disney+ 的详情页，以及 miuix 的 `ProgressiveBlur`：
 * 主流做法就是让**图片自己**在底部一段里 alpha 渐隐到页面底色，图片下方
 * 直接是背景。不复制图片、不模糊、不插「颜色延续带」。
 *
 * 之前试过的「模糊尾带」「底边取色渐变」都有同一个毛病：图片底边往往是
 * 暗的（奥德赛是暗红、隧道是近黑），而页面底色是浅的，于是中间必然有一
 * 大段「深色带」，把标题压得看不清，还会显得像多了一块东西。
 *
 * 直接渐隐就没有这个问题：图片在哪结束、背景在哪开始，是一条连续的
 * 透明度过渡，没有任何第二种颜色参与。
 *
 * 高度要克制：横图（16:9）按宽度铺满只有 ~810px 高，渐隐带一旦超过一半，
 * 图片大部分都在往白色化，看起来就是「图很快就白了」。控制在 1/3 左右，
 * 图的内容留得住，底部过渡也够柔。
 */
/**
 * 图下方「渐变模糊 → 页面底色」这一段的占比。
 *
 * 参考 miuix 的 `ProgressiveBlur`（`startFraction` / `endFraction`）与
 * Netflix / Disney+ 的详情页：**图片本身不裁剪、不拼接**，而是让它自己在
 * 下半段里「越来越模糊、越来越透明」，文字直接压在这段上。
 *
 * 之前的做法错在两点：
 * 1. 图渐隐到白色后还留了一段 30dp 空白，然后才出现标题 → 视觉断开；
 * 2. 渐隐带太短（96dp）→ 图很快就白了。
 *
 * 现在：图保持完整高度，下 62% 同时做「模糊渐强 + 透明渐强」，标题紧贴
 * 图片底边（无空白），所以颜色和内容一路连着走，没有断层。
 */
private const val HeroFadeFraction = 0.62f

/**
 * 生成「上清下糊 + 逐渐透明」的详情页 hero 图（一张位图）。
 *
 * 对应 miuix `ProgressiveBlur` 的思路（`startFraction` / `endFraction` /
 * `curve`），只是这里在 CPU 上一次算好，避免每帧跑 shader：
 *
 * - 顶部到 `1 - HeroFadeFraction` 处：原图，完全清晰、完全不透明；
 * - 往下到图片底边：**模糊强度**从 0 平滑升到 1，**不透明度**从 1 平滑降到 0；
 * - 图片底边处 100% 是页面底色，所以下面直接接文字不会有断层。
 *
 * 因为模糊是「同一张图、同一位置」的虚化，构图不变；透明度又是连续的，
 * 所以从清晰到消失是一条连贯的过渡，不会出现「第二条带子」或「白得太快」。
 *
 * @param visible 竖直方向露出的比例（< 1 表示按上限裁了上下）
 */
private fun progressiveFadeImage(
    src: Bitmap,
    visible: Float,
    imgW: Int,
    imgH: Int,
    pageColor: Color,
): Bitmap {
    if (imgW <= 0 || imgH <= 0) return src

    // 1) 按屏幕尺寸裁好图片（和 ContentScale.Crop 一致：上下居中裁）。
    val cropH = (src.height * visible).roundToInt().coerceIn(1, src.height)
    val cropY = ((src.height - cropH) / 2).coerceAtLeast(0)
    val cropped = Bitmap.createBitmap(src, 0, cropY, src.width, cropH)
    val img = Bitmap.createScaledBitmap(cropped, imgW, imgH, true)
    if (cropped !== src) cropped.recycle()

    // 2) 模糊版：同几何，构图不变，只是失去细节。
    val blurred = blur(img, imgW, imgH)

    val imgPx = IntArray(imgW * imgH)
    val blurPx = IntArray(imgW * imgH)
    img.getPixels(imgPx, 0, imgW, 0, 0, imgW, imgH)
    blurred.getPixels(blurPx, 0, imgW, 0, 0, imgW, imgH)
    img.recycle()
    blurred.recycle()

    val bgR = (pageColor.red * 255f).roundToInt().coerceIn(0, 255)
    val bgG = (pageColor.green * 255f).roundToInt().coerceIn(0, 255)
    val bgB = (pageColor.blue * 255f).roundToInt().coerceIn(0, 255)

    val fadeStartY = (imgH * (1f - HeroFadeFraction)).toInt().coerceIn(0, imgH - 1)
    val fadeRows = (imgH - fadeStartY).coerceAtLeast(1)

    val out = IntArray(imgW * imgH)
    for (y in 0 until imgH) {
        val row = y * imgW
        if (y < fadeStartY) {
            System.arraycopy(imgPx, row, out, row, imgW)
            continue
        }
        // t: 0 → 1 沿渐隐段推进。
        val t = (y - fadeStartY).toFloat() / fadeRows
        // 模糊进度用 smoothstep：前半段保持清晰，越靠下糊得越快。
        val blurK = t * t * (3f - 2f * t)
        // 透明度也用 smoothstep，但整体略快一点：到图片底边必须完全化掉。
        val alphaK = t * t * (3f - 2f * t)
        val alpha = 1f - alphaK
        for (x in 0 until imgW) {
            val s = imgPx[row + x]
            val b = blurPx[row + x]
            // 先按 blurK 从清晰混到模糊（同位置，构图不变）。
            var r = ((s shr 16) and 0xFF) + ((((b shr 16) and 0xFF) - ((s shr 16) and 0xFF)) * blurK).toInt()
            var g = ((s shr 8) and 0xFF) + ((((b shr 8) and 0xFF) - ((s shr 8) and 0xFF)) * blurK).toInt()
            var bl = (s and 0xFF) + (((b and 0xFF) - (s and 0xFF)) * blurK).toInt()
            // 再按 alpha 混到页面底色：底边处 alpha=0，等于完全变成底色。
            r = (r * alpha + bgR * (1f - alpha)).toInt().coerceIn(0, 255)
            g = (g * alpha + bgG * (1f - alpha)).toInt().coerceIn(0, 255)
            bl = (bl * alpha + bgB * (1f - alpha)).toInt().coerceIn(0, 255)
            out[row + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
    }
    return Bitmap.createBitmap(out, imgW, imgH, Bitmap.Config.ARGB_8888)
}

/**
 * 首页 hero 用的「上清下模糊 + 渐隐到页面底色」，按容器**填满**裁切（cover）。
 *
 * 和 [progressiveFadeImage] 同一套双渐变（模糊 smoothstep + 透明 smoothstep），
 * 区别只在于取图方式：这里用 [scaleCover] 把图铺满整个容器（首页 hero 是固定
 * 高度的大图，不能像详情页那样按图片比例留白），所以宽高比不匹配时左右会裁掉
 * 一点。过渡段从容器高度的 `fadeStart` 开始，到容器底边 alpha 归零、完全变成
 * [pageColor]，和下面列表的底色正好接上。
 *
 * @param fadeStart 从容器高度的哪个比例开始过渡（0..1）
 */
private fun progressiveFadeCover(
    src: Bitmap,
    targetW: Int,
    targetH: Int,
    fadeStart: Float,
    pageColor: Color,
): Bitmap {
    if (targetW <= 0 || targetH <= 0) return src

    // 到屏幕宽度就够（再大是白占内存），和 makeBackdrop 一致。
    val w = min(targetW, 720).coerceAtLeast(1)
    val h = (w.toFloat() * targetH / targetW).roundToInt().coerceAtLeast(1)

    val cover = scaleCover(src, w, h)
    val blurred = blur(cover, w, h)
    val sharpPx = IntArray(w * h)
    val blurPx = IntArray(w * h)
    cover.getPixels(sharpPx, 0, w, 0, 0, w, h)
    blurred.getPixels(blurPx, 0, w, 0, 0, w, h)
    cover.recycle()
    blurred.recycle()

    val bgR = (pageColor.red * 255f).roundToInt().coerceIn(0, 255)
    val bgG = (pageColor.green * 255f).roundToInt().coerceIn(0, 255)
    val bgB = (pageColor.blue * 255f).roundToInt().coerceIn(0, 255)

    val startY = (h * fadeStart.coerceIn(0f, 0.95f)).toInt().coerceIn(0, h - 1)
    val fadeRows = (h - startY).coerceAtLeast(1)

    val out = IntArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        if (y < startY) {
            System.arraycopy(sharpPx, row, out, row, w)
            continue
        }
        val t = (y - startY).toFloat() / fadeRows
        // 模糊与透明都用 smoothstep：前半段保持清晰，越靠下糊得越快、越透。
        val k = t * t * (3f - 2f * t)
        val alpha = 1f - k
        for (x in 0 until w) {
            val s = sharpPx[row + x]
            val b = blurPx[row + x]
            // 同一位置：清晰 → 模糊（构图不变，只是失去细节）。
            var r = ((s shr 16) and 0xFF) + ((((b shr 16) and 0xFF) - ((s shr 16) and 0xFF)) * k).toInt()
            var g = ((s shr 8) and 0xFF) + ((((b shr 8) and 0xFF) - ((s shr 8) and 0xFF)) * k).toInt()
            var bl = (s and 0xFF) + (((b and 0xFF) - (s and 0xFF)) * k).toInt()
            // 再按 alpha 混到页面底色：底边 alpha=0，等于完全变成底色。
            r = (r * alpha + bgR * (1f - alpha)).toInt().coerceIn(0, 255)
            g = (g * alpha + bgG * (1f - alpha)).toInt().coerceIn(0, 255)
            bl = (bl * alpha + bgB * (1f - alpha)).toInt().coerceIn(0, 255)
            out[row + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

/**
 * 首页 hero 的渐进式背景：一张位图（上清下模糊 + 渐隐到页面底色），满铺容器。
 *
 * 顶部只压一点点暗，给返回键 / 源名（白字）留对比，图整体不动。文字由调用方
 * 直接叠在这张图上。
 */
@Composable
private fun ProgressiveFadeBackdrop(
    path: String?,
    modifier: Modifier,
    fadeStart: Float,
) {
    val repo = LocalRepo.current
    val p = DvTheme.palette
    // 换图时不先清空：轮播切下一张、新图还没解码好时继续画上一张，避免闪一下底色。
    var image by remember { mutableStateOf<ImageBitmap?>(null) }

    BoxWithConstraints(modifier.background(p.background)) {
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight
        LaunchedEffect(path, widthPx, heightPx, p.background) {
            if (widthPx <= 0 || heightPx <= 0) return@LaunchedEffect
            // 先查成品缓存：命中就不必再取原图 / 解码（卡片会把 32 MB 原图缓存
            // 冲刷掉，滚回顶部时 hero 原图往往已经不在了）。
            val key = "$path|${widthPx}x$heightPx|$fadeStart|${p.background.value}"
            fadeImages.get(key)?.let { cached ->
                image = cached
                return@LaunchedEffect
            }
            // progressiveFadeCover 内部最多按 720 px 宽出图，解码到 720 就够，
            // 1080p 手机上没必要先解一张 1080 的再缩。
            val raw = path?.let { repo.bitmap(it, widthPx.coerceAtMost(720)) }
                ?: return@LaunchedEffect
            val built = withContext(Dispatchers.Default) {
                progressiveFadeCover(raw, widthPx, heightPx, fadeStart, p.background)
                    .asImageBitmap()
            }
            fadeImages.put(key, built)
            image = built
        }

        image?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        }

        // 顶部轻压暗：白箭头 / 源名压在亮剧照上也能看清，图本身亮度不动。
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.22f),
                        1f to Color.Black.copy(alpha = 0f),
                    ),
                ),
        )
    }
}

/**
 * 详情页背景：图占顶部，按宽度铺满、高度不超过屏高 [ImageMaxFraction]（超出
 * 上下居中裁）；图本身在下半段「渐变模糊 + 渐变透明」，到图片底边融进页面底色，
 * 正文紧贴图片底边往下排。
 */
@Composable
private fun ImageOnlyBackdrop(
    path: String?,
    modifier: Modifier,
    onImageHeight: (Dp) -> Unit,
    glassTail: Boolean,
) {
    val repo = LocalRepo.current
    val p = DvTheme.palette
    var image by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    var aspect by remember(path) { mutableStateOf(0f) }
    val density = LocalDensity.current
    // 这个 Composable 在详情页里位于可滚动容器内，constraints.maxHeight 是
    // Infinity，拿它算比例会得到无穷大。屏高从根上量的窗口尺寸取。
    val windowHeight = LocalDvWindow.current.height
    val screenH = if (windowHeight > 0.dp) windowHeight else 780.dp

    BoxWithConstraints(modifier.background(p.background)) {
        val widthPx = constraints.maxWidth
        val widthDp = with(density) { widthPx.toDp() }

        // 图的完整高度：按宽度铺满后的自然高度（两边不裁），「显示全」靠它。
        // 横图在竖屏里就是这个高度，没法再高——再高就必须裁左右或拉变形。
        val fitH = if (aspect > 0f) widthDp * aspect else 0.dp
        // 竖版剧照按宽度铺满会有整屏高（常见 2:3 / 9:16 的剧照），第一屏全被图
        // 占掉、信息层要滑一下才露出来；横图也常常铺到三分之一屏。所以给图高
        // 设一个统一上限（屏高 30%）：超出的上下居中裁，主体一般都在中间。
        val maxH = screenH * ImageMaxFraction
        val drawnH = if (fitH > maxH) maxH else fitH

        LaunchedEffect(path, widthPx, drawnH) {
            image = null
            aspect = 0f
            val raw = path?.let { repo.bitmap(it, widthPx) } ?: return@LaunchedEffect
            val ratio = raw.height.toFloat() / raw.width
            aspect = ratio
            val imgPxH = with(density) { drawnH.roundToPx() }.coerceAtLeast(1)
            val fit = widthDp * ratio
            val visible = if (fit > maxH && fit > 0.dp) (maxH / fit).coerceIn(0.05f, 1f) else 1f
            image = withContext(Dispatchers.Default) {
                if (glassTail && widthPx > 0) {
                    // 渐变模糊 + 渐变透明，在**同一张位图**里完成。
                    progressiveFadeImage(raw, visible, widthPx, imgPxH, p.background)
                        .asImageBitmap()
                } else {
                    raw.asImageBitmap()
                }
            }
        }
        LaunchedEffect(drawnH) { onImageHeight(drawnH) }

        if (fitH > 0.dp && image != null) {
            // 一张位图：上半段清晰，下半段逐渐变模糊、变透明，直到融进页面底色。
            // 图片高度不变，标题紧贴图片底边，所以中间没有空白、没有断层。
            Image(
                bitmap = image!!,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(drawnH),
                contentScale = ContentScale.FillBounds,
            )

            // 顶部只压一点点暗，给返回按钮（白箭头）留对比，图的整体亮度不动。
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.22f),
                            1f to Color.Black.copy(alpha = 0f),
                        ),
                    ),
            )
        }
    }
}


/**
 * 把源图铺成容器大小，上半清晰、下半模糊。
 *
 * 裁剪以顶部对齐（不是居中）：手机上容器比图窄，居中会把顶部一起裁掉，
 * 看着像「图上少了一块」。
 */
private class BuiltBackdrop(
    val bitmap: ImageBitmap,
    /** 逐行平均色，索引 0 在顶部、最后一项在底部。 */
    val profile: List<Color>,
)

private fun makeBackdrop(
    src: Bitmap,
    targetW: Int,
    targetH: Int,
    blurStart: Float,
    blurEnd: Float,
    fitWhole: Boolean,
): BuiltBackdrop {
    if (targetW <= 0 || targetH <= 0) {
        return BuiltBackdrop(src.asImageBitmap(), rowProfile(src))
    }

    // 到屏幕宽度就够了（再大是白占内存）。
    val baseW = min(targetW, 720).coerceAtLeast(1)
    val baseH = (baseW.toFloat() * targetH / targetW).roundToInt().coerceAtLeast(1)

    val cover = scaleCover(src, baseW, baseH)
    // 剖面要按容器几何（cover 裁过的那张）取样，才能和屏幕上的行一一对应。
    val profile = rowProfile(cover)
    if (!fitWhole) {
        val bg = blur(cover, baseW, baseH)
        val mixed = mixRows(cover, bg, baseW, baseH, blurStart, blurEnd)
        // 中间图用完就放：一台 2G 内存的机器上，几张整屏位图叠在一起很容易 OOM。
        cover.recycle()
        bg.recycle()
        return BuiltBackdrop(mixed.asImageBitmap(), profile)
    }
    cover.recycle()

    // 完整图：宽度铺满，高度按原图比例。它下面接的不是「另一套裁切」，
    // 而是**同一张图**本身：整张图竖直铺满容器、再重度糊掉，当成氛围色。
    //
    // 照 macOS `DetailPage.backdrop` 的思路（清晰层和模糊层同源、同几何），
    // 这里也保证两层在同一像素位置对得上：图片下半段把清晰图渐变到模糊层，
    // 到图片底边时 100% 是模糊层那一行的颜色，下面的延伸从同一行接着往下画，
    // 所以交界处既不变色也不跳，看不到「两张图」。
    val fitH = (src.height.toFloat() * baseW / src.width).roundToInt().coerceIn(1, baseH)
    if (fitH >= baseH) {
        // 图本来就比容器还高（竖版海报）：直接走 cover 那套。
        val coverFull = scaleCover(src, baseW, baseH)
        val bg = blur(coverFull, baseW, baseH)
        val mixed = mixRows(coverFull, bg, baseW, baseH, blurStart, blurEnd)
        coverFull.recycle()
        bg.recycle()
        return BuiltBackdrop(mixed.asImageBitmap(), profile)
    }
    val fit = Bitmap.createScaledBitmap(src, baseW, fitH, true)
    val ambient = ambientBlur(fit, baseW, baseH)
    val mixed = fitThenAmbient(fit, ambient, baseW, baseH, blurStart)
    fit.recycle()
    ambient.recycle()
    return BuiltBackdrop(mixed.asImageBitmap(), profile)
}

/**
 * 整张图竖直铺满容器后重度模糊：只剩这张图的颜色分布，没有任何轮廓。
 * 缩到 20 像素宽再放大，等于一个超大的双线性采样。
 */
private fun ambientBlur(fit: Bitmap, w: Int, h: Int): Bitmap {
    // 取「图的下沿那一行」往下延伸，而不是把整张图拉长（拉长会变成第二张脸），
    // 也不是取**原图**的底边（原图底边和上面已经糊掉的下沿色调对不上，
    // 中间会浮出一条橙红色的带子）。
    //
    // 所以先按同一几何糊一遍，再取这条模糊图的底边（约 22%）纵向拉伸：
    // 颜色和模糊程度都和上面的交界行一致，接缝就看不出来了。
    val band = if (fit.height > 12) {
        val blurredFit = blur(fit, w, fit.height)
        val bandH = (fit.height * 0.22f).roundToInt().coerceIn(1, fit.height)
        val sliced = Bitmap.createBitmap(
            blurredFit, 0, fit.height - bandH, w, bandH,
        )
        blurredFit.recycle()
        sliced
    } else {
        null
    }
    val stretched = Bitmap.createScaledBitmap(band ?: fit, w, h, true)
    band?.recycle()
    val smallW = min(12, w)
    val smallH = (h.toFloat() * smallW / w).roundToInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(stretched, smallW, smallH, true)
    stretched.recycle()
    val px = IntArray(smallW * smallH)
    small.getPixels(px, 0, smallW, 0, 0, smallW, smallH)
    val tmp = IntArray(smallW * smallH)
    val out = IntArray(smallW * smallH)
    blurAxis(px, tmp, smallW, smallH, radius = 2, horizontal = true)
    blurAxis(tmp, out, smallW, smallH, radius = 2, horizontal = false)
    val blurred = Bitmap.createBitmap(out, smallW, smallH, Bitmap.Config.ARGB_8888)
    val scaled = Bitmap.createScaledBitmap(blurred, w, h, true)
    small.recycle()
    blurred.recycle()
    return scaled
}

/**
 * 上部贴清晰图，下部贴 [ambient]；图片从 [blurStart] 开始渐变到 [ambient] 上同一
 * 位置的像素，所以两张图在拼接处颜色完全相同（看不到接缝）。
 */

private fun fitThenAmbient(
    fit: Bitmap,
    ambient: Bitmap,
    w: Int,
    h: Int,
    blurStart: Float,
): Bitmap {
    val fitH = min(fit.height, h)
    val out = IntArray(w * h)
    val ambPx = IntArray(w * h)
    ambient.getPixels(ambPx, 0, w, 0, 0, w, h)

    // 渐变区从 `blurStart` 开始（相对**容器**高度，和 cover 分支同一套坐标），
    // 越往下越糊；到图片底边 100% 是氛围色，下面的延伸从同一行接着画，
    // 所以交界处看不出来。
    //
    // 注意：起点可能落在图片外面。手机上清晰层只有「宽度铺满后的图高」（横图
    // 约 240dp），而模糊起点是按版式给的（演职人员那一带，560dp）。直接
    // coerceIn 到 fitH 会把渐变区间压成 0 长度，画面在图片底边一刀切开、
    // 看着像「突然就糊了」。这种情况退回到图片最后 40%，保证是渐过去的。
    val fadeStartRaw = (h * blurStart).toInt()
    val fadeStart = if (fadeStartRaw >= fitH) {
        (fitH * 0.6f).toInt()
    } else {
        fadeStartRaw.coerceIn(0, fitH)
    }
    val fadeRows = (fitH - fadeStart).coerceAtLeast(1)

    // 模糊层必须是「同一张图、同一个位置」的虚化版：渐过去只是变虚，
    // 构图一点不动。以前这里混的是 ambient（整图竖向拉伸），内容对不上，
    // 看着就像背景里还有第二张图。
    val blurred = blur(fit, w, fitH)
    val blurPx = IntArray(w * fitH)
    blurred.getPixels(blurPx, 0, w, 0, 0, w, fitH)
    blurred.recycle()

    for (y in 0 until fitH) {
        val row = y * w
        if (y < fadeStart) {
            fit.getPixels(out, row, w, 0, y, w, 1)
            continue
        }
        val t = (y - fadeStart).toFloat() / fadeRows
        val k = t * t * (3f - 2f * t)
        val sharp = IntArray(w)
        fit.getPixels(sharp, 0, w, 0, y, w, 1)
        for (x in 0 until w) out[row + x] = blendPx(sharp[x], blurPx[row + x], k)
    }
    for (y in fitH until h) {
        System.arraycopy(ambPx, y * w, out, y * w, w)
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

private fun blendPx(from: Int, to: Int, k: Float): Int {
    val r = (((from shr 16) and 0xFF) * (1f - k) + ((to shr 16) and 0xFF) * k).toInt()
    val g = (((from shr 8) and 0xFF) * (1f - k) + ((to shr 8) and 0xFF) * k).toInt()
    val b = ((from and 0xFF) * (1f - k) + (to and 0xFF) * k).toInt()
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

/** center-crop（垂直方向贴顶）到目标尺寸。 */
private fun scaleCover(src: Bitmap, w: Int, h: Int): Bitmap {
    val scale = max(w.toFloat() / src.width, h.toFloat() / src.height)
    val cropW = (w / scale).roundToInt().coerceIn(1, src.width)
    val cropH = (h / scale).roundToInt().coerceIn(1, src.height)
    val cropX = ((src.width - cropW) / 2).coerceAtLeast(0)
    val cropY = 0
    val cropped = Bitmap.createBitmap(src, cropX, cropY, cropW, cropH)
    return Bitmap.createScaledBitmap(cropped, w, h, true)
}

/** 缩到 96 宽再盒式模糊，放大回来就是一团柔和的色块。 */
private fun blur(src: Bitmap, w: Int, h: Int): Bitmap {
    val smallW = min(96, w)
    val smallH = (h.toFloat() * smallW / w).roundToInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(src, smallW, smallH, true)
    val pixels = IntArray(smallW * smallH)
    small.getPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
    val temp = IntArray(smallW * smallH)
    val blurredSmall = IntArray(smallW * smallH)
    blurAxis(pixels, temp, smallW, smallH, radius = 4, horizontal = true)
    blurAxis(temp, blurredSmall, smallW, smallH, radius = 4, horizontal = false)
    return Bitmap
        .createBitmap(blurredSmall, smallW, smallH, Bitmap.Config.ARGB_8888)
        .let { Bitmap.createScaledBitmap(it, w, h, true) }
}

/** 按行混合：`blurStart` 之前清晰，`blurEnd` 之后全糊，中间 smoothstep。 */
private fun mixRows(
    sharp: Bitmap,
    blurred: Bitmap,
    w: Int,
    h: Int,
    blurStart: Float,
    blurEnd: Float,
): Bitmap {
    val sharpPx = IntArray(w * h)
    sharp.getPixels(sharpPx, 0, w, 0, 0, w, h)
    val blurPx = IntArray(w * h)
    blurred.getPixels(blurPx, 0, w, 0, 0, w, h)

    val out = IntArray(w * h)
    for (y in 0 until h) {
        val t = ((y.toFloat() / h - blurStart) / (blurEnd - blurStart).coerceAtLeast(0.01f))
            .coerceIn(0f, 1f)
        if (t <= 0f) {
            System.arraycopy(sharpPx, y * w, out, y * w, w)
            continue
        }
        if (t >= 1f) {
            System.arraycopy(blurPx, y * w, out, y * w, w)
            continue
        }
        val k = t * t * (3f - 2f * t)
        val offset = y * w
        for (x in 0 until w) {
            val s = sharpPx[offset + x]
            val b = blurPx[offset + x]
            val a = (s ushr 24) + (((b ushr 24) - (s ushr 24)) * k).toInt()
            val r = ((s shr 16) and 0xFF) + ((((b shr 16) and 0xFF) - ((s shr 16) and 0xFF)) * k).toInt()
            val g = ((s shr 8) and 0xFF) + ((((b shr 8) and 0xFF) - ((s shr 8) and 0xFF)) * k).toInt()
            val bl = (s and 0xFF) + (((b and 0xFF) - (s and 0xFF)) * k).toInt()
            out[offset + x] = (a shl 24) or (r shl 16) or (g shl 8) or bl
        }
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

private fun blurAxis(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val outer = if (horizontal) h else w
    val inner = if (horizontal) w else h
    val stride = if (horizontal) 1 else w
    val window = 2 * radius + 1

    for (o in 0 until outer) {
        val base = if (horizontal) o * w else o
        var a = 0
        var r = 0
        var g = 0
        var b = 0
        for (i in -radius..radius) {
            val px = src[base + i.coerceIn(0, inner - 1) * stride]
            a += px ushr 24
            r += (px shr 16) and 0xFF
            g += (px shr 8) and 0xFF
            b += px and 0xFF
        }
        for (i in 0 until inner) {
            dst[base + i * stride] =
                ((a / window) shl 24) or
                    ((r / window) shl 16) or
                    ((g / window) shl 8) or
                    (b / window)
            val outPx = src[base + (i - radius).coerceIn(0, inner - 1) * stride]
            val inPx = src[base + (i + radius + 1).coerceIn(0, inner - 1) * stride]
            a += (inPx ushr 24) - (outPx ushr 24)
            r += ((inPx shr 16) and 0xFF) - ((outPx shr 16) and 0xFF)
            g += ((inPx shr 8) and 0xFF) - ((outPx shr 8) and 0xFF)
            b += (inPx and 0xFF) - (outPx and 0xFF)
        }
    }
}


/** 逐行平均色：缩到 8 x 16 再按行取平均，够用且很快。 */
private fun rowProfile(src: Bitmap, rows: Int = 16): List<Color> {
    val w = 8
    val small = Bitmap.createScaledBitmap(src, w, rows, true)
    val px = IntArray(w * rows)
    small.getPixels(px, 0, w, 0, 0, w, rows)
    small.recycle()
    return (0 until rows).map { y ->
        var r = 0
        var g = 0
        var b = 0
        for (x in 0 until w) {
            val c = px[y * w + x]
            r += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            b += c and 0xFF
        }
        Color(
            red = r.toFloat() / (w * 255f),
            green = g.toFloat() / (w * 255f),
            blue = b.toFloat() / (w * 255f),
            alpha = 1f,
        )
    }
}

/** 按容器高度比例取剖面里那一行的颜色（相邻两行线性插值）。 */
private fun profileAt(profile: List<Color>, ratio: Float): Color {
    if (profile.isEmpty()) return Color.Transparent
    val f = ratio.coerceIn(0f, 1f) * (profile.size - 1)
    val i = f.toInt().coerceIn(0, profile.size - 1)
    val j = (i + 1).coerceAtMost(profile.size - 1)
    return lerpColor(profile[i], profile[j], f - i)
}

/** 两个颜色按比例插值（Compose 的 lerp 只吃 Color，这里避免再引一个 import）。 */
private fun lerpColor(from: Color, to: Color, t: Float): Color = Color(
    red = from.red + (to.red - from.red) * t,
    green = from.green + (to.green - from.green) * t,
    blue = from.blue + (to.blue - from.blue) * t,
    alpha = from.alpha + (to.alpha - from.alpha) * t,
)


