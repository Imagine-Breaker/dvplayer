package com.dvplayer.ui.tv

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.core.PlayRecord
import com.dvplayer.data.TvSourcePrefs
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvSkeleton
import com.dvplayer.design.DvTheme
import com.dvplayer.data.runCatchingNoCancellation

/**
 * TV 观看页：继续观看 / 观看历史两个子页签，数据都走 hub 的
 * [com.dvplayer.data.DvRepository.records]（核心按 lastPlayed 排好的播放记录，
 * 跨源拼好，与手机侧 WatchScreen 同一条管线）。
 *
 * 与手机侧的差异：手机是「继续观看 + 收藏」，TV 这轮按任务口径做
 * 「继续观看 + 观看历史」——同一份记录的两个视图：继续观看只列没看完的
 * （有进度且未到 97%），观看历史列全部。收藏没上：TV 详情页还没有收藏
 * 入口（见交付说明的遗留缺口）。
 *
 * 当前源（TV 手动切源，[TvSourcePrefs]）非空时只列该源的记录；id 不在
 * 配置里（源被删）退回全部。页头标题块已去掉（2026-12-14），
 * 子页签胶囊就是页面第一行。
 *
 * 刷新时机同手机侧：进入页签拉一次（组合重启即拉），从播放页回来靠
 * ON_RESUME 再拉一次，剩余时间 / 进度才不会停在上一次的值。
 */
