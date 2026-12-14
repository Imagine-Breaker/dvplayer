package com.dvplayer.ui.tv

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.core.DvCore
import com.dvplayer.core.SourceConfig
import com.dvplayer.data.ApkUpdater
import com.dvplayer.data.AppearancePrefs
import com.dvplayer.data.DvRepository
import com.dvplayer.data.PlaybackPrefs
import com.dvplayer.data.UpdateChecker
import com.dvplayer.data.sourceState
import com.dvplayer.data.sourceSubtitle
import com.dvplayer.design.DvAccentPreset
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import com.dvplayer.design.SourceIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TV 设置页：对齐手机侧 SettingsScreen 的内容口径，选 TV 适用子集——
 *
 * - 媒体源：源列表 + 重连 / 删除（添加 / 编辑表单 TV 没做，见交付说明）；
 * - 播放：默认内核（只读）、缓存时长、播放缓冲、HDR10+ 切 Media3、播完自动下一集；
 * - 外观：主题色（TV 恒深色，没有主题深浅；自定义色只给「恢复默认」，
 *   RGB 滑块编辑器是手机侧的）；
 * - 关于：版本 / 核心 / 检查更新（TV 版本线，Target.Tv）。
 *
 * 弹幕（TV 精简会话没有弹幕）、字幕样式（编辑器在 ui-phone）、同步
 * （WebDAV，偏好类在 ui-phone）不进 TV 子集。行为语义与手机一致：
 * 改动落同一份 SharedPreferences，播放设置在下次播放会话生效。
 */
