package com.dvplayer.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvplayer.core.IptvCore
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * TV 端直播页：订阅中心。
 *
 * 当前是空态骨架：订阅卡列表与频道浏览在后续批次落地，本期只给
 * 「添加订阅」入口与空态引导（空态视觉与 [TvEmptyHint] 同款：图标 +
 * 标题 + 一句话说明，因它自带 fillMaxSize 无法与按钮同列，按同款样式
 * 内联）。进页首焦点落「添加订阅」按钮。
 *
 * 订阅持久化独立于媒体源（[IptvCore]，核心 iptv.json 单文件），不进
 * 源管理；保存 / 刷新的口径同手机侧 IptvScreen（save → 可选 refresh）。
 */
@Composable
internal fun TvLiveScreen() {
    val context = LocalContext.current
    val palette = DvTheme.palette
    // 订阅读写走共享核心（同手机侧 IptvScreen 的实例口径；构造只记目录，
    // 首次调用才碰核心）。
    val core = remember(context) { IptvCore(context.filesDir.absolutePath) }
    var formOpen by remember { mutableStateOf(false) }
    // 进页首焦点落「添加订阅」：空态里主操作是唯一焦点目标。首帧焦点节点
    // 可能还没挂进焦点系统（requestFocus 落空或「成功但落空」，同 TvHome
    // 初始焦点一类问题），重试几轮；用户按过方向键接管后不再抢环。
    val addButtonFocus = remember { FocusRequester() }
    var userNavigated by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var tries = 0
        while (tries < 8 && !userNavigated) {
            runCatching { addButtonFocus.requestFocus() }
            tries++
            delay(150)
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
        Column(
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
        if (formOpen) {
            TvLiveFormDialog(
                onDismiss = { formOpen = false },
                onSave = { subscription, refresh ->
                    // save / refresh 是阻塞的网络与文件调用，走 IO；
                    // 失败抛错，弹层内联显示并留在原处。
                    withContext(Dispatchers.IO) {
                        val saved = core.save(subscription)
                        if (refresh) core.refresh(saved.id)
                    }
                },
            )
        }
    }
}