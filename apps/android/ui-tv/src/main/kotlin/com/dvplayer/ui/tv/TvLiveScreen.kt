package com.dvplayer.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvplayer.core.IptvChannel
import com.dvplayer.core.IptvChannels
import com.dvplayer.core.IptvList
import com.dvplayer.core.IptvProgramme
import com.dvplayer.core.IptvSubscription
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TV 端直播页：订阅中心 + 频道列表。
 *
 * 结构对齐手机侧 IptvScreen（手机是语义基准）：顶部操作行（当前订阅摘要 /
 * 搜索 / 仅收藏 / 订阅管理 / 添加）、分组 chips 行、频道 [LazyColumn]。
 * 订阅与频道的读写全走 [TvLiveStore] 接缝（真实实现包
 * [com.dvplayer.core.IptvCore]，测试注入种子数据替身）；保存 / 刷新 /
 * 收藏后的列表重载、进页 refreshDue 补刷、EPG / 延迟批量口径（前 50 /
 * 前 24）都同手机。
 *
 * 行整体聚焦、行内不设次级焦点块：OK 起播——先经核心解析起播计划（直链 +
 * 订阅请求头 / 代理），再经 [onPlayLive] 交宿主拉起直链播放（同手机
 * onPlay 口径，路由在 app-tv 的 MainActivity）；收藏走行 MENU 键动作——
 * 菜单键在别处是开合抽屉，这里经 [rowMenuAction] 槽位把「有频道行聚焦」
 * 时的菜单键改路由成收藏（无行聚焦或弹层开着时仍是抽屉语义，路由在
 * TvRoot）。
 *
 * 焦点序：进页首焦点落频道列表第一行（无订阅时空态落「添加订阅」按钮）；
 * 顶部操作行 → 分组 chips 行 → 频道列表。编辑订阅复用
 * [TvLiveFormDialog]（initial 参数），订阅管理弹层见 [TvLiveManagerDialog]。
 */
