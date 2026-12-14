package com.dvplayer.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.data.DiscoverFeed
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import kotlinx.coroutines.launch

/**
 * TV 发现页：跨源内容聚合——每个已连接源的每个库一行，卡片来自该库第一页。
 *
 * 取数走 [DiscoverFeed]：与首页 HomeFeed「最近添加」同一套交错流式填充模式
 * （并发拉取、谁先回来谁先填、行不等最慢的源），区别是首页每源只取第一个库，
 * 发现覆盖全部库（B1「库」的落点，docs/M2-ANDROID.md §10）。
 *
 * 路由约定同首页：发现页的卡片都先落详情页（没有「继续观看」直达播放的行）。
 */
@Composable
fun TvDiscoverScreen(feed: DiscoverFeed, onOpenDetail: (String) -> Unit) {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    val scope = rememberCoroutineScope()

    // 进页签拉一轮；源被添加 / 删除后（sourcesRevision 变了）再补一轮，
    // 修订号没变不重复拉（同「进页签只自动拉一次」的旧口径）。
    androidx.compose.runtime.LaunchedEffect(repo.ready, repo.sourcesRevision) {
        if (repo.ready) feed.loadIfRevisionChanged(repo.sourcesRevision)
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("发现", color = palette.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (feed.rows.isEmpty()) {
                        "各媒体源全部库的最新内容"
                    } else {
                        "${feed.rows.size} 个库 · 各媒体源全部库的最新内容"
                    },
                    color = palette.muted,
                    fontSize = 13.sp,
                )
            }
            TvRefreshPill(
                loading = feed.loading,
                onClick = { scope.launch { feed.load() } },
            )
        }
        Spacer(Modifier.height(16.dp))

        val rows = feed.rows
        when {
            rows.isEmpty() && feed.loading -> CenterHint("正在连接媒体源…")
            rows.isEmpty() -> TvEmptyHint(
                glyph = DvGlyph.Star,
                title = "暂时没有可聚合的内容",
                message = "还没有已连接的媒体源，或源里还没有库。",
            )
            else -> Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                rows.forEach { row ->
                    TvCardRow(
                        title = row.title,
                        badgeSourceId = row.sourceId,
                        cards = row.cards,
                        emptyText = if (row.loaded) "暂无内容" else "正在加载…",
                        onOpenItem = { card -> onOpenDetail(card.itemId) },
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** 刷新胶囊：加载中文案变化给反馈（发现榜单一天内常没变，明确「在干活」）。 */
@Composable
private fun TvRefreshPill(loading: Boolean, onClick: () -> Unit) {
    val palette = DvTheme.palette
    TvBarAction(
        text = if (loading) "刷新中…" else "刷新",
        onClick = onClick,
    )
}

@Composable
private fun CenterHint(text: String) {
    val palette = DvTheme.palette
    Column(
        Modifier.fillMaxSize().padding(top = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = palette.muted, fontSize = 14.sp)
    }
}