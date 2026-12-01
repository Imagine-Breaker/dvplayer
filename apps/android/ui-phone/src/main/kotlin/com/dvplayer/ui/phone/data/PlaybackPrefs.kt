package com.dvplayer.ui.phone.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * 播放相关的本地设置。
 *
 * 现在只有一项「播放缓冲」，和桌面端设置里的 `bufferSizeMb` 对齐：
 * mpv 的 `demuxer-max-bytes`、Media3 的 `targetBufferBytes` 都用它。
 * 改动在下一次新建播放会话时生效（播放中进不了设置页，所以不用热切换）。
 */
class PlaybackPrefs(context: Context) {

    companion object {
        private const val FILE = "dv_playback"
        private const val KEY_BUFFER_MB = "buffer_size_mb"
        const val DEFAULT_BUFFER_MB = 512
        val BufferOptions = listOf(256, 512, 1024, 2048, 4096)

        /** 「512 MB」/「2 GB」：设置页右侧的当前值。 */
        fun label(mb: Int): String =
            if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"
    }

    private val sp = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** MB；Compose 读得到，改完立即刷新设置页。 */
    var bufferSizeMb by mutableIntStateOf(
        sp.getInt(KEY_BUFFER_MB, DEFAULT_BUFFER_MB).coerceIn(128, 8192),
    )
        private set

    fun chooseBuffer(mb: Int) {
        val value = mb.coerceIn(128, 8192)
        bufferSizeMb = value
        sp.edit().putInt(KEY_BUFFER_MB, value).apply()
    }
}
