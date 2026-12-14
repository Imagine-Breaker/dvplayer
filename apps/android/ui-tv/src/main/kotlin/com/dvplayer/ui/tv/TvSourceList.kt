package com.dvplayer.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.dvplayer.data.TvSourcePrefs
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
 *
 * 手动切源：标题行右侧「当前源」胶囊打开切换弹层
 * （全部源 + 各源），选中即落 [TvSourcePrefs]，首页 / 观看页跟着换成
 * 新源的数据；当前源卡片带「当前」角标。源管理表单 / 浏览器口径不变。
 */
@Composable
fun SourceListPage(sourcePrefs: TvSourcePrefs, firstItemFocus: FocusRequester? = null) {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    val scope = rememberCoroutineScope()
    val manager = remember { TvSourceManager() }
    var switching by remember { mutableStateOf(false) }

    // 当前源显示名：偏好里的 id 已不在配置里（源被删）时按「全部源」显示，
    // 与 HomeFeed / 观看页的兜底口径一致。
    val activeId = sourcePrefs.activeSourceId.takeIf { id -> repo.configs.any { it.id == id } }
    val activeLabel = repo.configs.firstOrNull { it.id == activeId }?.name ?: "全部源"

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
            // 手动切源入口：与「添加源」并排，OK 开切换弹层。
            TvCurrentSourcePill(label = activeLabel, onClick = { switching = true })
            Spacer(Modifier.width(8.dp))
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
                itemsIndexed(repo.configs, key = { _, cfg -> cfg.id }) { index, cfg ->
                    TvSourceCard(
                        cfg = cfg,
                        isActive = cfg.id == activeId,
                        onOpen = { manager.openActions(cfg) },
                        focusRequester = if (index == 0) firstItemFocus else null,
                    )
                }
            }
        }
    }

    TvSourceManagerDialogs(manager, scope)

    // 切换弹层：第一项「全部源」恢复跨源聚合，其余按名称选源。
    // 初始焦点落当前档（TvPickerDialog 自带）；选中即落盘并关弹层，
    // TvApp 的 activeSourceId LaunchedEffect 立刻重拉首页。
    if (switching) {
        TvPickerDialog(
            title = "切换源",
            subtitle = "首页与观看页只显示当前源的内容；选「全部源」恢复跨源聚合。",
            options = listOf("全部源") + repo.configs.map { it.name },
            selected = if (activeId == null) 0 else repo.configs.indexOfFirst { it.id == activeId } + 1,
            onPick = { index ->
                if (index == 0) {
                    sourcePrefs.setActive("")
                } else {
                    repo.configs.getOrNull(index - 1)?.let { sourcePrefs.setActive(it.id) }
                }
                switching = false
            },
            onDismiss = { switching = false },
        )
    }
}

/**
 * 「当前源：X」胶囊：手动切源入口（玻璃胶囊 + 焦点环 2dp 主色，
 * 与「添加源」按钮同一套语言）。
 */
@Composable
private fun TvCurrentSourcePill(label: String, onClick: () -> Unit) {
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
        Text(
            "当前源：$label",
            color = if (focused) palette.text else palette.muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(5.dp))
        DvGlyph(DvGlyph.ChevronDown, tint = if (focused) palette.text else palette.muted, sizeDp = 12)
    }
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

/** 源卡片。[isActive] = 当前源（手动切源），名称行右侧带「当前」角标。
 * 视觉对齐 app 玻璃语言（纯黑块太硬）：glass 底 +
 * 发丝描边，当前源用主色发丝边；失败原因全文换行不截断；状态色跟态走。 */
@Composable
private fun TvSourceCard(
    cfg: SourceConfig,
    isActive: Boolean,
    onOpen: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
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
    // 状态文字跟态走：绿 / 黄 / 红 / 灰，一眼分辨。
    val labelColor = when (state) {
        SourceState.Connected -> palette.success
        SourceState.Connecting -> palette.warning
        SourceState.Failed -> palette.danger
        SourceState.Idle -> palette.faint
    }
    val cardShape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onOpen)
            .background(palette.glass, cardShape)
            .border(
                1.dp,
                if (isActive) palette.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.08f),
                cardShape,
            )
            .tvFocusRing(focused, cardShape)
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
            if (isActive) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .background(palette.accent, RoundedCornerShape(5.dp))
                        .padding(horizontal = 6.dp, vertical = 2.5.dp),
                ) {
                    Text(
                        "当前",
                        color = palette.onAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(dot, RoundedCornerShape(99.dp)))
            Spacer(Modifier.width(5.dp))
            Text(label, color = labelColor, fontSize = 12.sp)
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
            // 不等打开菜单才看到。全文换行不截断。
            Text(
                friendlyError(conn?.error),
                color = palette.danger,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
