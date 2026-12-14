package com.dvplayer.ui.tv

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvplayer.core.SourceConfig
import com.dvplayer.data.SourceAddress
import com.dvplayer.data.SourceState
import com.dvplayer.data.friendlyError
import com.dvplayer.data.lockedSourceKind
import com.dvplayer.data.sourceKindLabel
import com.dvplayer.data.sourceState
import com.dvplayer.data.sourceSubtitle
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import com.dvplayer.design.SourceIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/**
 * TV 源管理：添加 / 编辑表单、源动作菜单、删除确认与类型弹层。
 *
 * 口径对齐手机侧 AddSourceSheet（字段、校验、按钮文案、错误文案都走
 * :data 的同一套 [SourceAddress] / [friendlyError]），交互按 TV 的 DPAD
 * 约定重做：所有输入走 [TvKeyboard]（不拉 IME）、焦点环 2dp 主色永不隐藏、
 * 弹层 BACK 先收自己再收外层。
 *
 * 类型是手机侧 SourceKindCatalog 的 TV 子集：Plex 授权登录、网盘扫码在
 * TV 上做不了（没浏览器 / 没法扫码），IPTV 没有 TV 屏；Plex 在 TV 降级为
 * 手填地址 + 令牌。SMB / NFS / WebDAV 三端都还没有挂载流程。
 */

/** TV 可添加的源类型；id 与核心适配器 / [SourceConfig.kind] 一致。 */
internal object TvSourceKinds {
    /** 弹层里的顺序：媒体服务器在前、本地文件夹在后。 */
    val ids = listOf("fnos", "emby", "jellyfin", "plex", "local", "strm")

    fun isLocal(kind: String): Boolean = kind == "local" || kind == "strm"

    /** 名称可留空：登录后核心会回报服务器真名（同手机侧 usesServerName）。 */
    fun usesServerName(kind: String): Boolean =
        kind == "plex" || kind == "emby" || kind == "jellyfin"
}

/** 表单里一个可编辑字段：决定键盘符号层、中文层、掩码与提交时的过滤。 */
internal enum class TvSourceField(
    val label: String,
    val secret: Boolean = false,
    /** 端口只要数字，不开符号层，少按一个键。 */
    val symbols: Boolean = true,
    /** 中文字段开屏上拼音候选层：源名称要能输中文，地址 / 账号类保持英文键盘。 */
    val chinese: Boolean = false,
) {
    Name("名称", chinese = true),
    Dir("目录"),
    Host("服务器地址"),
    Port("端口", symbols = false),
    User("用户名"),
    Password("密码", secret = true),
    Proxy("HTTP 代理（可选）"),
}

// ------------------------------------------------------------------ 本地源口径

/**
 * TV 端本地源可读目录：应用私有目录一定可用；外部私有目录只在设备有
 * 共享存储时存在。表单里作为提示与快速填入项——TV 沙箱读不到手机侧
 * 路径，填了也连不上，不如把能用的直接给出来。
 */
fun tvReadableDirs(context: Context): List<String> = buildList {
    add(context.filesDir.absolutePath)
    context.getExternalFilesDir(null)?.absolutePath?.let { add(it) }
}.distinct()

/**
 * 本地目录的保存前校验：null = 可用，否则一句说清缘由的报错。
 *
 * TV 上本地源能不能用只取决于应用进程读不读得到这个路径（核心在进程内
 * 直接扫文件系统）：不存在 / 无权限都在保存时就拦住并说明原因，不做
 * 「保存了再连失败」的假失败。文案里的「可读目录」指 [tvReadableDirs]。
 */
fun checkLocalDir(path: String): String? {
    val text = path.trim()
    if (text.isEmpty()) return "目录不能为空"
    if (!text.startsWith("/")) return "目录需为以 / 开头的绝对路径"
    val file = File(text)
    if (!file.exists()) {
        return "目录不存在：TV 端只能读应用私有目录与共享存储（见下方可读目录）"
    }
    if (!file.isDirectory || file.listFiles() == null) {
        return "目录不可读：TV 端只能读应用私有目录与共享存储"
    }
    return null
}

// ------------------------------------------------------------------ 表单目标与弹层组

/**
 * 本次提交该用的源 id：[savedId] 是本轮弹层会话里已落盘过的 id——
 * 测连失败留在弹层改完再提交时复用它，addSource 的 upsert 变更新，
 * 不会重复加出一条同配置的新源；[initialId] 是编辑目标的 id；
 * 两者都没有才是新增，生成新 id。
 */
