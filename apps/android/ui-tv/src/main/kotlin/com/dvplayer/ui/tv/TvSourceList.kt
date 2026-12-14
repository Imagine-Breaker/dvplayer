package com.dvplayer.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.core.SourceConfig
import com.dvplayer.data.SourceState
import com.dvplayer.data.friendlyError
import com.dvplayer.data.sourceBrandColor
import com.dvplayer.data.sourceMetrics
import com.dvplayer.data.sourceState
import com.dvplayer.data.sourceSubtitle
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme

/**
 * 源列表：网格卡片（品牌块 + 名称 + 地址 + 状态 + 库指标）+ 添加入口。
 *
 * 聚合首页不埋掉按源浏览——顶栏「源」按钮直达这里。卡片 OK 打开动作菜单
 * （编辑 / 重连 / 删除），失败的卡片把原因写在卡上（同手机侧网格卡的
 * friendlyError 口径）。源增删改走 [TvSourceManager]：保存即落盘、当场测连，
 * 状态点 / 库指标 / 延迟由 repo 的快照状态直接刷出来。
 */
@Composable
fun SourceListPage() {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    val scope = rememberCoroutineScope()
    val manager = remember { TvSourceManager() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text = "源", color = palette.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "${repo.configs.size} 个源 · ${repo.connectedCount()} 个已连接",
                color = palette.muted,
                fontSize = 13.sp,
            )
            Spacer(Modifier.weight(1f))
            // 添加入口：标题行右侧，与手机侧工具条的「添加」同一语义。
            TvAddSourceButton(onClick = { manager.openAdd() })
        }
        Spacer(Modifier.height(14.dp))
        when {
            repo.configs.isEmpty() && repo.ready -> Box(Modifier.weight(1f)) {
                TvEmptyHint(
                    glyph = DvGlyph.Plus,
                    title = "还没有源",
                    message = "点右上「添加源」，或到设置页的媒体源里添加。",
                )
            }
            repo.configs.isEmpty() -> Box(Modifier.weight(1f)) {
                Text("正在连接媒体源…", color = palette.faint, fontSize = 13.sp)
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(repo.configs, key = { it.id }) { cfg ->
                    TvSourceCard(cfg, onOpen = { manager.openActions(cfg) })
                }
            }
        }
    }

    TvSourceManagerDialogs(manager, scope)
}

/** 「＋ 添加源」按钮：玻璃胶囊 + 焦点环 2dp 主色。 */
@Composable
private fun TvAddSourceButton(onClick: () -> Unit) {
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
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DvGlyph(DvGlyph.Plus, tint = if (focused) palette.text else palette.muted, sizeDp = 13)
        Spacer(Modifier.width(6.dp))
        Text(
            "添加源",
            color = if (focused) palette.text else palette.muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun TvSourceCard(cfg: SourceConfig, onOpen: () -> Unit) {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val conn = repo.connections[cfg.id]
    val state = sourceState(conn, repo.reconnecting.contains(cfg.id))
    val metrics = sourceMetrics(repo.libraryOf(cfg.id), repo.counts, 2)
    val dot = when (state) {
        SourceState.Connected -> palette.success
        SourceState.Connecting -> palette.warning
        SourceState.Failed -> palette.danger
        SourceState.Idle -> palette.faint
    }
    val label = when (state) {
        SourceState.Connected -> "已连接"
        SourceState.Connecting -> "连接中"
        SourceState.Failed -> "失败"
        SourceState.Idle -> "未连接"
    }
    Column(
        Modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onOpen)
            .tvFocusRing(focused, RoundedCornerShape(14.dp))
            .background(palette.surface, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(26.dp)
                    .background(sourceBrandColor(cfg.kind, Color(0xFF64748B)), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    cfg.kind.take(1).uppercase(),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    cfg.name,
                    color = palette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    sourceSubtitle(cfg.kind, cfg.base, cfg.paths),
                    color = palette.muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(dot, RoundedCornerShape(99.dp)))
            Spacer(Modifier.width(5.dp))
            Text(label, color = palette.subtle, fontSize = 12.sp)
            Spacer(Modifier.width(10.dp))
            metrics.shown.forEach { metric ->
                Text(
                    "${metric.label} ${metric.count ?: "—"}",
                    color = palette.faint,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.width(8.dp))
            }
        }
        if (state == SourceState.Failed && !conn?.error.isNullOrBlank()) {
            // 失败原因直接写在卡上（本地源的「找不到这个路径」一眼可辨），
            // 不等打开菜单才看到。
            Text(
                friendlyError(conn?.error),
                color = palette.danger,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
