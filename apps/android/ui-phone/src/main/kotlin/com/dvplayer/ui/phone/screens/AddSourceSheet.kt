package com.dvplayer.ui.phone.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvplayer.core.SourceConfig
import com.dvplayer.design.DvTheme
import com.dvplayer.design.DvType
import com.dvplayer.design.clickableNoRipple
import com.dvplayer.design.pressScale
import com.dvplayer.ui.phone.data.SourceAddress
import com.dvplayer.ui.phone.data.sourceKindLabel
import com.dvplayer.ui.phone.ui.DvPill
import kotlinx.coroutines.launch
import java.util.UUID

private val SourceKinds = listOf(
    "emby" to "Emby",
    "jellyfin" to "Jellyfin",
    "fnos" to "FnOS",
    "local" to "本地目录",
)

/**
 * 添加 / 编辑媒体源的底部抽屉。
 *
 * 从底部弹起（spring 滑入 + 蒙层淡入），往下拖标题上方那道handle 或点蒙层可以收起；
 * 收起动画走完才回调 [onDismiss] / [onConfirm]，所以关闭过程也是连贯的。
 *
 * [initial] 不为空就是编辑：名称、种类、地址、用户名预填，`id` / `dataDir` / `proxy`
 * 原样保留，密码留空表示不改（配置里那份不动）。留空不能等同于「把密码清掉」，
 * 否则改个名字就把密码弄丢了。
 *
 * 密码还是走 [SourceConfig.password]（明文进 SharedPreferences）——这是现有契约，
 * 核心的 emby 适配器从配置里读。SMB / WebDAV 的凭据才走 Keystore 加密的
 * `CredentialStore`。改这条要动 Rust 侧，不在这一批。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddSourceSheet(
    onDismiss: () -> Unit,
    onConfirm: (SourceConfig) -> Unit,
    initial: SourceConfig? = null,
) {
    val p = DvTheme.palette
    val editing = initial != null
    // 旧配置里飞牛可能写成 `feiniu`，抽屉里统一归到 `fnos` 这一档。
    val initialKind = initial?.kind?.let { if (it.equals("feiniu", true)) "fnos" else it.lowercase() }
    var kind by remember { mutableStateOf(initialKind ?: "emby") }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    // 地址拆成「协议 / 主机 / 端口」三栏：手机上敲 `http://` 很费劲，而且从
    // 别处复制来的地址通常已经带了协议，粘进主机栏也能自动拆开。
    val initialParts = remember { SourceAddress.parse(initial?.base.orEmpty()) }
    var scheme by remember {
        mutableStateOf(initialParts?.scheme ?: "http")
    }
    var host by remember { mutableStateOf(initialParts?.host.orEmpty()) }
    var portText by remember {
        mutableStateOf(initialParts?.port?.toString().orEmpty())
    }
    // 上一次地址栏里的文本。用来区分「逐字符输入」和「整段粘贴」：只有粘贴
    // （一次跳变很多）才拆进三栏，逐字符输入时拆会把后面的字符接到错的地方。
    var lastHostTyped by remember { mutableStateOf(host) }
    // 网络源的备用线路：一行一个地址，保存时拼成 `lines`。
    var extraLines by remember {
        mutableStateOf(initial?.lines.orEmpty())
    }
    // 本地源的多目录：第一行就是 `base`，第二个起放这里；保存时多目录再拼成
    // `paths`（和桌面一致：单目录只写 base，paths 留空）。
    var moreDirs by remember { mutableStateOf(initial?.paths?.drop(1).orEmpty()) }
    var userName by remember { mutableStateOf(initial?.username.orEmpty()) }
    var pass by remember { mutableStateOf("") }
    var proxy by remember { mutableStateOf(initial?.proxy.orEmpty()) }
    // 默认沿用旧行为：接受自签名证书（mpv 的 tls-verify=no）。只有 https 源才显示。
    var allowSelfSigned by remember { mutableStateOf(initial?.allowSelfSigned ?: true) }

    // 编辑一个不在四档里的源（SMB / NFS 之类）时，把当前种类也列出来，别把选中态弄丢。
    val kinds = remember(initialKind) {
        if (initialKind != null && SourceKinds.none { it.first == initialKind }) {
            SourceKinds + (initialKind to sourceKindLabel(initialKind))
        } else {
            SourceKinds
        }
    }

    val isLocal = kind == "local"
    // 拼成核心要的完整 URL；本地源直接用目录原文。
    //
    // 新建时端口留空按类型补默认端口（Emby 8096、FnOS 8005）；编辑已有源时
    // 不补，免得把原来不带端口的老配置（80 / 443 反代）改成别的端口。
    val base = if (isLocal) {
        host
    } else {
        SourceAddress.compose(
            scheme = scheme,
            host = host,
            portText = portText,
            fallbackPort = if (editing) null else SourceAddress.defaultPort(kind),
        )
    }
    val addressError = if (isLocal) null else SourceAddress.validate(host, portText)
    // 备用线路同样要能解析；任何一条不合法就不让提交。
    val lineErrors = extraLines.map { SourceAddress.validate(it, "") }
    val canSubmit = name.isNotBlank() && host.isNotBlank() &&
        addressError == null && lineErrors.all { it == null }

    val scope = rememberCoroutineScope()
    // 0 = 完全收起，1 = 完全展开。拖动时直接改这个值，面板位置和蒙层透明度都跟着走。
    val progress = remember { Animatable(0f) }
    var sheetHeight by remember { mutableIntStateOf(0) }
    var closing by remember { mutableStateOf(false) }

    fun dismiss(confirm: SourceConfig? = null) {
        if (closing) return
        closing = true
        scope.launch {
            progress.animateTo(0f, tween(230, easing = FastOutLinearInEasing))
            if (confirm != null) onConfirm(confirm) else onDismiss()
        }
    }

    fun submit() {
        if (!canSubmit) return
        // 本地源先把目录清单理干净：去空白、去重，第一个当 base。
        val dirs = if (isLocal) {
            (listOf(base) + moreDirs).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        } else {
            emptyList()
        }
        dismiss(
            SourceConfig(
                id = initial?.id ?: "s-" + UUID.randomUUID().toString().take(8),
                name = name.trim(),
                kind = kind,
                base = dirs.firstOrNull() ?: base.trim(),
                // 单目录只写 base（paths 为空），多目录才把全部路径存下来。
                paths = if (dirs.size > 1) dirs else emptyList(),
                username = userName.trim(),
                // 编辑时留空 = 沿用旧密码，而不是把密码清空。
                password = if (editing && pass.isEmpty()) initial!!.password else pass,
                dataDir = initial?.dataDir.orEmpty(),
                proxy = proxy.trim(),
                allowSelfSigned = allowSelfSigned,
                // 备用线路也统一拼成完整 URL，去掉和主线路重复的。
                lines = if (isLocal) {
                    emptyList()
                } else {
                    extraLines.mapNotNull { SourceAddress.parse(it)?.toUrl() }
                        .filter { it.isNotBlank() && it != base.trim() }
                        .distinct()
                },
            ),
        )
    }

    BackHandler { dismiss() }
    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMedium),
        )
    }

    Box(Modifier.fillMaxSize()) {
        // 蒙层：跟抽屉一起淡入淡出，点它收起。
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Color.Black.copy(
                        alpha = (if (p.isDark) 0.60f else 0.34f) * progress.value,
                    ),
                )
                .clickableNoRipple { dismiss() },
        )

        // 抽屉本体：让出键盘高度后再贴底，键盘弹起时整块抬上去。
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val hostWidth = maxWidth
            // 高度跟着内容走：网络源多了代理一栏，一屏基本放得下；
            // 表单短（本地目录）时抽屉自己收，别留一大块空白。
            val maxSheetHeight = maxHeight * 0.92f
            val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            val surfaceTop = if (p.isDark) Color(0xFF171C26) else Color.White
            val footerBg = if (p.isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.045f)

            Column(
                modifier = Modifier
                    .widthIn(max = if (hostWidth < 600.dp) hostWidth else 620.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .onSizeChanged { sheetHeight = it.height }
                    .graphicsLayer {
                        translationY = (1f - progress.value) * size.height
                    }
                    .clip(shape)
                    .drawBehind {
                        drawRect(Brush.verticalGradient(listOf(surfaceTop, p.surface)))
                        // 顶边 1dp 高光：中间亮、两头淡，和卡片、tab 胶囊一个语言。
                        drawRect(
                            brush = Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    Color.White.copy(
                                        alpha = if (p.isDark) 0.16f else 0.85f,
                                    ),
                                    Color.Transparent,
                                ),
                            ),
                            size = Size(size.width, 1.dp.toPx()),
                        )
                    }
                    .navigationBarsPadding(),
            ) {
                // 拖动把手：只有这一小块吃竖直拖动，里面的表单照常滚动。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 9.dp, bottom = 7.dp)
                        .pointerInput(sheetHeight) {
                            if (sheetHeight <= 0) return@pointerInput
                            detectVerticalDragGestures(
                                onDragStart = { scope.launch { progress.stop() } },
                                onVerticalDrag = { change, drag ->
                                    change.consume()
                                    val next = (progress.value - drag / sheetHeight).coerceIn(0f, 1f)
                                    scope.launch { progress.snapTo(next) }
                                },
                                onDragEnd = {
                                    if (progress.value < 0.88f) {
                                        dismiss()
                                    } else {
                                        scope.launch {
                                            progress.animateTo(
                                                1f,
                                                spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
                                            )
                                        }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        progress.animateTo(1f, spring(stiffness = Spring.StiffnessMedium))
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 38.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(p.faint.copy(alpha = 0.45f)),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (editing) "编辑媒体源" else "添加媒体源",
                            style = DvType.SectionTitle,
                            color = p.text,
                        )
                        Text(
                            if (editing) "只改要改的，密码留空表示不修改" else "填服务器地址和账号",
                            style = DvType.Micro,
                            color = p.faint,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Text(
                        "取消",
                        style = DvType.Micro,
                        color = p.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickableNoRipple { dismiss() }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }

                Column(
                    modifier = Modifier
                        // fill = false：内容短时抽屉跟着收，留白不会被撑成一大块；
                        // 内容长（网络源含代理）时按 maxHeight 滚动。
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        kinds.forEach { (value, label) ->
                            DvPill(label, selected = kind == value, onClick = { kind = value })
                        }
                    }

                    Field("名称", name, { name = it }, "客厅 Emby")
                    if (isLocal) {
                        Field("目录", host, { host = it }, "/sdcard/Movies")
                    } else {
                        // 地址拆成「协议 / 主机 / 端口」：
                        // - 主机栏可以只写 `192.168.1.10`，也可以整段粘
                        //   `https://media.example.com:8096/web`，自动拆开；
                        // - 端口留空就用该协议的默认端口。
                        AddressFields(
                            scheme = scheme,
                            host = host,
                            port = portText,
                            kind = kind,
                            error = addressError,
                            onScheme = { scheme = it },
                            onHost = { value ->
                                // 整段粘进来的完整地址（`https://host:port/path`）或
                                // 「主机:端口」写法，拆进三栏，省得用户自己删协议和端口。
                                // 逐字符输入不拆：中途拆走端口，后面的字符会继续接在
                                // 主机栏里（`192.168.1.1` + `:8` 之后又接 `096`）。
                                val pasted = value.length > lastHostTyped.length + 1 ||
                                    !value.startsWith(lastHostTyped)
                                val parsed = SourceAddress.parse(value)
                                if (parsed != null && pasted && SourceAddress.shouldSplit(value)) {
                                    scheme = parsed.scheme
                                    host = parsed.host
                                    portText = parsed.port?.toString().orEmpty()
                                } else {
                                    host = value
                                }
                                lastHostTyped = host
                            },
                            onPort = { portText = it.filter(Char::isDigit) },
                        )
                    }
                    if (isLocal) {
                        // 第二个目录起：一行一个，右侧「删除」。第一个目录（上面
                        // 那一栏）不能删，它是这个源的主目录。
                        moreDirs.forEachIndexed { index, dir ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f)) {
                                    Field(
                                        "目录 ${index + 2}",
                                        dir,
                                        { value ->
                                            moreDirs = moreDirs.toMutableList().also {
                                                it[index] = value
                                            }
                                        },
                                        "/sdcard/TV Shows",
                                    )
                                }
                                Text(
                                    "删除",
                                    style = DvType.Micro,
                                    color = p.muted,
                                    modifier = Modifier
                                        .padding(start = 4.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickableNoRipple {
                                            moreDirs = moreDirs.toMutableList().also {
                                                it.removeAt(index)
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                )
                            }
                        }
                        Text(
                            "＋ 添加目录",
                            style = DvType.Micro,
                            color = p.accentInk,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickableNoRipple { moreDirs = moreDirs + "" }
                                .padding(vertical = 6.dp, horizontal = 2.dp),
                        )
                    }
                    if (!isLocal) {
                        // 备用线路：和桌面一样，连不上主线路就按顺序往下试。
                        extraLines.forEachIndexed { index, line ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f)) {
                                    Field(
                                        "备用线路 ${index + 1}",
                                        line,
                                        { value ->
                                            extraLines = extraLines.toMutableList().also {
                                                it[index] = value
                                            }
                                        },
                                        "https://备用的域名或 IP:端口",
                                    )
                                }
                                Text(
                                    "删除",
                                    style = DvType.Micro,
                                    color = p.muted,
                                    modifier = Modifier
                                        .padding(start = 4.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickableNoRipple {
                                            extraLines = extraLines.toMutableList().also {
                                                it.removeAt(index)
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                )
                            }
                        }
                        Text(
                            "＋ 添加备用线路",
                            style = DvType.Micro,
                            color = p.accentInk,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickableNoRipple { extraLines = extraLines + "" }
                                .padding(vertical = 6.dp, horizontal = 2.dp),
                        )
                    }
                    if (!isLocal) {
                        Field("用户名", userName, { userName = it }, "可留空")
                        Field(
                            "密码",
                            pass,
                            { pass = it },
                            if (editing) "留空表示不修改" else "",
                            isSecret = true,
                        )
                        Field(
                            "HTTP 代理（可选）",
                            proxy,
                            { proxy = it },
                            "http://127.0.0.1:7890",
                        )
                        // 自签名证书很常见（NAS 自签、群晖 / 飞牛的默认证书），所以默认
                        // 允许；关掉才走内置 Mozilla CA 的严格校验。
                        if (scheme == "https") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("允许自签名证书", style = DvType.Caption, color = p.text)
                                    Text(
                                        "自签名的 NAS 需要打开；关闭后按内置 CA 严格校验",
                                        style = DvType.Micro,
                                        color = p.faint,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                DvToggle(allowSelfSigned) { allowSelfSigned = it }
                            }
                        }
                    }

                    Text(
                        addressError ?: when (kind) {
                            "local" -> if (moreDirs.any { it.isNotBlank() }) {
                                "多个目录的内容会合并成一个媒体库，按路径区分条目。"
                            } else {
                                "本地目录直接读文件系统，不需要账号。"
                            }
                            "fnos" -> "FnOS 影视接口一般走 http://主机:8005（也有 15666）。"
                            else -> "地址填服务器根地址，不要带 /web 后缀。"
                        },
                        style = DvType.Micro,
                        color = if (addressError != null) p.danger else p.faint,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                    if (!isLocal) {
                        Text(
                            "代理对这个源的接口、海报和播放都生效；只写 127.0.0.1:7890 也行，留空直连。",
                            style = DvType.Micro,
                            color = p.faint,
                        )
                    }
                }

                // 内容区和底部按钮之间一条发丝线：键盘弹起时表单会在上面滚动，
                // 有这条线，被裁掉的半个输入框看起来是「滚出去的」而不是画歪了。
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .height(1.dp)
                        .background(p.divider),
                )

                val interaction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (canSubmit) p.accent else footerBg)
                        .pressScale(interaction, pressed = 0.985f)
                        .clickableNoRipple(interaction) { submit() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        if (editing) "保存" else "添加媒体源",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canSubmit) p.onAccent else p.faint,
                    )
                }
            }
        }
    }
}

/**
 * 服务器地址三栏：协议切换 + 主机 + 端口。
 *
 * 手机上敲 `http://` 太费劲，所以协议做成一个小切换；主机栏也接受整段粘贴
 * （`https://media.example.com:8096/web`），由调用方拆进三栏。
 */