@Composable
fun TvSettingsScreen(
    repo: DvRepository,
    playback: PlaybackPrefs,
    appearance: AppearancePrefs,
) {
    val palette = DvTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.1.0"
    }
    val coreVersion = remember { DvCore.version }

    // ------------------------------------------------------------ 更新检查
    var flow by remember { mutableStateOf<TvUpdateFlow>(TvUpdateFlow.Idle) }
    var updateDialog by remember { mutableStateOf<UpdateChecker.Release?>(null) }

    fun checkUpdate(force: Boolean) {
        if (flow is TvUpdateFlow.Checking || flow is TvUpdateFlow.Downloading) return
        flow = TvUpdateFlow.Checking
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                // 拆包后同一版有多个 APK：传设备 ABI + TV target 让检查挑能装的包。
                UpdateChecker.check(
                    currentVersion = version,
                    abis = Build.SUPPORTED_ABIS.toList(),
                    target = UpdateChecker.Target.Tv,
                    force = force,
                )
            }
            flow = when (result) {
                is UpdateChecker.Result.UpToDate -> TvUpdateFlow.UpToDate(result.current)
                is UpdateChecker.Result.Available -> TvUpdateFlow.Available(result.release)
                UpdateChecker.Result.NoRelease -> TvUpdateFlow.NoRelease
                is UpdateChecker.Result.Failed -> TvUpdateFlow.Failed(result.message)
            }
            // 手动检查才发现新版就弹窗；自动检查只把状态写在行里（同手机侧）。
            if (force && flow is TvUpdateFlow.Available) {
                updateDialog = (flow as TvUpdateFlow.Available).release
            }
        }
    }

    fun downloadAndInstall(release: UpdateChecker.Release) {
        if (flow is TvUpdateFlow.Downloading) return
        // Android 8+ 装 APK 要用户单独授权；没授权先跳授权页，回来再点一次。
        if (!ApkUpdater.canInstall(context)) {
            Toast.makeText(context, "请先允许 DVPlayer 安装未知应用", Toast.LENGTH_LONG).show()
            ApkUpdater.openInstallPermission(context)
            return
        }
        flow = TvUpdateFlow.Downloading(release, 0, release.sizeBytes)
        scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    ApkUpdater.prune(context, release)
                    ApkUpdater.download(context, release) { done, total ->
                        flow = TvUpdateFlow.Downloading(release, done, total)
                    }
                }
                flow = TvUpdateFlow.Available(release)
                updateDialog = null
                ApkUpdater.install(context, apk)
            } catch (err: CancellationException) {
                // 页面销毁 / 重建时协程被取消：下载已停，别弹一个假的「下载失败」。
                throw err
            } catch (err: Exception) {
                flow = TvUpdateFlow.Available(release)
                Toast.makeText(context, err.message ?: "下载失败", Toast.LENGTH_LONG).show()
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { checkUpdate(force = false) }

    // ------------------------------------------------------------ 弹层状态
    var picker by remember { mutableStateOf<TvPickerState?>(null) }
    var deleteTarget by remember { mutableStateOf<SourceConfig?>(null) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 720.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
        ) {
            item {
                Text(
                    "设置",
                    color = palette.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                )
            }

            // ---------------------------------------------------------- 媒体源
            item { TvGroupLabel("媒体源") }
            item {
                TvCardBox {
                    val sources = remember(repo.configs) { repo.configs.sortedBy { it.name } }
                    sources.forEach { cfg ->
                        TvSourceRow(
                            repo = repo,
                            cfg = cfg,
                            onDelete = { deleteTarget = cfg },
                            onReconnect = { scope.launch { repo.reconnect(cfg.id) } },
                        )
                    }
                    if (sources.isEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            Text("还没有源", color = palette.faint, fontSize = 13.sp)
                        }
                    }
                }
            }

            // ---------------------------------------------------------- 播放
            item { TvGroupLabel("播放") }
            item {
                TvCardBox {
                    TvSettingRow(DvGlyph.Media, "默认内核", value = "自动")
                    TvSettingRow(
                        DvGlyph.Clock,
                        "缓存时长",
                        value = PlaybackPrefs.cacheLabel(playback.cacheMinutes),
                        hint = "只预读这些分钟，小片不拉满",
                        onClick = {
                            val minutes = PlaybackPrefs.CacheMinuteOptions
                            picker = TvPickerState(
                                title = "缓存时长",
                                subtitle = "只预读这些分钟，小片不拉满；改完下一次播放生效。",
                                options = minutes.map { PlaybackPrefs.cacheLabel(it) },
                                selected = minutes.indexOf(playback.cacheMinutes),
                                onPick = { picker = null; playback.chooseCacheMinutes(minutes[it]) },
                            )
                        },
                    )
                    TvSettingRow(
                        DvGlyph.Refresh,
                        "播放缓冲",
                        value = PlaybackPrefs.label(playback.bufferSizeMb),
                        hint = "单文件缓存上限，原盘调大",
                        onClick = {
                            val options = PlaybackPrefs.BufferOptions
                            picker = TvPickerState(
                                title = "播放缓冲",
                                subtitle = "单文件缓存上限，原盘调大；改完下一次播放生效。",
                                options = options.map { PlaybackPrefs.label(it) },
                                selected = options.indexOf(playback.bufferSizeMb),
                                onPick = { picker = null; playback.chooseBuffer(options[it]) },
                            )
                        },
                    )
                    TvSettingRow(
                        DvGlyph.CheckCircle,
                        "HDR10+ 切 Media3",
                        hint = "关掉后探测到 HDR10+ 也留在 mpv",
                        trailing = { TvSwitch(playback.hdr10PlusToMedia3) { playback.chooseHdr10PlusToMedia3(it) } },
                    )
                    TvSettingRow(
                        DvGlyph.Play,
                        "播完自动下一集",
                        hint = "一集播完自动切到选集里的下一集",
                        trailing = { TvSwitch(playback.autoNext) { playback.chooseAutoNext(it) } },
                    )
                }
            }

            // ---------------------------------------------------------- 外观
            item { TvGroupLabel("外观") }
            item {
                TvCardBox {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "主题色",
                                color = palette.text,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = appearance.preset?.label
                                    ?: if (appearance.isCustom) "自定义" else DvAccentPreset.Blue.label,
                                color = palette.faint,
                                fontSize = 12.sp,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            DvAccentPreset.entries.forEach { preset ->
                                TvSwatch(
                                    fill = Color(preset.argb),
                                    selected = !appearance.isCustom && appearance.preset == preset,
                                    onClick = { appearance.choosePreset(preset) },
                                )
                            }
                        }
                        if (appearance.isCustom) {
                            Spacer(Modifier.height(12.dp))
                            TvSettingRow(
                                DvGlyph.Settings,
                                "恢复默认主题色",
                                onClick = { appearance.resetAccent() },
                            )
                        }
                    }
                }
            }

            // ---------------------------------------------------------- 关于
            item { TvGroupLabel("关于") }
            item {
                TvCardBox {
                    TvSettingRow(DvGlyph.Star, "版本", value = version)
                    TvSettingRow(DvGlyph.Grid, "核心", value = coreVersion)
                    TvSettingRow(
                        DvGlyph.Refresh,
                        "检查更新",
                        value = flow.rowLabel(),
                        onClick = {
                            when (flow) {
                                is TvUpdateFlow.Available -> updateDialog = (flow as TvUpdateFlow.Available).release
                                is TvUpdateFlow.Checking, is TvUpdateFlow.Downloading -> Unit
                                else -> checkUpdate(force = true)
                            }
                        },
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------ 弹层
    picker?.let { state ->
        TvPickerDialog(
            title = state.title,
            subtitle = state.subtitle,
            options = state.options,
            selected = state.selected,
            onPick = state.onPick,
            onDismiss = { picker = null },
        )
    }
    deleteTarget?.let { cfg ->
        TvConfirmDialog(
            title = "删除源「${cfg.name}」？",
            message = "删除后需要重新添加这个源。",
            confirmText = "删除",
            onConfirm = {
                repo.removeSource(cfg.id)
                deleteTarget = null
                scope.launch { repo.connect() }
            },
            onDismiss = { deleteTarget = null },
        )
    }
    (updateDialog)?.let { release ->
        TvUpdateDialog(
            version = version,
            release = release,
            downloading = flow as? TvUpdateFlow.Downloading,
            onDismiss = { if (flow !is TvUpdateFlow.Downloading) updateDialog = null },
            onDownload = { downloadAndInstall(release) },
        )
    }
}

// ------------------------------------------------------------------ 更新状态

/** 更新检查的界面状态：UpdateChecker.Result 的映射 + 下载进度。 */
private sealed interface TvUpdateFlow {
    data object Idle : TvUpdateFlow
    data object Checking : TvUpdateFlow
    data class UpToDate(val current: String) : TvUpdateFlow
    data object NoRelease : TvUpdateFlow
    data class Failed(val message: String) : TvUpdateFlow
    data class Available(val release: UpdateChecker.Release) : TvUpdateFlow
    data class Downloading(val release: UpdateChecker.Release, val done: Long, val total: Long) : TvUpdateFlow

    /** 「检查更新」行右侧的状态文字。 */
    fun rowLabel(): String = when (this) {
        is Idle -> "检查"
        is Checking -> "正在检查…"
        is UpToDate -> "已是最新 $current"
        NoRelease -> "暂无版本"
        is Failed -> "检查失败"
        is Available -> "发现新版本 ${release.version}"
        is Downloading -> "下载中…"
    }
}

// ------------------------------------------------------------------ 行组件

@Composable
private fun TvGroupLabel(text: String) {
    val palette = DvTheme.palette
    Text(
        text,
        color = palette.faint,
        fontSize = 12.sp,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp, start = 2.dp),
    )
}

@Composable
private fun TvCardBox(content: @Composable () -> Unit) {
    val palette = DvTheme.palette
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface)
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp)),
    ) {
        content()
    }
}

