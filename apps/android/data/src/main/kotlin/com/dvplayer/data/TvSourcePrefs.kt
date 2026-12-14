package com.dvplayer.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * TV 端「当前源」偏好（TV 专用；手机侧首页按源进入，没有这个概念）。
 *
 * - 空 = 全部源：首页 / 观看页保持跨源聚合（默认，与源切换落地前一致）；
 * - 非空 = 当前源 id：首页与观看页只显示该源的数据（手动切源）。
 *
 * 与其它 Prefs 同款用 Compose state 包一层：源列表页切换后，TvApp 的重拉
 * LaunchedEffect 读到新值立刻刷新首页。存的 id 被删源删掉时，消费方
 * （HomeFeed / 观看页）按「不在 configs 里就当全部源」兜底，偏好本身不清。
 */
class TvSourcePrefs(context: Context) {

    companion object {
        private const val FILE = "dv_tv_source"
        private const val KEY_ACTIVE = "active_source_id"
    }

    private val sp = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 空串 = 全部源（跨源聚合）。 */
    var activeSourceId by mutableStateOf(sp.getString(KEY_ACTIVE, "").orEmpty())
        private set

    /** [sourceId] 置为当前源；空串 = 回到全部源。 */
    fun setActive(sourceId: String) {
        activeSourceId = sourceId
        sp.edit().putString(KEY_ACTIVE, sourceId).apply()
    }
}