@Composable
private fun AddressFields(
    scheme: String,
    host: String,
    port: String,
    kind: String,
    error: String?,
    onScheme: (String) -> Unit,
    onHost: (String) -> Unit,
    onPort: (String) -> Unit,
) {
    val p = DvTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            // 协议：两个小胶囊，比下拉顺手。
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("http", "https").forEach { value ->
                    DvPill(
                        value,
                        selected = scheme == value,
                        onClick = { onScheme(value) },
                    )
                }
            }
            Box(Modifier.weight(1f)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = onHost,
                    singleLine = true,
                    isError = error != null,
                    label = { Text("服务器地址", style = DvType.Micro, color = p.faint) },
                    placeholder = {
                        Text(
                            "192.168.1.10",
                            style = DvType.Caption,
                            color = p.faint,
                        )
                    },
                    textStyle = DvType.Caption.copy(color = p.text),
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = port,
                onValueChange = onPort,
                singleLine = true,
                label = { Text("端口", style = DvType.Micro, color = p.faint) },
                placeholder = {
                    Text(
                        SourceAddress.portHint(kind),
                        style = DvType.Caption,
                        color = p.faint,
                    )
                },
                textStyle = DvType.Caption.copy(color = p.text),
                shape = RoundedCornerShape(9.dp),
                modifier = Modifier.width(92.dp),
            )
        }
        Text(
            buildString {
                append("只填域名或 IP 就行，协议和端口在上面选；从浏览器复制的完整地址直接粘贴也会自动拆开。")
                SourceAddress.defaultPort(kind)?.let { append("端口留空就用 $it。") }
            },
            style = DvType.Micro,
            color = p.faint,
        )
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    isSecret: Boolean = false,
) {
    val p = DvTheme.palette
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label, style = DvType.Micro, color = p.faint) },
        placeholder = { Text(placeholder, style = DvType.Caption, color = p.faint) },
        textStyle = DvType.Caption.copy(color = p.text),
        visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(9.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}