/**
 * 设置行：图标 + 标题（+ 说明）+ 右侧值 / 控件。
 * [onClick] 非空才可聚焦（DPAD OK 触发）；纯展示行不进焦点序。
 */
@Composable
private fun TvSettingRow(
    glyph: DvGlyph,
    label: String,
    value: String? = null,
    hint: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val base = Modifier
        .fillMaxWidth()
        .then(
            if (onClick != null) {
                Modifier
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                    .tvFocusRing(focused, RoundedCornerShape(10.dp))
            } else {
                Modifier
            },
        )
        .padding(horizontal = 12.dp, vertical = 11.dp)
    Row(base, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(palette.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            DvGlyph(glyph, tint = palette.accentInk, sizeDp = 13)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = palette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (hint != null) {
                Text(
                    hint,
                    color = palette.faint,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (value != null) {
            Text(value, color = if (focused) palette.text else palette.faint, fontSize = 13.sp)
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** 源行：品牌图标 + 名称地址 + 状态点 + 动作（重连 / 删除，OK 触发）。 */
@Composable
private fun TvSourceRow(
    repo: DvRepository,
    cfg: SourceConfig,
    onDelete: () -> Unit,
    onReconnect: () -> Unit,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val conn = repo.connections[cfg.id]
    val state = sourceState(conn, repo.reconnecting.contains(cfg.id))
    val dot = when (state) {
        com.dvplayer.data.SourceState.Connected -> palette.success
        com.dvplayer.data.SourceState.Connecting -> palette.warning
        com.dvplayer.data.SourceState.Failed -> palette.danger
        com.dvplayer.data.SourceState.Idle -> palette.faint
    }
    val statusLabel = when (state) {
        com.dvplayer.data.SourceState.Connected -> "已连接"
        com.dvplayer.data.SourceState.Connecting -> "连接中"
        com.dvplayer.data.SourceState.Failed -> "失败"
        com.dvplayer.data.SourceState.Idle -> "未连接"
    }
    // 动作语义同手机侧 SourceRow：失败的源给「删除」，其余给「重连」。
    val (actionLabel, actionColor, action) = when (state) {
        com.dvplayer.data.SourceState.Failed -> Triple("删除", palette.danger, onDelete)
        com.dvplayer.data.SourceState.Connecting -> Triple("…", palette.faint, {})
        else -> Triple("重连", palette.muted, onReconnect)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = action)
            .tvFocusRing(focused, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceIcon(cfg.kind, 24.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                cfg.name,
                color = palette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                sourceSubtitle(cfg.kind, cfg.base, cfg.paths),
                color = palette.faint,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(6.dp).background(dot, RoundedCornerShape(99.dp)))
        Spacer(Modifier.width(5.dp))
        Text(statusLabel, color = palette.subtle, fontSize = 12.sp)
        Spacer(Modifier.width(12.dp))
        Text(actionLabel, color = actionColor, fontSize = 13.sp)
    }
}

/** 主题色色块：选中态内圈白环，焦点态 2dp 主色环（永不隐藏）。 */
@Composable
private fun TvSwatch(fill: Color, selected: Boolean, onClick: () -> Unit) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(fill)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(2.dp, Color.White.copy(alpha = 0.9f), CircleShape),
                )
            }
        }
        if (focused) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .border(2.dp, palette.accent, CircleShape),
            )
        }
    }
}

