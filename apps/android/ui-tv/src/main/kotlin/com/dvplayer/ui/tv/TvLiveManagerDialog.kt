package com.dvplayer.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvplayer.core.IptvList
import com.dvplayer.core.IptvSubscription
import com.dvplayer.design.DvTheme
import kotlinx.coroutines.launch

/**
 * 订阅管理弹层：全屏卡片（[DialogShell] + 内部滚动），订阅卡列表 + 「默认
 * 节目单」设置行（[TvLiveStore] 的 activate / refresh / remove / setGlobalEpg，
 * 决策口径同手机侧 IptvScreen 的订阅卡片，删除按 TV 惯例加确认弹层）。
 *
 * 订阅卡：名称 + 地址（打码）/ 使用中勾或「使用」按钮 / 摘要标签（自动刷新
 * 档位、EPG、频道数、分组数、收藏数）/ 最近刷新时间与最近错误 / 动作行
 * （刷新、编辑、删除）。动作执行完经 [onChanged] 让页面重载数据，弹层留场
 * （列表随重组更新）；「编辑」交回页面层打开订阅表单（[onEdit]）。
 *
 * BACK：本弹层先收；内层的删除确认 / 默认节目单输入各自再先收一层
 * （BackHandler 组合更晚先命中）。初始焦点落第一张卡的首个动作按钮。
 */
@Composable
internal fun TvLiveManagerDialog(
    list: IptvList,
    store: TvLiveStore,
    onEdit: (IptvSubscription) -> Unit,
    /** 订阅数据变了（启用 / 刷新 / 删除 / 默认节目单）：页面重载。 */
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = DvTheme.palette
    val scope = rememberCoroutineScope()
    var busyId by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<IptvSubscription?>(null) }
    var globalEpgOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = true) { onDismiss() }

    // 初始焦点落第一张卡的首个动作按钮（同弹层惯例：等组合挂完再要）。
    val firstActionFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        var tries = 0
        while (tries < 8) {
            val ok = runCatching { firstActionFocus.requestFocus() }.isSuccess
            if (ok) break
            tries++
            kotlinx.coroutines.delay(150)
        }
    }

    fun use(sub: IptvSubscription) {
        scope.launch {
            error = runCatching { store.activate(sub.id) }.exceptionOrNull()?.message
            onChanged()
        }
    }

    fun refresh(sub: IptvSubscription) {
        if (busyId != null) return
        busyId = sub.id
        scope.launch {
            error = runCatching { store.refresh(sub.id) }.exceptionOrNull()
                ?.let { "刷新失败：${it.message}" }
            busyId = null
            onChanged()
        }
    }

    DialogShell {
        Column(
            Modifier
                .widthIn(max = 880.dp)
                .heightIn(max = 560.dp),
        ) {
            Text(
                "订阅管理",
                color = palette.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "启用、刷新、编辑或删除直播订阅",
                color = palette.faint,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                list.subscriptions.forEachIndexed { index, sub ->
                    TvLiveSubscriptionCard(
                        sub = sub,
                        busy = busyId == sub.id,
                        firstAction = index == 0,
                        firstActionFocus = firstActionFocus,
                        onUse = { use(sub) },
                        onRefresh = { refresh(sub) },
                        onEdit = { onEdit(sub) },
                        onDelete = { pendingDelete = sub },
                    )
                }
                TvLiveGlobalEpgRow(
                    url = list.globalEpgUrl,
                    onClick = { globalEpgOpen = true },
                )
            }
            error?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(message, color = palette.danger, fontSize = 12.5.sp, maxLines = 2)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TvDialogButton(text = "关闭", onClick = onDismiss)
            }
        }
    }

    // 删除确认（初始焦点落「取消」，源管理同款约定）。
    pendingDelete?.let { sub ->
        TvConfirmDialog(
            title = "删除订阅",
            message = "「${sub.name.ifBlank { "直播订阅" }}」及其频道列表将被移除。",
            confirmText = "删除",
            onConfirm = {
                pendingDelete = null
                scope.launch {
                    error = runCatching { store.remove(sub.id) }.exceptionOrNull()?.message
                    onChanged()
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }

    // 默认节目单（全局 EPG）：订阅与源文件都没填节目单地址时使用。
    if (globalEpgOpen) {
        TvInputDialog(
            title = "设置默认节目单",
            initial = list.globalEpgUrl,
            symbols = true,
            onConfirm = { value ->
                globalEpgOpen = false
                scope.launch {
                    error = runCatching { store.setGlobalEpg(value.trim()) }
                        .exceptionOrNull()?.message
                    onChanged()
                }
            },
            onDismiss = { globalEpgOpen = false },
        )
    }
}

/** 订阅卡片：摘要 + 状态 + 动作行（对齐手机侧 SubscriptionCard 的口径）。 */
@Composable
private fun TvLiveSubscriptionCard(
    sub: IptvSubscription,
    busy: Boolean,
    /** 第一张卡的首个动作按钮接初始焦点。 */
    firstAction: Boolean,
    firstActionFocus: FocusRequester,
    onUse: () -> Unit,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = DvTheme.palette
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceAlt, shape)
            .border(
                if (sub.active) 1.5.dp else 1.dp,
                if (sub.active) palette.accent else palette.divider,
                shape,
            )
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sub.name.ifBlank { "直播订阅" },
                        color = palette.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sub.active) {
                        Text(
                            " · 使用中",
                            color = palette.success,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Text(
                    sub.urlMasked.ifBlank { sub.url },
                    color = palette.muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (!sub.active) {
                TvDialogButton(
                    text = "使用",
                    onClick = onUse,
                    focusRequester = if (firstAction) firstActionFocus else null,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        // 摘要标签行（同手机卡片的 Tag 流，TV 收成一行文本）。
        val tags = buildList {
            if (sub.autoRefresh) add(tvRefreshLabel(sub.refreshMinutes))
            if (sub.epgUrl.isNotEmpty() || sub.tvgUrl.isNotEmpty()) add("EPG")
            add("${sub.channelCount} 个频道")
            add("${sub.groupCount} 个分组")
            if (sub.favoriteCount > 0) add("收藏 ${sub.favoriteCount}")
        }.joinToString(" · ")
        Text(tags, color = palette.faint, fontSize = 11.sp)
        Text(
            "最近刷新 ${tvLiveTimeLabel(sub.lastRefreshMs)}",
            color = palette.faint,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (sub.lastStatus == "error" && sub.lastError.isNotEmpty()) {
            Text(
                sub.lastError,
                color = palette.danger,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvDialogButton(
                text = if (busy) "刷新中…" else "刷新",
                onClick = onRefresh,
                focusRequester = if (firstAction && sub.active) firstActionFocus else null,
            )
            TvDialogButton(text = "编辑", onClick = onEdit)
            Spacer(Modifier.weight(1f))
            TvDialogButton(
                text = "删除",
                color = palette.danger,
                onClick = onDelete,
            )
        }
    }
}

/** 「默认节目单」设置行：当前值回显 + OK 进输入弹层（setGlobalEpg）。 */
@Composable
private fun TvLiveGlobalEpgRow(url: String, onClick: () -> Unit) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(if (focused) palette.glass else palette.surfaceAlt, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "默认节目单",
                color = palette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                "订阅与源文件都没填节目单地址时使用；支持 XMLTV 与 DIYP。",
                color = palette.faint,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            url.ifBlank { "未设置" },
            color = if (url.isBlank()) palette.faint else palette.muted,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 260.dp),
        )
    }
}