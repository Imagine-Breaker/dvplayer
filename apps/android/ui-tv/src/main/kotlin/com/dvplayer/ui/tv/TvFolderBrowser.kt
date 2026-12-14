package com.dvplayer.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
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
import androidx.compose.material3.Text
import com.dvplayer.design.DvTheme
import java.io.File

/**
 * TV 应用内目录浏览器：本地源「选择文件夹」的主路径。
 *
 * 多数 TV 盒子没有系统文件选择器（无 documents UI），SAF picker 不能作依赖，
 * 浏览必须在应用内做：从应用可读的根（私有目录、共享存储公开目录）进入，
 * 逐级进目录、把「当前目录」选为源路径。DPAD 全程可操作，焦点环 2dp 主色，
 * BACK 语义与现有弹层一致：目录里先回上一层，根层回根列表，根列表才关弹层。
 */

/** 一个可进入的根目录：[path] 绝对路径，[label] 给用户的说法。 */
data class TvBrowseRoot(val path: String, val label: String)

/**
 * TV 端可浏览的根：应用私有目录一定在；共享存储的公开目录看设备给不给读
 * （listFiles 非 null 才算）——读不到就不列，不做假入口。
 */
fun tvBrowsableRoots(context: android.content.Context): List<TvBrowseRoot> = buildList {
    val priv = context.filesDir
    if (priv.isDirectory && priv.listFiles() != null) {
        add(TvBrowseRoot(priv.absolutePath, "应用私有目录"))
    }
    context.getExternalFilesDir(null)?.let { ext ->
        if (ext.isDirectory && ext.listFiles() != null) {
            add(TvBrowseRoot(ext.absolutePath, "共享存储·应用目录"))
        }
    }
    for (pub in listOf("/storage/emulated/0", "/storage/usbotg", "/mnt/sdcard")) {
        val f = File(pub)
        if (f.isDirectory && f.listFiles() != null) {
            add(TvBrowseRoot(pub, "共享存储"))
        }
    }
}.distinctBy { it.path }

/**
 * [dir] 下可直接进入的子目录：存在、是目录、非隐藏、读得动，按名字排序。
 * 读不到（无权限）或不存在返回空表——浏览器里空目录显示「空目录」提示。
 */
internal fun tvFolderEntries(dir: File): List<File> =
    dir.listFiles()
        ?.filter { it.isDirectory && !it.name.startsWith(".") }
        ?.sortedBy { it.name.lowercase() }
        ?: emptyList()

/**
 * 目录浏览器弹层：根列表 ↔ 目录两级视图 + 「选择当前目录 / 取消」。
 *
 * [initialDir] 非空且可读时直接浏览到该目录（编辑场景），否则从根列表进。
 * 选中把绝对路径回调给表单回填；BACK 见 [BackHandler] 里的层级语义。
 */
@Composable
fun TvFolderBrowserDialog(
    initialDir: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val palette = DvTheme.palette
    val roots = remember { tvBrowsableRoots(context) }
    // 编辑进来时直接落在已有目录；新增从根列表进。
    val start = remember {
        initialDir?.takeIf { it.isNotEmpty() }?.let { candidate ->
            val f = File(candidate)
            if (f.isDirectory && f.listFiles() != null) candidate else null
        }
    }
    var current by remember { mutableStateOf(start) }
    // 进入的根（或起始目录）：「上一层」最多退到这里，不往系统目录里钻。
    var rootBase by remember { mutableStateOf(start) }

    val dir = current?.let { File(it) }
    val entries = remember(current) { dir?.let(::tvFolderEntries) ?: emptyList() }
    val parent = dir?.parentFile
    val canUp = run {
        val base = rootBase
        val p = parent
        p != null && base != null && p.absolutePath != base && p.absolutePath.startsWith(base)
    }

    BackHandler(enabled = true) {
        when {
            canUp -> current = parent!!.absolutePath
            dir != null -> current = null
            else -> onDismiss()
        }
    }

    val rowFocus = remember { mutableStateMapOf<String, FocusRequester>() }
    fun focusFor(key: String): FocusRequester = rowFocus.getOrPut(key) { FocusRequester() }
    val upKey = "__up__"
    val pickFocus = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(current, canUp, entries.size) {
        // 初始焦点落第一行（上一层 / 第一个子目录 / 第一个根）；没行可落时落选择按钮。
        val targetKey = when {
            current == null -> roots.firstOrNull()?.path
            canUp -> upKey
            else -> entries.firstOrNull()?.absolutePath
        }
        val landed = targetKey
            ?.let { runCatching { focusFor(it).requestFocus() }.isSuccess }
            ?: false
        if (!landed) runCatching { pickFocus.requestFocus() }
    }

    DialogShell {
        Column(
            Modifier
                .widthIn(max = 860.dp)
                .heightIn(max = 500.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "选择文件夹",
                    color = palette.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    current ?: "应用可读的根目录",
                    color = palette.faint,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            if (current == null) {
                LazyColumn(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(roots, key = { it.path }) { root ->
                        TvBrowserRow(
                            title = root.label,
                            subtitle = root.path,
                            focusRequester = focusFor(root.path),
                            onClick = {
                                current = root.path
                                rootBase = root.path
                            },
                        )
                    }
                }
                if (roots.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Text("没有可读的目录", color = palette.faint, fontSize = 13.sp)
                    }
                }
            } else {
                LazyColumn(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (canUp) {
                        item(key = upKey) {
                            TvBrowserRow(
                                title = "上一层",
                                subtitle = parent!!.absolutePath,
                                focusRequester = focusFor(upKey),
                                onClick = { current = parent.absolutePath },
                            )
                        }
                    }
                    items(entries, key = { it.absolutePath }) { entry ->
                        TvBrowserRow(
                            title = entry.name,
                            subtitle = null,
                            focusRequester = focusFor(entry.absolutePath),
                            onClick = { current = entry.absolutePath },
                        )
                    }
                    if (entries.isEmpty() && !canUp) {
                        item {
                            Text(
                                "空目录",
                                color = palette.faint,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val pickedDir = current
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvFormButton(
                    text = "选择当前目录",
                    accent = true,
                    enabled = pickedDir != null,
                    onClick = { pickedDir?.let(onPick) },
                    modifier = Modifier
                        .weight(1f)
                        .then(if (pickedDir == null) Modifier else Modifier.focusRequester(pickFocus)),
                )
                TvFormButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 浏览器里的一行：目录名（或根说法）+ 右侧浅色路径；焦点环 2dp 主色。 */
@Composable
private fun TvBrowserRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val palette = DvTheme.palette
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(9.dp)
    Row(
        Modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .background(if (focused) palette.glass else androidx.compose.ui.graphics.Color.Transparent, shape)
            .tvFocusRing(focused, shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = palette.text,
            fontSize = 14.sp,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (subtitle != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                subtitle,
                color = palette.faint,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}