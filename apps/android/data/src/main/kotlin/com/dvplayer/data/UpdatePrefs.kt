package com.dvplayer.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 更新相关的本地配置：「下载加速」的 GitHub 代理前缀。
 *
 * 与桌面端同一套语义：空 = 直连；从没设置过时给默认值 [UpdateProxy.DEFAULT]；
 * 用户显式存了空串就尊重空值，不再补默认（否则关不掉代理）。
 */
class UpdatePrefs(context: Context) {

    companion object {
        private const val FILE = "dv_update"
        private const val KEY_GITHUB_PROXY = "github_proxy"
    }

    private val sp = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 当前生效的加速前缀；键没写过时返回默认值。 */
    var githubProxy by mutableStateOf(load())
        private set

    private fun load(): String =
        sp.getString(KEY_GITHUB_PROXY, UpdateProxy.DEFAULT) ?: UpdateProxy.DEFAULT

    /** 存去掉首尾空白的前缀；空串 = 直连。 */
    fun saveGithubProxy(value: String) {
        githubProxy = value.trim()
        sp.edit().putString(KEY_GITHUB_PROXY, githubProxy).apply()
    }
}