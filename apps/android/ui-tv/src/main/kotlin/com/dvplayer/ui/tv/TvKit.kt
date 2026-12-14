package com.dvplayer.ui.tv

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.dvplayer.core.MediaItem
import com.dvplayer.data.DvRepository
import com.dvplayer.data.HomeCard
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import com.dvplayer.design.SourceIcon

/** TV 屏幕用的仓库实例，TvApp 根节点提供。 */
val LocalDvRepo = staticCompositionLocalOf<DvRepository> { error("DvRepository 未提供") }

/**
 * 海报 / 剧照：走仓库的位图缓存（本地路径与远程 URL 都由仓库处理）。
 * 没图时露卡片底色，布局不塌。
 */
@Composable
fun TvImage(
    path: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    widthPx: Int = 320,
) {
    val palette = DvTheme.palette
    val repo = LocalDvRepo.current
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(path) {
        bitmap = repo.bitmap(path, widthPx)
    }
    Box(modifier.clip(shape).background(palette.surfaceAlt)) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bmp.asImageBitmap(),
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/**
 * 焦点环：2dp 主色描边、永不隐藏（UI-DESIGN §5）。
 * 描边画在内侧不占布局空间，聚焦时整行不跳动。
 */
@Composable
fun Modifier.tvFocusRing(focused: Boolean, shape: Shape = RoundedCornerShape(10.dp)): Modifier {
    val palette = DvTheme.palette
    return if (focused) border(2.dp, palette.accent, shape) else this
}

/** 源徽标：品牌图标 + 源名称（同手机侧 SourceIcon），聚合卡片用它标出处。 */
@Composable
fun SourceBadge(sourceId: String, modifier: Modifier = Modifier) {
    val repo = LocalDvRepo.current
    val cfg = repo.configs.firstOrNull { it.id == sourceId }
    Row(
        modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceIcon(cfg?.kind.orEmpty(), 14.dp)
        Spacer(Modifier.width(4.dp))
        Text(
            cfg?.name?.takeIf { it.isNotBlank() } ?: "源",
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 72.dp),
        )
    }
}

/**
 * 子页签胶囊（观看的「继续观看 / 观看历史」等）：选中态玻璃填充块，
 * 焦点态 2dp 主色环（永不隐藏）。badge 是条数，跟手机侧 DvPill 同义。
 */
@Composable
fun TvPill(
    text: String,
    selected: Boolean,
    badge: Int? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(
                when {
                    selected -> palette.glassPill
                    focused -> palette.glass
                    else -> Color.Transparent
                },
                shape,
            )
            .tvFocusRing(focused, shape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (selected || focused) palette.text else palette.muted,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
        if (badge != null && badge > 0) {
            Spacer(Modifier.width(6.dp))
            Text(
                badge.toString(),
                color = palette.faint,
                fontSize = 12.sp,
            )
        }
    }
}

/**
 * 竖版海报卡（收藏 / 搜索结果）：2:3 图 + 单行标题，焦点环 2dp 主色。
 * 宽度由调用方的 modifier 控制（网格里给 fillMaxWidth）；路由落点由
 * 调用方决定（手机侧同卡也是 onClick 给外部路由）。
 * [focusRequester] 给「收键盘后落第一张卡」这类初始焦点用。
 */
@Composable
fun TvPosterCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier) {
        Box(
            Modifier
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .onFocusChanged { focused = it.isFocused }
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                .tvFocusRing(focused, shape),
        ) {
            TvImage(
                path = item.posterPath,
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                widthPx = 224,
            )
            SourceBadge(item.sourceId, Modifier.align(Alignment.TopStart).padding(5.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            item.title,
            color = palette.subtle,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 空态提示：图标 + 标题 + 一句话说明（文案对齐手机侧 EmptyHint）。 */
@Composable
fun TvEmptyHint(glyph: DvGlyph, title: String, message: String) {
    val palette = DvTheme.palette
    Column(
        Modifier.fillMaxSize().padding(top = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DvGlyph(glyph, tint = palette.faint, sizeDp = 30)
        Spacer(Modifier.height(12.dp))
        Text(title, color = palette.muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(message, color = palette.faint, fontSize = 13.sp)
    }
}

/** 行内文字按钮（搜索框的清除 / 输入收起、发现页刷新等）：焦点环 2dp 主色。 */
@Composable
fun TvBarAction(
    text: String,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    onClick: () -> Unit,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            color = if (focused) palette.text else palette.faint,
            fontSize = 13.sp,
        )
    }
}

/** 开关（设置页）：比手机侧 DvToggle 大一档，焦点环 2dp 主色。 */
@Composable
fun TvSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier
            .width(40.dp)
            .height(22.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null) { onChange(!on) }
            .background(
                if (on) palette.accent else DvTheme.palette.surfaceAlt,
                shape,
            )
            .tvFocusRing(focused, shape),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(3.dp)
                .size(16.dp)
                .background(Color.White, RoundedCornerShape(999.dp)),
        )
    }
}

/**
 * 一行横滑卡片（首页 / 发现共用）：标题行 + 卡片行。
 * 卡片 OK 的落点由调用方路由（首页续播行进播放、其余落详情）。
 */
@Composable
fun TvCardRow(
    title: String,
    badgeSourceId: String? = null,
    cards: List<HomeCard>,
    emptyText: String,
    onOpenItem: (HomeCard) -> Unit,
) {
    val palette = DvTheme.palette
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = palette.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (badgeSourceId != null) {
                Spacer(Modifier.width(8.dp))
                SourceBadge(badgeSourceId)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (cards.isEmpty()) {
            Text(text = emptyText, color = palette.faint, fontSize = 13.sp)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(cards, key = { it.itemId }) { card ->
                    TvRowCard(card, onOpenItem = { onOpenItem(card) })
                }
            }
        }
    }
}

