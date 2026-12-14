package com.dvplayer.ui.tv

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.core.MediaDetail
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import com.dvplayer.data.runCatchingNoCancellation
import kotlinx.coroutines.launch

/**
 * TV 详情页：整屏剧照铺底 + 左海报右文字 + 播放按钮。
 *
 * 信息区层级对齐手机详情页 hero 文案区：类型徽标 / 标题 / 英文
 * 原名 / meta（含 ★ 评分）/ 类型行（点分隔）/ 简介 / 播放按钮；缺数据的行
 * 不渲染。底部压暗的终点色吃氛围主色（取色同手机详情页氛围 wash 机制，
 * 见 [rememberAmbientTint]），无图回退纯黑。播放按钮保留、数据一到焦点
 * 默认落播放按钮的约定不变。
 *
 * 路由约定（docs/M2-ANDROID.md §10）：首页只有「继续观看」行直接进播放，
 * 其余媒体（最近添加卡片、Hero 轮播）都先落这里。取数照手机侧同一条
 * [com.dvplayer.data.DvRepository.detail] 管线；播放按钮把 playItemId
 * （剧集里是续播的那一集）交给播放页，续播点由播放页自己取。
 *
 * 收藏钮：播放钮右侧，心形两态（未收藏 / 已收藏），DPAD
 * 可聚焦、焦点环同播放钮口径；初始焦点仍落播放钮。切换走
 * [com.dvplayer.data.DvRepository.setFavorite]（与手机侧同一条管线），
 * 乐观更新、失败回滚并提示。
 */
@Composable
fun TvDetailScreen(itemId: String, onPlay: (String) -> Unit) {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    // 收藏切换要发仓库请求、失败要 Toast。
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var detail by remember(itemId) { mutableStateOf<MediaDetail?>(null) }
    var loading by remember(itemId) { mutableStateOf(true) }
    var failed by remember(itemId) { mutableStateOf(false) }
    // 收藏态：初始值跟着详情里的 isFavorite 走（同手机侧）。
    var favorite by remember(itemId) { mutableStateOf(false) }
    LaunchedEffect(itemId) {
        loading = true
        failed = false
        runCatchingNoCancellation { repo.detail(itemId) }
            .onSuccess {
                detail = it
                favorite = it.isFavorite == true
                loading = false
            }
            .onFailure {
                failed = true
                loading = false
            }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        val d = detail
        when {
            d == null && loading -> {
                CenterHint("正在连接媒体源…", palette.muted)
            }
            d == null -> {
                CenterHint("详情加载失败", palette.muted, hint = "按 BACK 返回")
            }
            else -> {
                // 氛围取色（同手机详情页氛围 wash 机制，见 TvAmbient）：底部压暗
                // 的终点色吃氛围主色，暗部带上影片主色；无图 / 取色失败回纯黑。
                val ambient = rememberAmbientTint(repo, d.backdropPath ?: d.posterPath)
                TvImage(
                    path = d.backdropPath ?: d.posterPath,
                    modifier = Modifier.fillMaxSize(),
                    shape = RectangleShape,
                    widthPx = 1280,
                )
                // 底部压暗：亮剧照上白字也读得清（同首页 Hero 的渐变思路）。
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    detailScrimEnd(ambient).copy(alpha = 0.82f),
                                ),
                            ),
                        ),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 44.dp, vertical = 30.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row {
                        // 左海报：竖版完整露出（桌面端横幅同款约定，不裁切）。
                        TvImage(
                            path = d.posterPath ?: d.backdropPath,
                            modifier = Modifier
                                .width(168.dp)
                                .height(252.dp),
                            shape = RoundedCornerShape(12.dp),
                            widthPx = 480,
                        )
                        Spacer(Modifier.width(30.dp))
                        DetailInfo(
                            Modifier.weight(1f),
                            d,
                            favorite = favorite,
                            onToggleFavorite = {
                                // 乐观更新 + 失败回滚（与手机侧详情收藏钮同管线同口径）。
                                val next = !favorite
                                favorite = next
                                scope.launch {
                                    runCatchingNoCancellation { repo.setFavorite(d.id, next) }
                                        .onFailure { err ->
                                            favorite = !next
                                            Toast.makeText(context, err.message ?: "收藏失败", Toast.LENGTH_SHORT).show()
                                        }
                                }
                            },
                            onPlay = onPlay,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CenterHint(text: String, color: Color, hint: String? = null) {
    val palette = DvTheme.palette
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = color, fontSize = 14.sp)
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(hint, color = palette.faint, fontSize = 12.sp)
        }
    }
}