@Composable
internal fun TvLiveScreen(
    store: TvLiveStore,
    /** 频道行 MENU 键动作槽位：非空时菜单键做该行的动作（收藏），空时回抽屉语义。 */
    rowMenuAction: MutableState<(() -> Unit)?> = remember { mutableStateOf(null) },
    /**
     * 频道行 OK 起播：核心解析出的直链 + 标题 + 请求头 JSON
     * （`[{"name":…,"value":…}]`，同手机 extras 约定）+ 代理，交宿主拉
     * 起直链播放。默认空操作（测试只验列表交互时可忽略）。
     */
    onPlayLive: (url: String, title: String, headersJson: String, proxy: String) -> Unit =
        { _, _, _, _ -> },
) {
    val palette = DvTheme.palette
    val scope = rememberCoroutineScope()

    var list by remember { mutableStateOf<IptvList?>(null) }
    var channels by remember { mutableStateOf<IptvChannels?>(null) }
    var group by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var epg by remember { mutableStateOf<Map<String, List<IptvProgramme>>>(emptyMap()) }
    var latency by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var epgFor by remember { mutableStateOf("") }

    // 弹层状态：添加 / 编辑表单、订阅管理、搜索输入。
    var formOpen by remember { mutableStateOf(false) }
    var formEditing by remember { mutableStateOf<IptvSubscription?>(null) }
    var managerOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }

    val active = list?.let { view ->
        view.subscriptions.firstOrNull { it.id == view.activeId }
            ?: view.subscriptions.firstOrNull()
    }

    // ------------------------------------------------------------ 数据装载

    fun loadEpg(target: IptvSubscription, view: IptvChannels) {
        // 同手机口径：hidePreview 时预览行与延迟值都不显示，两项批量调用都省。
        if (target.hidePreview) return
        val ids = view.channels.take(tvLiveEpgLimit).map { it.id }
        if (ids.isEmpty()) return
        scope.launch {
            try {
                val result = store.epg(target.id, ids)
                if (result.isNotEmpty()) epg = epg + result
            } catch (_: Exception) {
            }
            if (target.hideLatency) return@launch
            try {
                val result = store.probe(
                    target.id,
                    view.channels.take(tvLiveProbeLimit).map { it.id },
                )
                if (result.isNotEmpty()) latency = latency + result
            } catch (_: Exception) {
            }
        }
    }

    suspend fun loadChannels(target: IptvSubscription) {
        try {
            val fresh = store.channels(
                target.id,
                if (target.hideGroups) "" else group,
                query,
                favoritesOnly,
            )
            channels = fresh
            // EPG / 延迟按订阅取一轮（同手机：换订阅才重取，切分组不重取）。
            if (epgFor != target.id) {
                epgFor = target.id
                loadEpg(target, fresh)
            }
        } catch (err: Exception) {
            error = err.message ?: "频道加载失败"
        }
    }

    suspend fun reload() {
        try {
            val fresh = store.list()
            list = fresh
            error = null
            if (channels == null) {
                val target = fresh.subscriptions.firstOrNull { it.id == fresh.activeId }
                    ?: fresh.subscriptions.firstOrNull()
                if (target != null && target.channelCount > 0) loadChannels(target)
            }
        } catch (err: Exception) {
            error = err.message ?: "直播数据加载失败"
        }
    }

    // 进页装载 + 自动刷新到期补一轮（同手机：后台补刷，不挡首屏）。
    LaunchedEffect(Unit) {
        reload()
        try {
            val due = store.refreshDue()
            if (due.isNotEmpty()) {
                channels = null
                reload()
            }
        } catch (_: Exception) {
        }
    }
    LaunchedEffect(list?.activeId, group, favoritesOnly) {
        val target = list?.subscriptions?.firstOrNull { it.id == list?.activeId }
            ?: list?.subscriptions?.firstOrNull()
        if (target != null && target.channelCount > 0) loadChannels(target)
    }
    // 搜索词防抖（同手机 280ms；搜索词确认后走同一条装载路径收窄列表）。
    LaunchedEffect(query) {
        delay(tvLiveQueryDebounceMs)
        val target = list?.subscriptions?.firstOrNull { it.id == list?.activeId }
            ?: list?.subscriptions?.firstOrNull()
        if (target != null && target.channelCount > 0) loadChannels(target)
    }

    // ------------------------------------------------------------ 动作

    fun toggleFavorite(target: IptvSubscription, channel: IptvChannel) {
        scope.launch {
            try {
                store.favorite(target.id, channel.id, !channel.favorite)
            } catch (err: Exception) {
                error = err.message ?: "收藏操作失败"
            }
            // 频道重取：星标与「仅收藏」口径立即对上（订阅摘要的收藏数
            // 随 reload 一起更新）。
            channels = null
            reload()
        }
    }

    // 频道行 OK 起播（同手机 onPlay 口径）：核心把订阅配置折算成直链 +
    // 请求头 / 代理，序列化成手机同款 extras 形状交宿主拉起播放。
    fun playChannel(target: IptvSubscription, channel: IptvChannel) {
        scope.launch {
            try {
                val plan = store.play(target.id, channel.id)
                val headers = org.json.JSONArray().apply {
                    plan.headers.forEach { header ->
                        put(
                            org.json.JSONObject()
                                .put("name", header.name)
                                .put("value", header.value),
                        )
                    }
                }.toString()
                onPlayLive(plan.url, plan.title, headers, plan.proxy)
            } catch (err: Exception) {
                error = "播放失败：${err.message ?: "未知错误"}"
            }
        }
    }

    // 弹层开着时菜单键不做行内动作（弹层内先收弹层是 BACK 的语义，菜单键
    // 保持抽屉开合的既有行为）。
    val anyDialogOpen = formOpen || formEditing != null || managerOpen || searchOpen
    var menuChannelId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(menuChannelId, anyDialogOpen) {
        val id = menuChannelId
        rowMenuAction.value = if (id != null && !anyDialogOpen) {
            {
                val target = active
                val channel = channels?.channels?.firstOrNull { it.id == id }
                if (target != null && channel != null) toggleFavorite(target, channel)
            }
        } else {
            null
        }
    }
    // 离页（切页签）清掉行动作槽位，菜单键回抽屉语义。
    DisposableEffect(Unit) {
        onDispose { rowMenuAction.value = null }
    }

    // 表单保存（新增 / 编辑共用）：save（+ 可选刷新）后清频道快照重载——
    // 订阅换了，频道 / EPG / 延迟全部作废。抛错沿 [TvLiveFormDialog] 的
    // onSave 契约回传，弹层内联显示并留在原处。
    suspend fun persistForm(subscription: IptvSubscription, refresh: Boolean) {
        store.save(subscription, refresh)
        formOpen = false
        formEditing = null
        epg = emptyMap()
        latency = emptyMap()
        epgFor = ""
        channels = null
        reload()
    }

    // ------------------------------------------------------------ 初始焦点

    // 空态焦点落「添加订阅」；整页焦点落频道列表第一行。首帧焦点节点可能
    // 还没挂进焦点系统（requestFocus 落空或「成功但落空」，同 TvHome 初始
    // 焦点一类问题），重试几轮；用户按过方向键接管后不再抢环。
    val hasChannels = !channels?.channels.isNullOrEmpty()
    val addButtonFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    var firstRowFocused by remember { mutableStateOf(false) }
    var userNavigated by remember { mutableStateOf(false) }
    LaunchedEffect(list != null, hasChannels) {
        if (list != null && !hasChannels) {
            var tries = 0
            while (tries < 8 && !userNavigated) {
                runCatching { addButtonFocus.requestFocus() }
                tries++
                delay(150)
            }
        }
    }
    LaunchedEffect(channels?.channels?.firstOrNull()?.id) {
        if (hasChannels && !firstRowFocused && !userNavigated) {
            var tries = 0
            while (tries < 8 && !firstRowFocused && !userNavigated) {
                runCatching { firstRowFocus.requestFocus() }
                tries++
                delay(150)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (
                    event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionUp || event.key == Key.DirectionDown ||
                        event.key == Key.DirectionLeft || event.key == Key.DirectionRight)
                ) {
                    userNavigated = true
                }
                false
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            val subscriptions = list?.subscriptions
            // 顶部操作行：有订阅才出（空态里「添加订阅」按钮独占，不放
            // 重复入口——同手机侧口径）。
            if (!subscriptions.isNullOrEmpty()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            active?.name?.ifBlank { "直播订阅" } ?: "直播",
                            color = palette.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val summary = when {
                            channels != null ->
                                "当前 ${channels?.total ?: 0} 个频道" +
                                    if (query.isNotEmpty()) " · 搜索「$query」" else ""
                            active != null ->
                                "${active.channelCount} 个频道 · ${active.groupCount} 个分组"
                            else -> ""
                        }
                        Text(
                            summary,
                            color = palette.faint,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TvDialogButton(text = "搜索", onClick = { searchOpen = true })
                    Spacer(Modifier.width(10.dp))
                    TvPill(
                        text = "仅收藏",
                        selected = favoritesOnly,
                        badge = active?.favoriteCount?.takeIf { it > 0 },
                        onClick = { favoritesOnly = !favoritesOnly },
                    )
                    Spacer(Modifier.width(10.dp))
                    TvDialogButton(text = "订阅", onClick = { managerOpen = true })
                    Spacer(Modifier.width(10.dp))
                    TvDialogButton(text = "添加订阅", onClick = { formOpen = true })
                }
                Spacer(Modifier.height(12.dp))
            }

            error?.let { message ->
                Text(
                    message,
                    color = palette.danger,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
                Spacer(Modifier.height(10.dp))
            }

            when {
                // ------------------------------------------------------ 空态
                list != null && subscriptions.isNullOrEmpty() -> Column(
                    Modifier
                        .fillMaxSize()
                        .padding(top = 60.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    DvGlyph(DvGlyph.Live, tint = palette.faint, sizeDp = 30)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "还没有直播订阅",
                        color = palette.muted,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "添加直播订阅后，在这里浏览频道并播放。",
                        color = palette.faint,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(22.dp))
                    TvDialogButton(
                        text = "添加订阅",
                        focusRequester = addButtonFocus,
                        onClick = { formOpen = true },
                    )
                }

                list == null -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (error != null) "直播数据加载失败，返回重进可重试。"
                        else "正在加载订阅…",
                        color = palette.muted,
                        fontSize = 14.sp,
                    )
                }

                // --------------------------------------------- 有订阅、无频道
                active != null && active.channelCount <= 0 -> Column(
                    Modifier
                        .fillMaxSize()
                        .padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    DvGlyph(DvGlyph.Live, tint = palette.faint, sizeDp = 30)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (active.lastStatus == "error" && active.lastError.isNotEmpty()) {
                            "订阅还没有频道：${active.lastError}"
                        } else {
                            "还没有频道。打开「订阅」刷新一次即可拉取。"
                        },
                        color = palette.muted,
                        fontSize = 14.sp,
                    )
                }

                // ------------------------------------------------------ 整页
                else -> {
                    val target = active!!
                    val rows = channels?.channels.orEmpty()
                    // 分组 chips：全部 + 各分组（含计数）；订阅关了分组显示
                    // 时整行不出（同手机）。
                    if (!target.hideGroups) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                TvPill(
                                    text = "全部",
                                    selected = group.isEmpty(),
                                    onClick = { group = "" },
                                )
                            }
                            items(channels?.groups.orEmpty()) { g ->
                                TvPill(
                                    text = g.name,
                                    selected = group == g.name,
                                    badge = g.count,
                                    onClick = { group = g.name },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (rows.isEmpty()) {
                        Text(
                            if (query.isEmpty() && !favoritesOnly) "这个分组没有频道。"
                            else "没有匹配的频道。",
                            color = palette.faint,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 24.dp),
                        )
                    } else {
                        val nowMs = System.currentTimeMillis()
                        LazyColumn(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(rows, key = { it.id }) { channel ->
                                TvLiveChannelRow(
                                    model = TvLiveChannelRowModel(
                                        channel = channel,
                                        programme = epg[channel.id],
                                        latencyMs = latency[channel.id],
                                    ),
                                    sub = target,
                                    nowMs = nowMs,
                                    focusRequester =
                                        if (rows.firstOrNull()?.id == channel.id) firstRowFocus
                                        else null,
                                    onFocusChanged = { focused ->
                                        if (focused) {
                                            menuChannelId = channel.id
                                            firstRowFocused = true
                                        } else if (menuChannelId == channel.id) {
                                            menuChannelId = null
                                        }
                                    },
                                    onClick = { playChannel(target, channel) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------------ 弹层

        if (formOpen) {
            TvLiveFormDialog(
                onDismiss = { formOpen = false },
                onSave = { subscription, refresh -> persistForm(subscription, refresh) },
            )
        }
        formEditing?.let { draft ->
            TvLiveFormDialog(
                initial = draft,
                onDismiss = { formEditing = null },
                onSave = { subscription, refresh -> persistForm(subscription, refresh) },
            )
        }
        if (managerOpen) {
            list?.let { current ->
                TvLiveManagerDialog(
                    list = current,
                    store = store,
                    onEdit = { sub -> formEditing = sub },
                    onChanged = {
                        // 订阅数据变了（启用 / 刷新 / 删除 / 默认节目单）：
                        // 频道快照与弹层里的订阅列表一起重载。
                        epg = emptyMap()
                        latency = emptyMap()
                        epgFor = ""
                        channels = null
                        scope.launch { reload() }
                    },
                    onDismiss = { managerOpen = false },
                )
            }
        }
        if (searchOpen) {
            TvInputDialog(
                title = "搜索频道",
                initial = query,
                chinese = true,
                onConfirm = { value ->
                    query = value.trim()
                    searchOpen = false
                },
                onDismiss = { searchOpen = false },
            )
        }
    }
}

/**
 * 频道行（对齐手机 ChannelRowView）：台标（hideLogo 关）/ 频道号 / 名称 /
 * 分组标签（hideGroups 关）/ EPG 预览行（hidePreview 关）/ 延迟值
 * （hideLatency 关）/ 收藏星（只读展示，操作走行 MENU 键）。
 *
 * 行整体聚焦、焦点环 2dp 主色；OK（click）起播交 [onClick]（宿主解析
 * 直链后拉起播放页），收藏仍走行 MENU 键动作。
 */
@Composable
private fun TvLiveChannelRow(
    model: TvLiveChannelRowModel,
    sub: IptvSubscription,
    nowMs: Long,
    focusRequester: FocusRequester? = null,
    onFocusChanged: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val palette = DvTheme.palette
    val channel = model.channel
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .fillMaxWidth()
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            // 行仍是稳定焦点单元（初始焦点重试、Robolectric 聚焦都靠它）；
            // OK（DPAD 中心 / ENTER）经 preview 直接落 onClick——叠了
            // focusable 后键事件会被它吃掉、clickable 的键 click 不触发
            // （真机实测），preview 在焦点消费之前拦截，两条路都保住。
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(if (focused) palette.glass else Color.Transparent, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!sub.hideLogo) {
            Box(
                Modifier
                    .size(34.dp)
                    .background(palette.surfaceAlt, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                // 台标直连下载（[TvLiveLogo]，手机同款口径；repo 位图走
                // hub 的源 id 路由，解析不了订阅源里的外链地址）。
                TvLiveLogo(channel.logo)
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val number = channel.number
                if (!number.isNullOrEmpty()) {
                    Text(
                        number,
                        color = palette.faint,
                        fontSize = 11.sp,
                        modifier = Modifier.width(30.dp),
                    )
                }
                Text(
                    channel.name,
                    color = palette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val group = channel.groups.firstOrNull()?.takeIf { it.isNotEmpty() && it != "未分组" }
                if (!sub.hideGroups && group != null) {
                    Text(
                        group,
                        color = palette.faint,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .background(palette.surfaceAlt, RoundedCornerShape(99.dp))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            if (!sub.hidePreview) {
                val line = tvLivePreviewLine(model.programme, nowMs, System.currentTimeMillis())
                if (line != null) {
                    Text(
                        line,
                        color = palette.muted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        val latencyMs = model.latencyMs
        if (!sub.hideLatency && latencyMs != null) {
            Text(
                "$latencyMs ms",
                color = when (tvLiveLatencyTone(latencyMs)) {
                    TvLiveLatencyTone.Fast -> palette.success
                    TvLiveLatencyTone.Slow -> palette.danger
                    TvLiveLatencyTone.Normal -> palette.muted
                },
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        DvGlyph(
            if (channel.favorite) DvGlyph.StarFilled else DvGlyph.StarOutline,
            tint = if (channel.favorite) palette.accent else palette.faint,
            sizeDp = 16,
        )
    }
}