internal fun submitSourceId(savedId: String?, initialId: String?): String =
    savedId ?: initialId ?: "s-" + UUID.randomUUID().toString().take(8)

/** 表单弹层的目标：[initial] 为空是新增，[presetKind] 是类型弹层选中的类型。 */
class TvSourceFormTarget(val initial: SourceConfig?, val presetKind: String?)

/**
 * 源管理弹层组的持有状态：类型弹层 / 表单 / 动作菜单 / 删除确认四件事。
 * 源列表页与设置页各 remember 一份，弹层本体由 [TvSourceManagerDialogs] 渲染。
 */
class TvSourceManager {
    // 弹层开关由本文件的 TvSourceManagerDialogs 直接读写（同一套状态机）。
    var kindPicker by mutableStateOf(false)
    var form by mutableStateOf<TvSourceFormTarget?>(null)
    var actionsFor by mutableStateOf<SourceConfig?>(null)
    var deleteTarget by mutableStateOf<SourceConfig?>(null)

    fun openAdd() {
        kindPicker = true
    }

    fun openEdit(cfg: SourceConfig) {
        actionsFor = null
        form = TvSourceFormTarget(cfg, null)
    }

    fun openActions(cfg: SourceConfig) {
        actionsFor = cfg
    }

    fun openDelete(cfg: SourceConfig) {
        actionsFor = null
        deleteTarget = cfg
    }

