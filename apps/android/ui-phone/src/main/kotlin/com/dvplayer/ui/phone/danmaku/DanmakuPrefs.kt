package com.dvplayer.ui.phone.danmaku

import android.content.Context

/**
 * 弹幕的本地开关与显示区域。
 *
 * - [enabled]：进播放页时是否自动加载弹幕（默认关）。
 * - [areaPercent]：弹幕占画面高度的百分比（10–100，默认 50 = 半屏）。
 *
 * 和桌面端同一个口径：区域以画面高度百分比表示，改区域只重生成 ASS、不联网。
 * 播放中改设置是即时生效的（[PlaybackSession] 监听后重挂轨）。
 */
class DanmakuPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    var areaPercent: Int
        get() = clampArea(prefs.getInt(KEY_AREA, DEFAULT_AREA))
        set(value) {
            prefs.edit().putInt(KEY_AREA, clampArea(value)).apply()
        }

    companion object {
        private const val FILE = "dv_danmaku"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_AREA = "area_percent"

        const val DEFAULT_ENABLED = false
        const val DEFAULT_AREA = 50

        fun clampArea(value: Int?): Int = (value ?: DEFAULT_AREA).coerceIn(10, 100)
    }
}
