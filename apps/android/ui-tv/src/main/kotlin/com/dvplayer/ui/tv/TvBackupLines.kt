package com.dvplayer.ui.tv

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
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
import com.dvplayer.data.SourceAddress
import com.dvplayer.design.DvTheme
import java.util.UUID

/**
 * TV 源表单的备用线路（多 line）：草稿 / 校验 / 保存语义纯函数 + 收展编辑区。
 *
 * 保存语义与手机侧 AddSourceSheet 完全同口径（docs/M2-ANDROID.md §7.9.10）：
 * 每条拼成完整 URL 后去掉空行、与主线路重复的，再去重；新建时端口留空补该
 * 类型默认端口（Emby 8096 / FnOS 8005），编辑不补。校验走同一套
 * [SourceAddress.validate]。差别只在交互：TV 没有 IME，每条线路是一个
 * 「主机 / 主机:端口 / 完整 URL」地址栏（符号层有 `. : /`），OK 进
 * [TvKeyboard]；每条另有一行别名栏（OK 进键盘中文层，留空 = 核心默认名，
 * 同手机侧 LineDraft.name），别名以 URL 为键保存（[tvLineNames]，与手机侧
 * buildMap 同构）。粘贴多行仍不做（无剪贴板输入路径）。
 */

// ------------------------------------------------------------------ 纯函数（口径钉在 TvBackupLinesTest）

/**
 * 单条备用线路草稿：[id] 只在列表里认人（焦点 / 重排），不写进配置；
 * [address] 是用户看到的地址文本；[name] 是显示别名，空 = 核心默认名
 * （同手机侧 LineDraft.name 的口径）。
 */
data class TvLineDraft(val id: String, val address: String, val name: String = "")

/** 新建一条空草稿。 */
fun tvNewLineDraft(): TvLineDraft =
    TvLineDraft("ln-" + UUID.randomUUID().toString().take(8), "")

/**
 * 把已保存的线路 URL 还原成草稿。
 *
 * http 是默认协议，显示时剥掉（同主地址的主机栏口径）；非 http 协议整段保留，
 * 免得 [tvLineUrls] 拼回时把 https 丢掉；解析不了的行原样留在地址栏，由校验
 * 报错拦下保存。
 */
fun tvLineDraftOf(url: String, name: String = ""): TvLineDraft {
    val text = url.trim()
    val parts = SourceAddress.parse(text)
    val address = when {
        parts == null -> text
        parts.scheme == "http" -> parts.host + parts.port?.let { ":$it" }.orEmpty()
        else -> parts.toUrl()
    }
    return TvLineDraft(tvNewLineDraft().id, address, name)
}

/**
 * 逐条校验：同手机侧的 [SourceAddress.validate]。
 *
 * TV 是单栏地址（主机 / 主机:端口 / 完整 URL 混写），端口超范围之类的问题由
 * 地址解析的文案报出；空行返回 null——空行不拦保存，[tvLineUrls] 会丢掉
 * （同手机侧 canSubmit 口径）。
 */
fun tvLineErrors(lines: List<TvLineDraft>): List<String?> =
    lines.map { SourceAddress.validate(it.address, "") }

/**
 * 保存语义（与手机侧同口径）：每条拼成完整 URL（[fallbackPort] 补留空端口，
 * 编辑时传 null 不补），再去掉空行、与主线路 [base] 重复的，最后去重；
 * 顺序保留（核心的换线顺序就是保存顺序）。
 */
fun tvLineUrls(lines: List<TvLineDraft>, base: String, fallbackPort: Int?): List<String> =
    lines.map { tvLineUrl(it, fallbackPort) }
        .filter { it.isNotBlank() && it != base.trim() }
        .distinct()

/** 单条拼成完整 URL（同手机侧 LineDraft.toUrl 的口径：[fallbackPort] 补留空端口）。 */
fun tvLineUrl(line: TvLineDraft, fallbackPort: Int?): String =
    SourceAddress.compose("http", line.address, "", fallbackPort)

/** 移动：越界 / 原位返回原表不变（手机侧 onMove 的同一份边界判定）。 */
fun <T> tvMoveItem(list: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from !in list.indices || to !in list.indices) return list
    return list.toMutableList().also { it.add(to, it.removeAt(from)) }
}