    fun closeAll() {
        kindPicker = false
        form = null
        actionsFor = null
        deleteTarget = null
    }
}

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
        TvSourceFormDialog(
            initial = target.initial,
            presetKind = target.presetKind,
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
                        friendlyError(conn?.error),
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

// ------------------------------------------------------------------ 添加 / 编辑表单

/**
 * 添加 / 编辑源表单：居中卡片，字段竖排滚动，OK 逐字段进 [TvKeyboard]。
 *
 * 提交 = 校验 → 落盘（[com.dvplayer.data.DvRepository.addSource]）→ 当场
 * 测连（[com.dvplayer.data.DvRepository.reconnect]，同手机侧「添加并连接」
 * 的语义）：连上直接收弹层，源列表的状态点 / 库指标 / 延迟已经刷好；连不上
 * 留在弹层里给出人话错误，改完可再提交。编辑时密码留空 = 不改密码。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvSourceFormDialog(
    initial: SourceConfig?,
    presetKind: String?,
    onDismiss: () -> Unit,
) {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val editing = initial != null
    // 旧配置里飞牛可能写成 `feiniu`，表单里统一归到 `fnos` 这一档（同手机侧）。
    val startingKind = if (initial != null) {
        val raw = initial.kind
        if (raw.equals("feiniu", true)) "fnos" else raw.lowercase()
    } else {
        presetKind ?: "emby"
    }

    var kind by remember { mutableStateOf(startingKind) }
    var name by remember {
        mutableStateOf(
            initial?.name
                ?: if (TvSourceKinds.isLocal(startingKind)) sourceKindLabel(startingKind) else "",
        )
    }
    val initialParts = remember { SourceAddress.parse(initial?.base.orEmpty()) }
    var scheme by remember { mutableStateOf(initialParts?.scheme ?: "http") }
    var host by remember { mutableStateOf(initialParts?.host.orEmpty()) }
    var portText by remember { mutableStateOf(initialParts?.port?.toString().orEmpty()) }
    var userName by remember { mutableStateOf(initial?.username.orEmpty()) }
    var pass by remember { mutableStateOf("") }
    var proxy by remember { mutableStateOf(initial?.proxy.orEmpty()) }
    var allowSelfSigned by remember { mutableStateOf(initial?.allowSelfSigned ?: true) }
    var localDir by remember { mutableStateOf(initial?.base.orEmpty()) }
    var onlineScrape by remember { mutableStateOf(initial?.onlineScrape ?: false) }

    // 键盘编辑态：非空时卡片整体换成「字段预览 + 键盘」。
    var editingField by remember { mutableStateOf<TvSourceField?>(null) }
    var draft by remember { mutableStateOf("") }
    // 目录浏览器（本地源「选择文件夹」的主路径），叠在表单弹层上。
    var browsingDirs by remember { mutableStateOf(false) }
    // 键盘收起后把焦点还给哪个字段行；弹层刚打开时是第一个字段。
    var pendingFocus by remember { mutableStateOf<TvSourceField?>(null) }
    val fieldFocus = remember { mutableStateMapOf<TvSourceField, FocusRequester>() }
    fun focusFor(field: TvSourceField): FocusRequester =
        fieldFocus.getOrPut(field) { FocusRequester() }

    var testing by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    // 本次弹层会话已落盘的源 id：测连失败再提交时复用（见 [submitSourceId]）。
    var savedId by remember { mutableStateOf<String?>(null) }

    val isLocal = TvSourceKinds.isLocal(kind)
    val usesServerName = TvSourceKinds.usesServerName(kind)
    val readableDirs = remember(context) { tvReadableDirs(context) }

    // 校验口径与手机侧一致：地址走 SourceAddress.validate（同一套文案），
    // 本地目录走 TV 的可读性校验（checkLocalDir）。
    val addressError = if (isLocal) null else SourceAddress.validate(host, portText)
    val nameError = if (name.isNotBlank() || usesServerName) null else "名称不能为空"
    val submitError = if (isLocal) {
        checkLocalDir(localDir) ?: nameError
    } else {
        addressError ?: nameError
    }

    // 初始焦点落第一个字段（编辑与新增的字段序不同）。
    val firstField = if (isLocal) TvSourceField.Dir else TvSourceField.Name
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // 字段行要等这一轮组合挂完才能 requestFocus，下一轮再要。
        pendingFocus = firstField
    }

    fun openField(field: TvSourceField) {
        if (testing) return
        draft = when (field) {
            TvSourceField.Name -> name
            TvSourceField.Dir -> localDir
            TvSourceField.Host -> host
            TvSourceField.Port -> portText
            TvSourceField.User -> userName
            TvSourceField.Password -> ""
            TvSourceField.Proxy -> proxy
        }
        editingField = field
        formError = null
    }

    fun commitField() {
        val field = editingField ?: return
        when (field) {
            TvSourceField.Name -> name = draft
            TvSourceField.Dir -> localDir = draft.trim()
            TvSourceField.Host -> host = draft
            TvSourceField.Port -> portText = draft.filter(Char::isDigit)
            TvSourceField.User -> userName = draft
            TvSourceField.Password -> pass = draft
            TvSourceField.Proxy -> proxy = draft
        }
        pendingFocus = field
        editingField = null
    }

    fun submit() {
        if (testing) return
        val error = submitError
        if (error != null) {
            formError = error
            return
        }
        val savedKind = lockedSourceKind(initial, kind)
        val savedLocal = TvSourceKinds.isLocal(savedKind)
        // 测连失败后再提交时复用上次落盘的 id（见 [submitSourceId]），
        // upsert 变更新不重复加源。
        val id = submitSourceId(savedId, initial?.id)
        val base = if (savedLocal) {
            localDir.trim()
        } else {
            SourceAddress.compose(
                scheme = scheme,
                host = host,
                portText = portText,
                // 新建时端口留空按类型补默认端口；编辑不补，免得把老配置
                //（80 / 443 反代）改成别的端口（同手机侧）。
                fallbackPort = if (editing) null else SourceAddress.defaultPort(savedKind),
            )
        }
        val saved = SourceConfig(
            id = id,
            name = name.trim(),
            kind = savedKind,
            base = base,
            // paths / credential / account 与 lines 同口径：编辑时原样保留
            // 手机侧写进来的数据，TV 表单不碰它们；新增为空。
            paths = initial?.paths.orEmpty(),
            username = userName.trim(),
            // 编辑时留空 = 沿用旧密码，而不是把密码清空（同手机侧）。
            password = if (editing && pass.isEmpty()) initial!!.password else pass,
            dataDir = initial?.dataDir.orEmpty(),
            proxy = proxy.trim(),
            allowSelfSigned = allowSelfSigned,
            // TV 表单不做备用线路：编辑时原样保留已有线路（只剔掉与新
            // base 重复的），新增为空。
            lines = if (savedLocal) emptyList() else initial?.lines.orEmpty().filter { it != base },
            lineNames = if (savedLocal) emptyMap() else initial?.lineNames.orEmpty(),
            onlineScrape = savedKind == "strm" && onlineScrape,
            credential = initial?.credential.orEmpty(),
            account = initial?.account.orEmpty(),
        )
        // 先落盘再测连：Keystore / 写入失败时弹层留在原处、说明原因。
        val failure = runCatching { repo.addSource(saved) }.exceptionOrNull()
        if (failure != null) {
            formError = "保存源失败：${failure.message ?: "请重试"}"
            return
        }
        // 落盘成功：记住 id。测连失败留在弹层再提交时 upsert 同一 id。
        savedId = id
        formError = null
        testing = true
        scope.launch {
            repo.reconnect(saved.id)
            val conn = repo.connections[saved.id]
            testing = false
            if (conn?.ok == true) {
                onDismiss()
            } else {
                // 不做假失败：源已落盘，连接结果如实回报，改完可再提交。
                formError = "已保存，但连接失败：" + friendlyError(conn?.error)
            }
        }
    }

    // BACK：键盘开着先收键盘；测试连接中不撤（reconnect 绑在弹层的 scope 上）。
    BackHandler(enabled = !testing) {
        when {
            editingField != null -> {
                pendingFocus = editingField
                editingField = null
            }
            else -> onDismiss()
        }
    }

    DialogShell {
        val field = editingField
        if (field == null) {
            // ------------------------------------------------------------ 表单
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .heightIn(max = 470.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            (if (editing) "编辑 " else "添加 ") + sourceKindLabel(kind),
                            color = palette.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            when {
                                editing -> "只改要改的，密码留空表示不修改"
                                isLocal -> "本地目录直接读文件系统，不需要账号"
                                kind == "plex" -> "填 Plex 服务器地址与令牌"
                                else -> "填服务器地址和账号"
                            },
                            color = palette.faint,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (editing) {
                        // 编辑时类型锁定（同手机侧 lockedSourceKind 的口径）。
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "类型",
                                color = palette.muted,
                                fontSize = 13.sp,
                                modifier = Modifier.width(118.dp),
                            )
                            Text(
                                sourceKindLabel(kind),
                                color = palette.text,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    if (isLocal) {
                        TvFormRow(
                            label = TvSourceField.Name.label,
                            value = name,
                            placeholder = "名称",
                            focusRequester = focusFor(TvSourceField.Name),
                            focused = pendingFocus == TvSourceField.Name && editingField == null,
                            onClick = { openField(TvSourceField.Name) },
                        )
                        TvFormRow(
                            label = "目录",
                            value = localDir,
                            placeholder = "点按浏览选择文件夹",
                            focusRequester = focusFor(TvSourceField.Dir),
                            // 浏览器开着时不算「该有焦点」：关掉后值才从 false 翻
                            // true，焦点回还才会触发（否则弹层移除后焦点落顶栏）。
                            focused = pendingFocus == TvSourceField.Dir && editingField == null && !browsingDirs,
                            // 主路径：应用内目录浏览器（DPAD 逐级进目录、选当前目录）。
                            onClick = { browsingDirs = true },
                        )
                        // TV 可读目录快速填入：私有目录永远可用，外部目录看设备。
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            readableDirs.forEachIndexed { index, dir ->
                                TvPill(
                                    text = if (index == 0) "填入私有目录" else "填入共享存储目录",
                                    selected = false,
                                    onClick = {
                                        localDir = dir
                                        formError = null
                                    },
                                )
                            }
                            // 手输降为次级入口：浏览器覆盖不到的路径才用键盘填。
                            TvPill(
                                text = "手动输入目录",
                                selected = false,
                                onClick = { openField(TvSourceField.Dir) },
                            )
                        }
                        if (kind == "strm") {
                            TvFormToggleRow(
                                title = "联网刮削（TMDB，默认关）",
                                hint = "只在点「刮削」时请求 TMDB，不访问网盘。",
                                on = onlineScrape,
                                onChange = { onlineScrape = it },
                            )
                        }
                        TvFormHint(
                            "本地目录直接读文件系统。TV 端只能读应用私有目录与共享存储，" +
                                "手机侧的路径在 TV 上看不到。",
                        )
                    } else {
                        TvFormRow(
                            label = TvSourceField.Name.label,
                            value = name,
                            placeholder = if (usesServerName) "留空使用服务器名称" else "名称",
                            focusRequester = focusFor(TvSourceField.Name),
                            focused = pendingFocus == TvSourceField.Name && editingField == null,
                            onClick = { openField(TvSourceField.Name) },
                        )
                        // 协议切换：http / https 两枚胶囊（同手机侧）。
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "协议",
                                color = palette.muted,
                                fontSize = 13.sp,
                                modifier = Modifier.width(118.dp),
                            )
                            TvPill("http", selected = scheme == "http", onClick = { scheme = "http" })
                            TvPill("https", selected = scheme == "https", onClick = { scheme = "https" })
                        }
                        TvFormRow(
                            label = "服务器地址",
                            value = host,
                            placeholder = "192.168.1.10",
                            focusRequester = focusFor(TvSourceField.Host),
                            focused = pendingFocus == TvSourceField.Host && editingField == null,
                            onClick = { openField(TvSourceField.Host) },
                        )
                        TvFormRow(
                            label = "端口",
                            value = portText,
                            placeholder = SourceAddress.portHint(kind).ifBlank { "留空用默认" },
                            focusRequester = focusFor(TvSourceField.Port),
                            focused = pendingFocus == TvSourceField.Port && editingField == null,
                            onClick = { openField(TvSourceField.Port) },
                        )
                        TvFormRow(
                            label = "用户名",
                            value = userName,
                            placeholder = if (kind == "plex") "Plex 账号（可留空）" else "可留空",
                            focusRequester = focusFor(TvSourceField.User),
                            focused = pendingFocus == TvSourceField.User && editingField == null,
                            onClick = { openField(TvSourceField.User) },
                        )
                        TvFormRow(
                            label = if (kind == "plex") "Plex 令牌" else "密码",
                            value = pass,
                            placeholder = if (editing) "留空表示不修改" else "",
                            isSecret = true,
                            focusRequester = focusFor(TvSourceField.Password),
                            focused = pendingFocus == TvSourceField.Password && editingField == null,
                            onClick = { openField(TvSourceField.Password) },
                        )
                        TvFormRow(
                            label = "HTTP 代理（可选）",
                            value = proxy,
                            placeholder = "http://127.0.0.1:7890",
                            focusRequester = focusFor(TvSourceField.Proxy),
                            focused = pendingFocus == TvSourceField.Proxy && editingField == null,
                            onClick = { openField(TvSourceField.Proxy) },
                        )
                        if (scheme == "https") {
                            TvFormToggleRow(
                                title = "允许自签名证书",
                                hint = "自签名的 NAS 需要打开；关闭后按内置 CA 严格校验",
                                on = allowSelfSigned,
                                onChange = { allowSelfSigned = it },
                            )
                        }
                        TvFormHint(
                            when (kind) {
                                "fnos" -> "FnOS 影视接口一般走 http://主机:8005（也有 15666）。"
                                "plex" -> "Plex 授权登录在手机端；TV 端手动填服务器地址，" +
                                    "令牌填「Plex 令牌」栏（Plex 账户页面可查）。"
                                "emby", "jellyfin" -> "地址填服务器根地址，不要带 /web 后缀。" +
                                    SourceAddress.defaultPort(kind)?.let { "端口留空就用 $it。" }.orEmpty()
                                else -> "地址填服务器根地址。"
                            },
                        )
                        TvFormHint("代理对这个源的接口、海报和播放都生效；留空直连。")
                    }
                    formError?.let { error ->
                        Text(error, color = palette.danger, fontSize = 12.5.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvFormButton(
                        text = if (testing) "正在测试连接…" else if (editing) "保存" else "添加并连接",
                        accent = !testing,
                        onClick = { submit() },
                        modifier = Modifier.weight(1f),
                    )
                    TvFormButton(
                        text = "取消",
                        enabled = !testing,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            // ------------------------------------------------------------ 键盘
            Column(Modifier.widthIn(max = 760.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        field.label,
                        color = palette.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        // 打字内容实时回显在这里：空串也给出占位，保证显示条始终可见。
                        when {
                            field.secret && draft.isNotEmpty() -> "•".repeat(draft.length.coerceAtMost(24))
                            draft.isEmpty() && !field.secret -> "在这里输入…"
                            field.secret -> ""
                            else -> draft
                        },
                        color = if (draft.isEmpty()) palette.faint else palette.text,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    when (field) {
                        TvSourceField.Port -> "只收数字；留空用该类型的默认端口"
                        TvSourceField.Password -> if (editing) "留空直接「完成」表示不修改密码" else ""
                        TvSourceField.Dir -> "手动输入只在浏览器找不到路径时用"
                        else -> ""
                    },
                    color = palette.faint,
                    fontSize = 11.5.sp,
                )
                Spacer(Modifier.height(10.dp))
                TvKeyboard(
                    onType = { key ->
                        // 端口只收数字，符号层也不给开。
                        if (field != TvSourceField.Port || key.all { it.isDigit() }) {
                            draft += key
                        }
                    },
                    onBackspace = { draft = draft.dropLast(1) },
                    onClear = { draft = "" },
                    onSearch = { commitField() },
                    symbols = field.symbols,
                    chinese = field.chinese,
                    confirmLabel = "完成",
                )
            }
        }
    }

    // 目录浏览器：本地源的主选路入口，叠在表单弹层之上；BACK 层级语义见弹层内。
    if (browsingDirs) {
        TvFolderBrowserDialog(
            initialDir = localDir,
            onPick = { picked ->
                localDir = picked
                formError = null
                browsingDirs = false
                pendingFocus = TvSourceField.Dir
            },
            onDismiss = {
                browsingDirs = false
                pendingFocus = TvSourceField.Dir
            },
        )
    }
}

// ------------------------------------------------------------------ 表单小件

/**
 * 表单里的可输入行：标签 + 值框。值框是焦点目标（OK 进键盘），焦点环
 * 2dp 主色；[focused] 为真时把焦点要过来（初始焦点 / 键盘收起后还焦点）。
 * 非 Lazy 容器不会自动把聚焦项滚进可视区，这里手动 bring。
 */
@Composable
private fun TvFormRow(
    label: String,
    value: String,
    placeholder: String,
    focusRequester: FocusRequester,
    focused: Boolean,
    isSecret: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = DvTheme.palette
    var hasFocus by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(9.dp)
    // 1.13 的 relocation API：工厂函数造 requester，bringIntoView 是挂起函数。
    val bringIntoView = remember { BringIntoViewRequester() }
    androidx.compose.runtime.LaunchedEffect(focused) {
        if (focused) runCatching { focusRequester.requestFocus() }
    }
    androidx.compose.runtime.LaunchedEffect(hasFocus) {
        // 非 Lazy 容器不会自动把聚焦项滚进可视区，聚焦时手动 bring。
        if (hasFocus) runCatching { bringIntoView.bringIntoView() }
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = palette.muted,
            fontSize = 13.sp,
            modifier = Modifier.width(118.dp),
        )
        Box(
            Modifier
                .weight(1f)
                .bringIntoViewRequester(bringIntoView)
                .focusRequester(focusRequester)
                .onFocusChanged { hasFocus = it.isFocused }
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                .background(palette.surfaceAlt, shape)
                .tvFocusRing(hasFocus, shape)
                .padding(horizontal = 10.dp, vertical = 9.dp),
        ) {
            val showPlaceholder = value.isEmpty() && placeholder.isNotEmpty()
            Text(
                when {
                    showPlaceholder -> placeholder
                    isSecret -> "•".repeat(value.length.coerceAtMost(32))
                    else -> value
                },
                color = if (showPlaceholder || value.isEmpty()) palette.faint else palette.text,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 表单里的开关行：左主文案 + 说明，右侧 [TvSwitch]（同设置页行版式）。 */
@Composable
private fun TvFormToggleRow(
    title: String,
    hint: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val palette = DvTheme.palette
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(118.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.text, fontSize = 13.5.sp)
            Text(hint, color = palette.faint, fontSize = 11.5.sp, modifier = Modifier.padding(top = 1.dp))
        }
        Spacer(Modifier.width(8.dp))
        TvSwitch(on, onChange)
    }
}

/** 表单里的说明行：字段口径的补充说明（同手机侧表单的底部提示）。 */
@Composable
private fun TvFormHint(text: String) {
    val palette = DvTheme.palette
    Text(
        text,
        color = palette.faint,
        fontSize = 11.5.sp,
        modifier = Modifier.padding(start = 118.dp, top = 1.dp),
    )
}

/**
 * 表单底部按钮：主按钮主色填充（焦点环保白色才看得见，同键盘搜索键的
 * 例外约定），次按钮玻璃底。[enabled] 为假（测试中）不可聚焦触发。
 */
@Composable
internal fun TvFormButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    enabled: Boolean = true,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .onFocusChanged { focused = it.isFocused && enabled }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .background(
                when {
                    accent -> palette.accent
                    focused -> palette.glassPill
                    else -> palette.glass
                },
                shape,
            )
            .then(
                if (focused) {
                    Modifier.border(2.dp, if (accent) Color.White else palette.accent, shape)
                } else {
                    Modifier
                },
            )
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = when {
                accent -> palette.onAccent
                enabled -> palette.text
                else -> palette.faint
            },
            fontSize = 14.sp,
            fontWeight = if (accent || focused) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