// ------------------------------------------------------------------ 弹层

/** 档位选择弹层：居中卡片 + 可聚焦选项列表，初始焦点落当前档。 */
private class TvPickerState(
    val title: String,
    val subtitle: String?,
    val options: List<String>,
    val selected: Int,
    val onPick: (Int) -> Unit,
)

@Composable
private fun TvPickerDialog(
    title: String,
    subtitle: String?,
    options: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = DvTheme.palette
    BackHandler(enabled = true) { onDismiss() }
    val selectedFocus = remember(selected) { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        runCatching { selectedFocus.requestFocus() }
    }
    DialogShell {
        Column(Modifier.widthIn(max = 420.dp)) {
            Text(title, color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) {
                Spacer(Modifier.height(6.dp))
                Text(subtitle, color = palette.faint, fontSize = 12.sp)
            }
            Spacer(Modifier.height(14.dp))
            options.forEachIndexed { index, option ->
                TvPickerOption(
                    text = option,
                    selected = index == selected,
                    focusRequester = if (index == selected) selectedFocus else null,
                    onClick = { onPick(index) },
                )
            }
            Spacer(Modifier.height(14.dp))
            TvDialogButton(text = "取消", onClick = onDismiss)
        }
    }
}

@Composable
private fun TvPickerOption(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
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
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(if (focused) palette.glass else Color.Transparent, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (selected) palette.accentInk else palette.text,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            DvGlyph(DvGlyph.Check, tint = palette.accentInk, sizeDp = 13)
        }
    }
}

/** 删除确认弹层：初始焦点落「取消」（破坏性操作不默认选中）。 */
@Composable
private fun TvConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = DvTheme.palette
    BackHandler(enabled = true) { onDismiss() }
    val cancelFocus = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        runCatching { cancelFocus.requestFocus() }
    }
    DialogShell {
        Column(Modifier.widthIn(max = 420.dp)) {
            Text(title, color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(message, color = palette.muted, fontSize = 13.sp)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvDialogButton(
                    text = "取消",
                    focusRequester = cancelFocus,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TvDialogButton(
                    text = confirmText,
                    onClick = onConfirm,
                    color = palette.danger,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 更新弹层：版本号 + 大小 + 说明摘要 + 下载并安装 / 关闭（同手机侧语义）。 */
@Composable
private fun TvUpdateDialog(
    version: String,
    release: UpdateChecker.Release,
    downloading: TvUpdateFlow.Downloading?,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) {
    val palette = DvTheme.palette
    BackHandler(enabled = true) { onDismiss() }
    val notes = release.notes.lineSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .take(6)
        .toList()
    DialogShell {
        Column(Modifier.widthIn(max = 480.dp)) {
            Text(
                if (downloading != null) "正在下载 ${release.version}" else "发现新版本 ${release.version}",
                color = palette.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = buildString {
                    append("当前 $version")
                    if (release.sizeBytes > 0) append(" · 安装包 ${sizeLabel(release.sizeBytes)}")
                },
                color = palette.muted,
                fontSize = 13.sp,
            )
            if (downloading != null && downloading.total > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "${sizeLabel(downloading.done)} / ${sizeLabel(downloading.total)}",
                    color = palette.accentInk,
                    fontSize = 12.sp,
                )
            }
            if (notes.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 150.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    notes.forEach { line ->
                        Text(
                            line,
                            color = palette.faint,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvDialogButton(
                    text = if (downloading != null) "下载中…" else "下载并安装",
                    onClick = onDownload,
                    modifier = Modifier.weight(1f),
                )
                TvDialogButton(
                    text = "关闭",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 弹层外壳：全屏压暗 + 居中卡片。BACK 由各弹层自己的 BackHandler 接。 */
@Composable
private fun DialogShell(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .background(DvTheme.palette.surface, RoundedCornerShape(16.dp))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(20.dp),
        ) {
            content()
        }
    }
}

/** 弹层按钮：玻璃胶囊，焦点环 2dp 主色。 */
@Composable
private fun TvDialogButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color? = null,
    focusRequester: FocusRequester? = null,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(if (focused) palette.glassPill else palette.glass, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 18.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = color ?: palette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.0f MB".format(bytes / (1024.0 * 1024))
    else -> "${bytes / 1024} KB"
}