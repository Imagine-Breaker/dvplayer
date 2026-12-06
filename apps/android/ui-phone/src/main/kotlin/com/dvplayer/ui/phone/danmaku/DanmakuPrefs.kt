package com.dvplayer.ui.phone.danmaku

import android.content.Context

/**
 * 弹幕的本地开关、显示区域与字号。
 *
 * - [enabled]：进播放页时是否自动加载弹幕（默认关）。
 * - [areaPercent]：弹幕占画面高度的百分比（10–100，默认 50 = 半屏）。
 * - [fontSize]：ASS 脚本字号（18–54，默认 24）；面板按 720p 基准显示 12–36 像素。
 *
 * 和桌面端同一个口径：区域以画面高度百分比表示；改区域 / 字号都只重新排版、
 * 不联网。播放中改设置是即时生效的（[PlaybackSession] 重新生成排版）。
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

    var fontSize: Int
        get() = clampFontSize(prefs.getInt(KEY_FONT_SIZE, DEFAULT_FONT_SIZE))
        set(value) {
            prefs.edit().putInt(KEY_FONT_SIZE, clampFontSize(value)).apply()
        }

    companion object {
        private const val FILE = "dv_danmaku"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_AREA = "area_percent"
        private const val KEY_FONT_SIZE = "font_size"

        const val DEFAULT_ENABLED = false
        const val DEFAULT_AREA = 50
        const val DEFAULT_FONT_SIZE = DanmakuAss.DEFAULT_FONT_SIZE

        fun clampArea(value: Int?): Int = (value ?: DEFAULT_AREA).coerceIn(10, 100)
        fun clampFontSize(value: Int?): Int =
            (value ?: DEFAULT_FONT_SIZE).coerceIn(DanmakuAss.MIN_FONT_SIZE, DanmakuAss.MAX_FONT_SIZE)
    }
}