/**
 * lineNames 保存口径（与手机侧 AddSourceSheet 的 buildMap 同构）：以 URL 为键。
 * 主线路别名取 [mainLineName]（TV 没有主线路别名输入框，隐藏态由旧配置种子、
 * 保存时按 base 重新键控，同手机侧 mainLineName）；备用线路取各草稿的
 * [TvLineDraft.name]——编辑时草稿以旧别名种子，「按 URL 保留、被删丢弃」的
 * 旧 round-trip 语义由种子 + 重建继承。空别名不写（核心给默认名）、与主线路
 * 同 URL 的不写。
 */
fun tvLineNames(
    mainLineName: String,
    lines: List<TvLineDraft>,
    base: String,
    fallbackPort: Int?,
): Map<String, String> = buildMap {
    val primary = base.trim()
    val primaryName = mainLineName.trim()
    if (primary.isNotEmpty() && primaryName.isNotEmpty()) put(primary, primaryName)
    lines.forEach { line ->
        val url = tvLineUrl(line, fallbackPort)
        val lineName = line.name.trim()
        if (url.isNotEmpty() && url != primary && lineName.isNotEmpty()) put(url, lineName)
    }
}

/**
 * 摘要卡预览：前两条已填线路，别名优先、无别名显示地址（同手机侧
 * name.ifBlank { host:port } 的口径；「…」后缀由 UI 按条数决定）。
 */
fun tvLinesPreview(lines: List<TvLineDraft>): String =
    lines.filter { it.address.isNotBlank() }.take(2).joinToString(" · ") {
        it.name.ifBlank { it.address }
    }

// ------------------------------------------------------------------ 焦点与动作

/** 线路卡上的用户动作：上移 / 下移 / 删除。 */
internal enum class TvLineAction { Up, Down, Remove }

/** 备用线路区里可聚焦的元素（操作后的焦点落点）。 */
internal enum class TvLineFocusElement { Summary, Collapse, Address, Name, Up, Down, Remove, Add }

/**
 * 备用线路区的焦点落点请求：边沿触发——区段组合完这一轮后请求焦点，随即
 * 回调 [TvBackupLinesSection.onFocusRequestConsumed] 清空，不粘着。
 * [lineId] 为 null 表示线路之外的元素（摘要卡 / 收起 / 添加）。
 */
internal data class TvLineFocus(val lineId: String?, val element: TvLineFocusElement)

// ------------------------------------------------------------------ 编辑区 UI

/**
 * 备用线路区：收起是一张摘要卡（OK 展开；没有线路时调用方直接添加并展开），
 * 展开后逐条卡片编辑（上移 / 下移 / 删除 / 地址 / 别名），底部「＋ 添加线路」。
 *
 * DPAD 约定：每个可聚焦元素独立 FocusRequester；上移 / 下移在首尾行不可用，
 * 不可用时不挂焦点也不响应点击（方向键直接跳过，不留「按了没反应」的键）。
 * 操作后焦点经 [focusRequest] 跟随：上移 / 下移后落在被移动行的动作键上
 * （移到了首 / 尾、原动作键不可用时落同行另一个动作键）；删除后落顶进原位
 * 那条的地址栏，列表删空落「＋ 添加线路」；收起后回摘要卡。
 */
