package com.dvplayer.ui.tv

import android.view.KeyEvent

/**
 * 遥控器导航键的路由口径（纯函数，单测钉住）：
 *
 * - [KeyEvent.KEYCODE_MENU] → 开合侧边抽屉（应用内导航）；
 * - 设置键码 → 应用内设置页（[TvSettingsScreen]）：标准 [KeyEvent.KEYCODE_SETTINGS]
 *   在当前 compileSdk（36）里是 176；部分平台文档与老遥控器固件按 175 上报，
 *   两个码都收。个别厂商遥控器另发自定义设置键码时往 [SETTINGS_KEY_CODES] 里补。
 *
 * 消费口径：Activity 的 window.callback 包装层只消费 ACTION_DOWN，UP 放行给
 * 默认链；同一键码不在两层里重复消费（包装层吃掉后 Compose 收不到）。
 */
enum class TvNavKey { Drawer, SettingsPage }

/** 设置键码集合：标准键 175 / 176 两种上报口径都算设置键。 */
internal val SETTINGS_KEY_CODES = setOf(175, 176)

/** 方向键：「用户已接管焦点」的判定口径（首页初始焦点重试据此让位）。 */
internal val DPAD_KEY_CODES = setOf(
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
)

/** 导航键路由：非导航键返回 null（放行进默认分发链）。app 侧拦截层调用。 */
fun tvNavKeyFor(keyCode: Int): TvNavKey? = when (keyCode) {
    KeyEvent.KEYCODE_MENU -> TvNavKey.Drawer
    in SETTINGS_KEY_CODES -> TvNavKey.SettingsPage
    else -> null
}

/**
 * 遥控器导航键根拦截 hook：Activity 的 window.callback 包装层（app 侧
 * [wrapWindowKeys]）在键事件链最上游调它。ui-tv 不依赖 app 模块，方向反过来
 * 由 app 侧引用本对象。
 */
object TvKeyHook {
    /** 菜单键：开合侧边抽屉。 */
    var onMenuKey: (() -> Unit)? = null

    /** 设置键：进应用内设置页。 */
    var onSettingsKey: (() -> Unit)? = null
}