@Composable
fun TvWatchScreen(sourcePrefs: TvSourcePrefs, onPlayItem: (String) -> Unit) {
    val repo = LocalDvRepo.current
    var records by remember { mutableStateOf<List<PlayRecord>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

    // 播放页是另一个 Activity，播完回来本页不会重组：监听 ON_RESUME 重拉。
    // 官方读法是 LocalActivity（lint ContextCastToActivity：LocalContext 不应
    // 强转 Activity）；LocalActivity 给的是框架 Activity 类型，没有 lifecycle
    // API，这里宿主必为 ComponentActivity（TV 三个 Activity 都是），安全转型
    // 取 LifecycleOwner。非 Activity 宿主（预览等）下为 null，observer 不挂。
    var resumeTick by remember { mutableIntStateOf(0) }
    val activity = LocalActivity.current as? androidx.activity.ComponentActivity
    DisposableEffect(activity) {
        // addObserver 会按当前状态补发一次 ON_RESUME，那次不算「从播放器回来」。
        var firstResume = true
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (firstResume) firstResume = false else resumeTick++
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    androidx.compose.runtime.LaunchedEffect(resumeTick) {
        records = runCatchingNoCancellation { repo.records() }.getOrDefault(emptyList())
        loaded = true
    }

    // 当前源（手动切源）非空时只列该源的记录；id 不在配置里（源被删）
    // 退回全部。records 本身是 hub 级跨源的，过滤在客户端做、不用重拉。
    val activeId = sourcePrefs.activeSourceId.takeIf { id -> repo.configs.any { it.id == id } }
    val scoped = remember(records, activeId) {
        if (activeId == null) records else records.filter { it.sourceId == activeId }
    }
    // 继续观看：有进度且没看到尾的；观看历史：全部记录（核心已按最近排序）。
    val continueRecords = remember(scoped) {
        scoped.filter {
            it.positionSeconds > 0 &&
                (it.durationSeconds == 0L || it.progress < 0.97)
        }
    }
    val shown = if (showHistory) scoped else continueRecords

    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvPill(
                text = "继续观看",
                selected = !showHistory,
                badge = continueRecords.size,
                onClick = { showHistory = false },
            )
            TvPill(
                text = "观看历史",
                selected = showHistory,
                badge = scoped.size,
                onClick = { showHistory = true },
            )
        }
        Spacer(Modifier.height(16.dp))

        when {
            !loaded -> WatchSkeleton()
            shown.isEmpty() -> TvEmptyHint(
                glyph = DvGlyph.Watch,
                title = if (showHistory) "还没有播放记录" else "没有继续观看的内容",
                message = if (showHistory) {
                    "从详情页开始播放，看过的内容会出现在这里。"
                } else {
                    "把片子追到一半，它会出现在这里。"
                },
            )
            else -> LazyVerticalGrid(
                // 16:9 宽卡按最小 200dp 铺：960dp 画布四列，卡片够大遥控好点。
                columns = GridCells.Adaptive(minSize = 200.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(shown, key = { it.itemId }) { record ->
                    TvRecordCard(record) { onPlayItem(record.itemId) }
                }
            }
        }
    }
}

/**
 * 继续观看 / 观看历史的 16:9 卡：横版剧照优先（缺了回退海报），源徽标标出处，
 * 底部进度条 + 剩余时间角标（与首页续播卡同一套语言）。OK 直接进播放
 * （路由约定：记录就是续播，不绕详情页）。
 */
@Composable
private fun TvRecordCard(record: PlayRecord, onPlay: () -> Unit) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .onFocusChanged { focused = it.isFocused }
                .clickable(interactionSource = interactionSource, indication = null, onClick = onPlay)
                .tvFocusRing(focused, shape),
        ) {
            TvImage(
                path = record.backdropPath ?: record.posterPath,
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                widthPx = 480,
            )
            SourceBadge(record.sourceId, Modifier.align(Alignment.TopStart).padding(6.dp))
            if (record.progress > 0.0) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.Black.copy(alpha = 0.5f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(record.progress.coerceIn(0.0, 1.0).toFloat())
                            .fillMaxHeight()
                            .background(palette.accent),
                    )
                }
            }
            // 剩余时间 / 已看完角标：压在进度条上方右下角。
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = 7.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (record.progress >= 0.98 || record.durationSeconds <= 0) {
                        "已看完"
                    } else {
                        remainingLabel(record.durationSeconds - record.positionSeconds)
                    },
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            recordTitle(record),
            color = palette.subtle,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = recordSub(record)
        if (sub.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                sub,
                color = palette.faint,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 加载中的骨架：16:9 卡铺前两行，数据回来后直接换成真卡片。 */
@Composable
private fun WatchSkeleton() {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 200.dp),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        userScrollEnabled = false,
    ) {
        items(8) {
            Column(Modifier.fillMaxWidth()) {
                DvSkeleton(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f),
                    corner = 10.dp,
                )
                DvSkeleton(
                    Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth(0.82f)
                        .height(12.dp),
                    corner = 4.dp,
                )
                DvSkeleton(
                    Modifier
                        .padding(top = 6.dp)
                        .width(64.dp)
                        .height(10.dp),
                    corner = 4.dp,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 记录文案
// 标题 / 副标题按 TV 口径拼：与手机侧（ui-phone Components.kt 的
// recordTitle / recordSub）结构相似、文案各自独立——手机用 cleanTitle + 集文件名
// 回退 + clockLabel（「还剩 24:15」），TV 用原标题 + remainingLabel（「剩 3 分钟」）。

/** 继续观看卡的标题：「剧名 · 第 N 集」；季集号由副标题负责，不重复。 */
private fun recordTitle(record: PlayRecord): String {
    val series = record.seriesTitle?.trim().orEmpty()
    val episode = record.episodeNumber?.takeIf { it > 0 }
    if (series.isNotEmpty() && episode != null) return "$series · 第 $episode 集"
    if (series.isNotEmpty() && record.title.isBlank()) return series
    return record.title
}

/** 副标题：`S05E01 · 剩 24 分钟` / `已看完`；剩余时间永远显示。 */
private fun recordSub(record: PlayRecord): String {
    val parts = mutableListOf<String>()
    val episode = record.episodeNumber?.takeIf { it > 0 }
    if (episode != null) {
        val season = record.seasonNumber?.takeIf { it > 0 }
        parts += if (season != null) "S%02dE%02d".format(season, episode) else "E%02d".format(episode)
    }
    val left = (record.durationSeconds - record.positionSeconds).coerceAtLeast(0)
    parts += if (record.progress >= 0.98 || record.durationSeconds <= 0) {
        "已看完"
    } else {
        remainingLabel(left)
    }
    return parts.joinToString(" · ")
}