@Composable
internal fun TvBackupLinesSection(
    lines: List<TvLineDraft>,
    errors: List<String?>,
    expanded: Boolean,
    /** 地址栏占位里的端口示例（该类型默认端口，空串表示该类型无默认端口）。 */
    portHint: String,
    focusRequest: TvLineFocus?,
    onFocusRequestConsumed: () -> Unit,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onEditAddress: (String) -> Unit,
    onEditName: (String) -> Unit,
    onAction: (String, TvLineAction) -> Unit,
    onAdd: () -> Unit,
) {
    val requesters = remember { mutableStateMapOf<String, FocusRequester>() }
    fun requesterFor(lineId: String?, element: TvLineFocusElement): FocusRequester =
        requesters.getOrPut(lineId.orEmpty() + ":" + element) { FocusRequester() }

    // 边沿触发的焦点落点：状态变化这一轮组合完才执行，目标元素已挂上。
    LaunchedEffect(focusRequest) {
        val target = focusRequest ?: return@LaunchedEffect
        val requester = requesters[target.lineId.orEmpty() + ":" + target.element]
            ?: return@LaunchedEffect
        runCatching { requester.requestFocus() }
        onFocusRequestConsumed()
    }

    val filled = lines.filter { it.address.isNotBlank() }
    val errorCount = errors.count { it != null }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!expanded) {
            TvLinesSummaryCard(
                filledCount = filled.size,
                errorCount = errorCount,
                preview = tvLinesPreview(lines),
                hasMore = filled.size > 2,
                hasLines = lines.isNotEmpty(),
                focusRequester = requesterFor(null, TvLineFocusElement.Summary),
                onClick = onExpand,
            )
            return@Column
        }
        // 展开态：头部是整行可点的收起条（标题 + 右侧「收起」），卡片在下，
        // 底部整行「＋ 添加线路」。
        //
        // 焦点布局口径：Compose 焦点搜索按中心距打分，窄 chip 压在宽栏旁边会
        // 被全宽邻居抢走方向键（实证踩过：地址栏 DOWN 直接跳过添加 chip 落到
        // 用户名栏）。所以区内可聚焦元素要么整行宽、要么同排相邻：收起条整行、
        // 线路卡的动作键与地址栏同排、添加线路整行；摘要卡本就整行。
        TvLinesCollapseRow(
            filledCount = filled.size,
            focusRequester = requesterFor(null, TvLineFocusElement.Collapse),
            onClick = onCollapse,
        )
        lines.forEachIndexed { index, line ->
            // key 认人：上移 / 下移重排时卡片实例跟着行走，焦点与焦点环不跳位。
            key(line.id) {
                TvLineEditCard(
                    index = index,
                    line = line,
                    error = errors.getOrNull(index),
                    portHint = portHint,
                    canMoveUp = index > 0,
                    canMoveDown = index < lines.lastIndex,
                    addressRequester = requesterFor(line.id, TvLineFocusElement.Address),
                    nameRequester = requesterFor(line.id, TvLineFocusElement.Name),
                    upRequester = requesterFor(line.id, TvLineFocusElement.Up),
                    downRequester = requesterFor(line.id, TvLineFocusElement.Down),
                    removeRequester = requesterFor(line.id, TvLineFocusElement.Remove),
                    onEditAddress = { onEditAddress(line.id) },
                    onEditName = { onEditName(line.id) },
                    onAction = { action -> onAction(line.id, action) },
                )
            }
        }
        TvLineChip(
            label = "＋ 添加线路",
            accent = true,
            fillWidth = true,
            focusRequester = requesterFor(null, TvLineFocusElement.Add),
            onClick = onAdd,
        )
        Text(
            "连不上主线路时按顺序自动尝试。",
            color = DvTheme.palette.faint,
            fontSize = 11.5.sp,
        )
    }
}

/**
 * 展开态头部的收起条：整行可点（焦点搜索对整行宽节点才稳，见区段注释），
 * 左标题 + 条数、右侧「收起」字样。OK 收起回摘要卡。
 */
