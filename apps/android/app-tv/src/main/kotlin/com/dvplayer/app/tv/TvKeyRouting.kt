package com.dvplayer.app.tv

import android.view.KeyEvent
import com.dvplayer.ui.tv.TvPlaybackUi

/**
 * 播放页键路由需要的会话操作。[TvPlaybackSession] 实现它；单测用假实现
 * 替换会话，钉住 [routeTvKey] 的判定（键语义变化必须先过这里的测试）。
 */
interface TvPlaybackControls {
    /** 当前错误文案；null = 没有错误。有错时 OK 键走重试。 */
    val errorText: String?

    /** 当前播放位置（毫秒），←→ 键 seek 用。 */
    val positionMs: Long

    fun togglePause()

    fun retry()

    fun seekTo(positionMs: Long)

    /** 音轨循环切换（↑ 键）。 */
    fun cycleAudio(): Boolean
}

/**
 * 播放页物理键路由的纯函数（自 [TvPlaybackActivity.handleTvKey] 提出，
 * 判定顺序保持一致）。返回 true = 该键被消费、不进默认分发链；false =
 * 放行进默认链（View 树 / Compose 焦点系统 / OnBackPressedDispatcher）。
 * 抽屉关着时全部吃掉，开着时放给焦点系统。
 *
 * [action] / [keyCode] 取 [KeyEvent] 的 ACTION_DOWN / KEYCODE_* 值；
 * [ui] 是键位分发和 Compose 共用的 UI 状态（[TvPlaybackUi]）。
 * [ui.live]（直播直链模式）时 ←→ seek 键禁用（直播无时长语义）。
 */
internal fun routeTvKey(
    action: Int,
    keyCode: Int,
    ui: TvPlaybackUi,
    controls: TvPlaybackControls?,
): Boolean {
    if (action != KeyEvent.ACTION_DOWN) return false
    ui.controlsTick++
    when (keyCode) {
        KeyEvent.KEYCODE_MENU -> {
            ui.infoOpen = !ui.infoOpen
            return true
        }

        KeyEvent.KEYCODE_DPAD_CENTER -> {
            // 焦点在控制条 / 面板里时 OK 是「激活胶囊 / 选轨」，交给 Compose 焦点系统。
            if (ui.drawerOpen || ui.trackPanel != null || ui.barFocused || controls == null) {
                return false
            }
            if (controls.errorText != null) controls.retry() else controls.togglePause()
            return true
        }

        KeyEvent.KEYCODE_DPAD_DOWN -> {
            if (ui.drawerOpen || ui.trackPanel != null) return false
            // 控制条里再按一次 ↓：开选集抽屉；没有选集就不开，别弹空壳。
            // 第一下 ↓ 的 requestFocus 是异步的：连按两下时第二下可能还落在
            // 「焦点请求中」，把 focusBarRequested 也当「已在条内」，
            // 不然快速双击永远只算第一下、抽屉永远不开。
            if (ui.barFocused || ui.focusBarRequested) {
                if (ui.episodesAvailable) ui.drawerOpen = true
                return true
            }
            // 把焦点送进控制条：屏幕等胶囊组合完再真正 requestFocus。
            ui.focusBarRequested = true
            return true
        }

        KeyEvent.KEYCODE_DPAD_UP -> {
            // 抽屉优先：抽屉从控制条里打开时 barFocused 还挂着 true，
            // 先判抽屉，不然第一下 ↑ 只清了 barFocused、抽屉收不起来。
            if (ui.drawerOpen) {
                // 收抽屉后焦点回控制条，别悬空。
                ui.drawerOpen = false
                ui.barFocused = false
                ui.focusBarRequested = true
            } else if (ui.trackPanel != null) {
                // 收面板后焦点回控制条，别悬空。
                ui.trackPanel = null
                ui.barFocused = false
                ui.focusBarRequested = true
            } else if (ui.barFocused) {
                ui.barFocused = false
            } else {
                controls?.cycleAudio()
            }
            return true
        }

        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
            if (ui.drawerOpen || ui.trackPanel != null || ui.barFocused || controls == null) {
                return false
            }
            // 直播直链没有时长语义：seek 键吃掉不做任何事。
            if (ui.live) return true
            val delta = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10_000L else 10_000L
            val target = (controls.positionMs + delta).coerceAtLeast(0)
            controls.seekTo(target)
            ui.seekHint = if (delta < 0) "快退 10s" else "快进 10s"
            return true
        }
    }
    return false
}