/**
 * 聚合卡：竖版海报 + 源徽标 + 标题；续播卡（[HomeCard.remainingSeconds] > 0）
 * 换成 16:9 宽卡并带进度条 / 剩余时间角标（从 TvHome 移来，首页 / 发现共用）。
 */
@Composable
fun TvRowCard(card: HomeCard, onOpenItem: (HomeCard) -> Unit) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val resume = card.remainingSeconds > 0
    val width = if (resume) 160.dp else 96.dp
    val height = if (resume) 90.dp else 144.dp
    val shape = RoundedCornerShape(if (resume) 10.dp else 12.dp)
    Column(
        Modifier
            // 定宽：标题再长也在卡宽内省略，不把整行撑开。
            .width(width)
            .onFocusChanged { focused = it.isFocused }
            // OK 的落点由调用方路由（续播行 → 播放页，其余 → 详情页）。
            .clickable(interactionSource = interactionSource, indication = null) {
                onOpenItem(card)
            },
    ) {
        Box(Modifier.size(width, height).tvFocusRing(focused, shape)) {
            TvImage(
                path = card.posterPath,
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                widthPx = if (resume) 320 else 192,
            )
            SourceBadge(card.sourceId, Modifier.align(Alignment.TopStart).padding(6.dp))
            if (resume && card.progress > 0.0) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.Black.copy(alpha = 0.5f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(card.progress.coerceIn(0.0, 1.0).toFloat())
                            .fillMaxHeight()
                            .background(palette.accent),
                    )
                }
            }
            // 剩余时间角标：压在进度条上方右下角，续播卡专属。
            if (resume && card.remainingSeconds > 0) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 6.dp, bottom = 7.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        remainingLabel(card.remainingSeconds),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            card.title,
            color = palette.subtle,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (resume && !card.subtitle.isNullOrBlank()) {
            Text(
                card.subtitle.orEmpty(),
                color = palette.faint,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 剩余时间的短写法：不到 1 小时按分钟报，超过按「小时+分」。 */
fun remainingLabel(seconds: Long): String = when {
    seconds < 60 -> "剩 1 分钟"
    seconds < 3600 -> "剩 ${seconds / 60} 分钟"
    else -> "剩 ${seconds / 3600} 小时 ${seconds % 3600 / 60} 分"
}

// ------------------------------------------------------------------ 弹层共用件
// 源管理（TvSourceForm / TvSourceList）与设置页共用；设置页原有的弹层
// 原样搬到这里，视觉与 BACK 语义不变。

/** 弹层外壳：全屏压暗 + 居中卡片。BACK 由各弹层自己的 BackHandler 接。 */
@Composable
fun DialogShell(content: @Composable () -> Unit) {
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
fun TvDialogButton(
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

/** 档位选择弹层：居中卡片 + 可聚焦选项列表，初始焦点落当前档。 */
class TvPickerState(
    val title: String,
    val subtitle: String?,
    val options: List<String>,
    val selected: Int,
    val onPick: (Int) -> Unit,
)

@Composable
fun TvPickerDialog(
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
fun TvConfirmDialog(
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

/**
 * 文本输入弹层：标题 + 草稿实时回显 + [TvKeyboard]，OK 逐键输入、
 * 「完成」键保存（[onSave]），BACK 不保存直接收。
 *
 * 与源表单的键盘编辑态同一套惯例（不拉 IME、焦点自动落键盘首键）：
 * 弹层宽度按键盘三行最宽（数字行 763dp）给到 800dp，键不被裁。
 * [secret] 只影响回显（• 替代字符），不影响存储；[symbols] 开符号层
 * （地址 / 代理 / Token 这类要 `. : /` 的字段用）；[chinese] 开屏上
 * 拼音候选层（目前调用方都是 ASCII 字段，默认关）。
 */
@Composable
fun TvInputDialog(
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    symbols: Boolean = false,
    chinese: Boolean = false,
    secret: Boolean = false,
    confirmLabel: String = "完成",
) {
    val palette = DvTheme.palette
    var draft by remember { mutableStateOf(initial) }
    BackHandler(enabled = true) { onDismiss() }
    DialogShell {
        Column(Modifier.widthIn(max = 800.dp)) {
            Text(title, color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            // 草稿回显：空串给占位保证输入框「在」，secret 显示 •。
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceAlt, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    text = when {
                        draft.isEmpty() -> "在这里输入…"
                        secret -> "•".repeat(draft.length)
                        else -> draft
                    },
                    color = if (draft.isEmpty()) palette.faint else palette.text,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(16.dp))
            TvKeyboard(
                onType = { draft += it },
                onBackspace = { draft = draft.dropLast(1) },
                onClear = { draft = "" },
                onSearch = { onConfirm(draft) },
                symbols = symbols,
                chinese = chinese,
                confirmLabel = confirmLabel,
            )
        }
    }
}
