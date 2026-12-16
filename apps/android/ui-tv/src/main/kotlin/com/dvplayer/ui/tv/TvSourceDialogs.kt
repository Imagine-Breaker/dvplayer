package com.dvplayer.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import com.dvplayer.core.SourceConfig
import com.dvplayer.data.SourceState
import com.dvplayer.data.friendlyError
import com.dvplayer.data.sourceKindLabel
import com.dvplayer.data.sourceState
import com.dvplayer.data.sourceSubtitle
import com.dvplayer.design.DvTheme
import com.dvplayer.design.SourceIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 源管理弹层组：类型弹层 → 表单 → 动作菜单 → 删除确认，BACK 按组合层级
 * 从里往外收（表单 / 弹层自己的 BackHandler 先命中）。
 *
 * [scope] 用来发起重连与删除后的整表重连；成功与否都落到 repo 的快照
 * 状态上，源列表 / 设置页 / 首页聚合（sourcesRevision）自动跟着刷。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvSourceManagerDialogs(manager: TvSourceManager, scope: CoroutineScope) {
    val repo = LocalDvRepo.current

    if (manager.kindPicker) {
        TvPickerDialog(
            title = "添加源",
            subtitle = "选择源类型",
            options = TvSourceKinds.ids.map { sourceKindLabel(it) },
            selected = 0,
            onPick = { index ->
                manager.kindPicker = false
                manager.form = TvSourceFormTarget(null, TvSourceKinds.ids[index])
            },
            onDismiss = { manager.kindPicker = false },
        )
    }

    manager.form?.let { target ->
        val initialCfg = target.initial
        TvSourceFormDialog(
            initial = initialCfg,
            presetKind = target.presetKind,
            // 网盘源编辑态的「删除」入口：先收编辑弹层，再开删除确认。
            onDelete = if (initialCfg != null && TvSourceKinds.isCloud(initialCfg.kind)) {
                {
                    manager.form = null
                    manager.openDelete(initialCfg)
                }
            } else {
                null
            },
            onDismiss = { manager.form = null },
        )
    }

    manager.actionsFor?.let { cfg ->
        TvSourceActionSheet(
            cfg = cfg,
            onEdit = { manager.openEdit(cfg) },
            onReconnect = {
                manager.actionsFor = null
                scope.launch { repo.reconnect(cfg.id) }
            },
            onDelete = { manager.openDelete(cfg) },
            onDismiss = { manager.actionsFor = null },
        )
    }

    manager.deleteTarget?.let { cfg ->
        TvConfirmDialog(
            title = "删除源「${cfg.name}」？",
            message = "删除后需要重新添加这个源。",
            confirmText = "删除",
            onConfirm = {
                manager.deleteTarget = null
                repo.removeSource(cfg.id)
                // MediaHub 没有移除接口：整表重连，旧句柄重建（同设置页旧口径）。
                scope.launch { repo.connect() }
            },
            onDismiss = { manager.deleteTarget = null },
        )
    }
}

// ------------------------------------------------------------------ 动作菜单

/**
 * 源卡片 / 源行的 OK 落点：编辑 / 重连 / 删除 / 取消。
 * 初始焦点落「编辑」（第一个非破坏性动作），删除另有二次确认。
 */
@Composable
private fun TvSourceActionSheet(
    cfg: SourceConfig,
    onEdit: () -> Unit,
    onReconnect: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    BackHandler(enabled = true) { onDismiss() }
    val editFocus = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        runCatching { editFocus.requestFocus() }
    }
    val conn = repo.connections[cfg.id]
    val state = sourceState(conn, repo.reconnecting.contains(cfg.id))
    val dot = when (state) {
        SourceState.Connected -> palette.success
        SourceState.Connecting -> palette.warning
        SourceState.Failed -> palette.danger
        SourceState.Idle -> palette.faint
    }
    val statusLabel = when (state) {
        SourceState.Connected -> "已连接"
        SourceState.Connecting -> "连接中"
        SourceState.Failed -> "失败"
        SourceState.Idle -> "未连接"
    }
    DialogShell {
        Column(Modifier.widthIn(max = 380.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceIcon(cfg.kind, 22.dp)
                Spacer(Modifier.width(9.dp))
                Text(
                    cfg.name,
                    color = palette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                sourceSubtitle(cfg.kind, cfg.base, cfg.paths),
                color = palette.faint,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(dot, RoundedCornerShape(99.dp)))
                Spacer(Modifier.width(5.dp))
                Text(statusLabel, color = palette.subtle, fontSize = 12.sp)
                if (state == SourceState.Failed && !conn?.error.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        // 网盘源没有 Cookie 输入框：核心 AUTH_EXPIRED 文案里的
                        // 「粘贴 Cookie」半句在 TV 上是误导，换成指向扫码的口径。
                        if (TvSourceKinds.isCloud(cfg.kind) && cloudAuthExpired(conn?.error)) {
                            "网盘未登录或凭据已失效，请扫码重新登录"
                        } else {
                            friendlyError(conn?.error)
                        },
                        color = palette.danger,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            TvSheetOption(text = "编辑", focusRequester = editFocus, onClick = onEdit)
            TvSheetOption(
                text = if (state == SourceState.Failed) "重试连接" else "重新连接",
                enabled = state != SourceState.Connecting,
                onClick = onReconnect,
            )
            TvSheetOption(text = "删除", color = palette.danger, onClick = onDelete)
            Spacer(Modifier.height(6.dp))
            TvSheetOption(text = "取消", onClick = onDismiss)
        }
    }
}

/** 动作菜单里的一行：玻璃底焦点态，焦点环 2dp 主色（同 TvPickerOption 语言）。 */
@Composable
private fun TvSheetOption(
    text: String,
    onClick: () -> Unit,
    color: Color? = null,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(9.dp)
    Row(
        Modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .background(if (focused) palette.glass else Color.Transparent, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = when {
                color != null -> color
                enabled -> palette.text
                else -> palette.faint
            },
            fontSize = 14.sp,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
