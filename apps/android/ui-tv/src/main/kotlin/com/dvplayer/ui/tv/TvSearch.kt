package com.dvplayer.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.Text
import com.dvplayer.data.SearchPrefs
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import com.dvplayer.data.runCatchingNoCancellation
import kotlinx.coroutines.delay

/**
 * TV 搜索页：搜索框 + 屏幕键盘（[TvKeyboard]）+ 结果网格，DPAD 全程可操作，
 * 不依赖 IME。搜索管线与手机侧 SearchScreen 同一条：300ms 防抖 →
 * [com.dvplayer.data.DvRepository.search] 全源搜索 → 历史词落 [SearchPrefs]。
 *
 * 两种模式：
 * - 输入模式（默认）：搜索框 + 键盘，OK 落键、「搜索」键收键盘看结果；
 * - 结果模式：搜索框 + 历史词（空词时）或结果网格，OK 落详情（路由约定）。
 *
 * 搜索框不是文本框——输入只走屏幕键盘（BasicTextField 在 TV 上 OK 会拉
 * IME，违背「不依赖 IME」的口径）；硬件键盘输入不在本轮范围。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvSearchScreen(search: SearchPrefs, onOpenDetail: (String) -> Unit) {
    val repo = LocalDvRepo.current
    val palette = DvTheme.palette
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<com.dvplayer.core.MediaItem>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var inputOpen by remember { mutableStateOf(true) }

    // 输入模式里 BACK 先收键盘，根级的「非首页回首页」由 TvRoot 兜底。
    BackHandler(enabled = inputOpen) { inputOpen = false }

    // 300ms 防抖：每敲一个字都打一次全源搜索，Emby 上会很慢（同手机侧）。
    androidx.compose.runtime.LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            results = emptyList()
            searching = false
            searched = false
            error = null
            return@LaunchedEffect
        }
        // 防抖起点就置「搜索中」并清掉上一轮结果：结果区在防抖等待与
        // 搜索期间显示加载文案，不拿旧网格冒充本轮（源慢时像卡死）。
        results = emptyList()
        searched = false
        searching = true
        delay(300)
        // 防抖结束才算一次真正的搜索：只记最终词，不记每个中间输入。
        search.remember(q)
        runCatchingNoCancellation { repo.search(q) }
            .onSuccess {
                results = it.items
                error = if (it.failed.isNotEmpty()) {
                    "有 ${it.failed.size} 个源没响应"
                } else {
                    null
                }
            }
            .onFailure { error = it.message }
        searching = false
        searched = true
    }

    // 收键盘后的落焦：有结果落第一张卡，没结果落「输入/收起」胶囊。
    val landingFocus = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(inputOpen, results.isEmpty()) {
        if (!inputOpen) runCatching { landingFocus.requestFocus() }
    }

    Column(Modifier.fillMaxSize()) {
        // ------------------------------------------------------------ 搜索框
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .background(palette.surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DvGlyph(DvGlyph.Search, tint = palette.faint, sizeDp = 15)
            Spacer(Modifier.width(9.dp))
            if (query.isEmpty()) {
                Text("搜索剧集、电影、演员", color = palette.faint, fontSize = 15.sp)
            } else {
                Text(
                    query,
                    color = palette.text,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (query.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                TvBarAction(text = "清除") { query = "" }
            }
            Spacer(Modifier.weight(1f))
            TvBarAction(
                text = if (inputOpen) "收起" else "输入",
                focusRequester = if (!inputOpen && results.isEmpty()) landingFocus else null,
                onClick = { inputOpen = !inputOpen },
            )
        }
        Spacer(Modifier.height(16.dp))

        if (inputOpen) {
            // ------------------------------------------------------------ 键盘
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvKeyboard(
                    onType = { query += it },
                    onBackspace = { query = query.dropLast(1) },
                    onClear = { query = "" },
                    onSearch = { inputOpen = false },
                    chinese = true,
                )
            }
        } else {
            // ------------------------------------------------------------ 结果区
            val showHistory = query.isBlank() && !searched && search.history.isNotEmpty()
            when {
                showHistory -> HistoryBlock(
                    history = search.history,
                    onPick = { query = it },
                    onClearHistory = { search.clear() },
                )
                searching && results.isEmpty() -> CenterText("搜索中…")
                searched && results.isEmpty() -> CenterText(
                    error ?: "没有找到「$query」",
                    color = if (error != null) palette.danger else palette.faint,
                )
                else -> Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${results.size} 个结果",
                            color = palette.muted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (error != null) {
                            Spacer(Modifier.width(8.dp))
                            Text(error!!, color = palette.warning, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 124.dp),
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(results, key = { it.id }) { item ->
                            TvPosterCard(
                                item = item,
                                onClick = { onOpenDetail(item.id) },
                                modifier = Modifier.fillMaxWidth(),
                                focusRequester =
                                    if (results.firstOrNull()?.id == item.id) landingFocus else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 历史词块：标题 + 清空 + 词胶囊（同手机侧「搜索历史」的口径）。 */
@Composable
private fun HistoryBlock(
    history: List<String>,
    onPick: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    val palette = DvTheme.palette
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("搜索历史", color = palette.faint, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TvBarAction(text = "清空", onClick = onClearHistory)
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            history.forEach { word ->
                TvPill(text = word, selected = false, onClick = { onPick(word) })
            }
        }
    }
}

@Composable
private fun CenterText(text: String, color: Color? = null) {
    val palette = DvTheme.palette
    Box(Modifier.fillMaxSize().padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = color ?: palette.muted, fontSize = 14.sp)
    }
}