@Composable
private fun TvLinesCollapseRow(
    filledCount: Int,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(if (focused) palette.glassPill else Color.Transparent, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "备用线路",
            color = palette.text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
        )
        if (filledCount > 0) {
            Text(
                " $filledCount 条",
                color = palette.accentInk,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        Text("收起", color = palette.muted, fontSize = 12.sp)
    }
}

/**
 * 收起态摘要卡（同手机侧版式）：「备用线路 N 条」+ host:port 预览；收起状态
 * 下有非法线路时标红显示「有 N 条地址需要修改」。OK 展开（没有线路时调用方
 * 直接添加一条并展开）。
 */
@Composable
private fun TvLinesSummaryCard(
    filledCount: Int,
    errorCount: Int,
    preview: String,
    hasMore: Boolean,
    hasLines: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) {
        if (focused) runCatching { bringIntoView.bringIntoView() }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .bringIntoViewRequester(bringIntoView)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(palette.surfaceAlt, shape)
            .border(
                1.dp,
                if (errorCount > 0) palette.danger.copy(alpha = 0.55f) else Color.Transparent,
                shape,
            )
            .tvFocusRing(focused, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "备用线路",
                    color = palette.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (filledCount > 0) {
                    Text(
                        " $filledCount 条",
                        color = palette.accentInk,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
            Text(
                when {
                    errorCount > 0 -> "有 $errorCount 条地址需要修改"
                    !hasLines -> "可选：连不上主线路时按顺序尝试"
                    filledCount == 0 -> "点开填写第一条备用地址"
                    else -> preview + if (hasMore) " …" else ""
                },
                color = if (errorCount > 0) palette.danger else palette.faint,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            if (hasLines) "展开" else "＋ 添加",
            color = palette.accentInk,
            fontSize = 11.5.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * 展开态的单条线路卡：标题行「备用线路 N」，错误就地显示（红字在地址栏上方，
 * 同手机侧）；别名栏整行（OK 进屏幕键盘中文层，留空 = 默认名），地址栏与
 * 上移 / 下移 / 删除同排相邻（焦点搜索口径见区段注释），OK 进屏幕键盘。
 */
@Composable
private fun TvLineEditCard(
    index: Int,
    line: TvLineDraft,
    error: String?,
    portHint: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    addressRequester: FocusRequester,
    nameRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    removeRequester: FocusRequester,
    onEditAddress: () -> Unit,
    onEditName: () -> Unit,
    onAction: (TvLineAction) -> Unit,
) {
    val palette = DvTheme.palette
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceAlt.copy(alpha = 0.7f), shape)
            .border(
                1.dp,
                if (error != null) palette.danger.copy(alpha = 0.55f) else Color.Transparent,
                shape,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "备用线路 ${index + 1}",
            color = palette.muted,
            fontSize = 12.sp,
        )
        if (error != null) {
            // 就地显示：放在地址栏上方，滚动后也看得见（同手机侧口径）。
            Text(error, color = palette.danger, fontSize = 11.5.sp)
        }
        // 别名栏整行（同手机侧「别名（可选）」）：OK 进键盘中文层，留空 = 核心
        // 默认名。整行宽同样是为了焦点搜索稳定（见区段注释）。
        TvLineEditField(
            value = line.name,
            placeholder = "别名（可选，留空用默认名）",
            focusRequester = nameRequester,
            onClick = onEditName,
            modifier = Modifier.fillMaxWidth(),
        )
        // 地址栏与动作键同排相邻：焦点搜索按中心距打分，窄 chip 单占一行会被
        // 上下全宽栏抢走方向键（见区段注释）；同排则 RIGHT / LEFT 直达。
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TvLineEditField(
                value = line.address,
                placeholder = if (portHint.isBlank()) "主机或主机:端口" else "例 192.168.1.10:$portHint",
                focusRequester = addressRequester,
                onClick = onEditAddress,
                modifier = Modifier.weight(1f),
            )
            TvLineChip(
                label = "上移",
                enabled = canMoveUp,
                focusRequester = upRequester,
                onClick = { onAction(TvLineAction.Up) },
            )
            TvLineChip(
                label = "下移",
                enabled = canMoveDown,
                focusRequester = downRequester,
                onClick = { onAction(TvLineAction.Down) },
            )
            TvLineChip(
                label = "删除",
                danger = true,
                focusRequester = removeRequester,
                onClick = { onAction(TvLineAction.Remove) },
            )
        }
    }
}

/**
 * 线路地址栏：版式同表单主字段行（焦点环 2dp 主色、OK 进键盘），无左侧标签
 * （卡片头部已标「备用线路 N」）。非 Lazy 容器不自动滚聚焦项进可视区，手动 bring。
 */
@Composable
private fun TvLineEditField(
    value: String,
    placeholder: String,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = DvTheme.palette
    var hasFocus by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(9.dp)
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(hasFocus) {
        if (hasFocus) runCatching { bringIntoView.bringIntoView() }
    }
    Row(
        modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .bringIntoViewRequester(bringIntoView)
            .onFocusChanged { hasFocus = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(palette.glass, shape)
            .tvFocusRing(hasFocus, shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(
            value.ifBlank { placeholder },
            color = if (value.isBlank()) palette.faint else palette.text,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 线路区里的小动作键（收起 / 上移 / 下移 / 删除 / 添加线路）：玻璃底，焦点态
 * 2dp 主色环。[enabled] 为假（首行的上移 / 末行的下移）不挂焦点也不响应点击，
 * 方向键直接跳过。聚焦时手动 bring 进可视区。
 */
@Composable
private fun TvLineChip(
    label: String,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    enabled: Boolean = true,
    accent: Boolean = false,
    danger: Boolean = false,
    /** 整行宽（添加线路用）：焦点搜索按中心距打分，整行才稳（见区段注释）。 */
    fillWidth: Boolean = false,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) {
        if (focused) runCatching { bringIntoView.bringIntoView() }
    }
    Row(
        Modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .then(
                if (enabled) {
                    Modifier
                        .focusRequester(focusRequester)
                        .bringIntoViewRequester(bringIntoView)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .background(if (focused) palette.glassPill else Color.Transparent, shape)
            .tvFocusRing(focused && enabled, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = when {
                !enabled -> palette.faint.copy(alpha = 0.4f)
                danger -> palette.danger
                accent || focused -> palette.text
                else -> palette.muted
            },
            fontSize = 12.sp,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}