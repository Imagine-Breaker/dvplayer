package com.dvplayer.ui.phone.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * 弹窗有自己的 window，Activity 里隐藏系统栏管不到它。
 *
 * 不处理的话，打开确认框那一下状态栏和导航栏会冒出来，全屏就断了。
 * 只给仍然用 `AlertDialog` 的地方（删除确认）用；底部抽屉是页面里的普通图层，不需要。
 */
@Composable
fun DialogFullscreen() {
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, view).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