@Composable
private fun DetailInfo(
    modifier: Modifier,
    d: MediaDetail,
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
    onPlay: (String) -> Unit,
) {
    val palette = DvTheme.palette
    val playFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(999.dp)
    // 数据一到焦点就落播放按钮：TV 上少按一次键，BACK 仍是唯一退路。
    LaunchedEffect(d.id) { playFocus.requestFocus() }
    Column(modifier) {
        Text(
            kindLabel(d.kind),
            color = palette.accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            d.title,
            color = Color.White,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // 比较前 trim：服务端 originalTitle 常带尾空格，不 trim 会摆一行重复标题。
        val original = d.originalTitle?.takeIf { it.isNotBlank() && it.trim() != d.title.trim() }
        if (original != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                original,
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val meta = detailMeta(d)
        if (meta.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                meta,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 类型行：点分隔（同手机详情 hero 文案区，meta 行下、简介上）；
        // 源没给 genres 就整行不渲染，不留空位。
        val genres = d.genres.filter { it.isNotBlank() }
        if (genres.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                genres.joinToString(" · "),
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val overview = d.overview?.takeIf { it.isNotBlank() }
        if (overview != null) {
            Spacer(Modifier.height(12.dp))
            Text(
                overview,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.5.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 播放按钮走顶栏同款玻璃胶囊语言；焦点态 2dp 主色环 + 提亮填充。
            // 初始焦点仍落播放钮（上面 playFocus 的约定不变）。
            Box(
                Modifier
                    .focusRequester(playFocus)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(interactionSource = interactionSource, indication = null) {
                        android.util.Log.i("DvTvPlayback", "detail onPlay=${d.playItemId ?: d.id}")
                        onPlay(d.playItemId ?: d.id)
                    }
                    .background(if (focused) palette.glassPill else palette.glass, shape)
                    .tvFocusRing(focused, shape)
                    .padding(horizontal = 30.dp, vertical = 11.dp),
            ) {
                Text("播放", color = palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(12.dp))
            // 收藏钮：播放钮右侧，DPAD 右移即达，不打乱原有焦点序。
            TvFavoriteButton(favorite = favorite, onClick = onToggleFavorite)
        }
    }
}

/**
 * 收藏钮：心形两态 + 文字（与手机侧详情收藏钮同口径：未收藏「收藏」空心，
 * 已收藏「已收藏」实心提主色）；玻璃胶囊底 + 焦点环 2dp 主色，同播放钮语言。
 */
@Composable
private fun TvFavoriteButton(favorite: Boolean, onClick: () -> Unit) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(999.dp)
    Row(
        Modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(if (focused) palette.glassPill else palette.glass, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DvGlyph(
            if (favorite) DvGlyph.HeartFilled else DvGlyph.Heart,
            tint = if (favorite) palette.accent else palette.text,
            sizeDp = 15,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (favorite) "已收藏" else "收藏",
            color = palette.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** 元信息一行：评分 · 年份 · 时长 · 分辨率 · HDR · 季集 · 状态，缺哪项跳哪项。 */
private fun detailMeta(d: MediaDetail): String = listOfNotNull(
    d.rating?.takeIf { it > 0 }?.let { "★ ${"%.1f".format(it)}" },
    d.releaseDate?.take(4)?.takeIf { it.isNotBlank() },
    d.runtimeSeconds?.takeIf { it > 0 }?.let(::runtimeLabel),
    d.resolution?.takeIf { it.isNotBlank() },
    d.colorRange?.takeIf { it.isNotBlank() },
    d.seasonCount?.takeIf { it > 0 }?.let { "$it 季" },
    d.episodeCount?.takeIf { it > 0 }?.let { "$it 集" },
    d.status?.takeIf { it.isNotBlank() },
).joinToString(" · ")

private fun runtimeLabel(seconds: Long): String = when {
    seconds < 3600 -> "${seconds / 60} 分钟"
    else -> buildString {
        append(seconds / 3600).append(" 小时")
        val minutes = (seconds % 3600) / 60
        if (minutes > 0) append(" ").append(minutes).append(" 分")
    }
}

/** kind 是核心保留字符串（Models.kt），新类型不炸：兜底原样展示。 */
private fun kindLabel(kind: String): String = when (kind) {
    "movie" -> "电影"
    "series", "season", "episode" -> "剧集"
    "video" -> "视频"
    else -> kind
}
