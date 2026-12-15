package com.dvplayer.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.core.MediaItem
import com.dvplayer.data.HomeCard
import com.dvplayer.design.DvTheme

/**
 * 竖版海报卡（收藏 / 搜索结果）：2:3 图 + 单行标题，焦点环 2dp 主色。
 * 宽度由调用方的 modifier 控制（网格里给 fillMaxWidth）；路由落点由
 * 调用方决定（手机侧同卡也是 onClick 给外部路由）。
 * [focusRequester] 给「收键盘后落第一张卡」这类初始焦点用。
 */
@Composable
fun TvPosterCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.tvFocusScale(focused)) {
        Box(
            Modifier
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .onFocusChanged { focused = it.isFocused }
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                .tvFocusRing(focused, shape),
        ) {
            TvImage(
                path = item.posterPath,
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                widthPx = 224,
            )
            SourceBadge(item.sourceId, Modifier.align(Alignment.TopStart).padding(5.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            item.title,
            color = palette.subtle,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 一行横滑卡片（首页 / 发现共用）：标题行 + 卡片行。
 * 卡片 OK 的落点由调用方路由（首页续播行进播放、其余落详情）。
 */
@Composable
fun TvCardRow(
    title: String,
    badgeSourceId: String? = null,
    cards: List<HomeCard>,
    emptyText: String,
    onOpenItem: (HomeCard) -> Unit,
) {
    val palette = DvTheme.palette
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = palette.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (badgeSourceId != null) {
                Spacer(Modifier.width(8.dp))
                SourceBadge(badgeSourceId)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (cards.isEmpty()) {
            Text(text = emptyText, color = palette.faint, fontSize = 13.sp)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(cards, key = { it.itemId }) { card ->
                    TvRowCard(card, onOpenItem = { onOpenItem(card) })
                }
            }
        }
    }
}

/**
 * 聚合卡：竖版海报 + 源徽标 + 标题；续播卡（[HomeCard.remainingSeconds] > 0）
 * 换成 16:9 宽卡并带进度条 / 剩余时间角标（从 TvHome 移来，首页 / 发现共用）。
 */
@Composable
fun TvRowCard(card: HomeCard, onOpenItem: (HomeCard) -> Unit) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val resume = card.remainingSeconds > 0
    val width = if (resume) 160.dp else 96.dp
    val height = if (resume) 90.dp else 144.dp
    val shape = RoundedCornerShape(if (resume) 10.dp else 12.dp)
    Column(
        Modifier
            // 定宽：标题再长也在卡宽内省略，不把整行撑开。
            .width(width)
            .onFocusChanged { focused = it.isFocused }
            // 焦点态放大 + 动画（放大为主、环保留）：只改绘制不占布局。
            .tvFocusScale(focused)
            // OK 的落点由调用方路由（续播行 → 播放页，其余 → 详情页）。
            .clickable(interactionSource = interactionSource, indication = null) {
                onOpenItem(card)
            },
    ) {
        Box(Modifier.size(width, height).tvFocusRing(focused, shape)) {
            TvImage(
                path = card.posterPath,
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                widthPx = if (resume) 320 else 192,
            )
            SourceBadge(card.sourceId, Modifier.align(Alignment.TopStart).padding(6.dp))
            if (resume && card.progress > 0.0) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.Black.copy(alpha = 0.5f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(card.progress.coerceIn(0.0, 1.0).toFloat())
                            .fillMaxHeight()
                            .background(palette.accent),
                    )
                }
            }
            // 剩余时间角标：压在进度条上方右下角，续播卡专属。
            if (resume && card.remainingSeconds > 0) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 6.dp, bottom = 7.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        remainingLabel(card.remainingSeconds),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            card.title,
            color = palette.subtle,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (resume && !card.subtitle.isNullOrBlank()) {
            Text(
                card.subtitle.orEmpty(),
                color = palette.faint,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 剩余时间的短写法：不到 1 小时按分钟报，超过按「小时+分」。 */
fun remainingLabel(seconds: Long): String = when {
    seconds < 60 -> "剩 1 分钟"
    seconds < 3600 -> "剩 ${seconds / 60} 分钟"
    else -> "剩 ${seconds / 3600} 小时 ${seconds % 3600 / 60} 分"
}
