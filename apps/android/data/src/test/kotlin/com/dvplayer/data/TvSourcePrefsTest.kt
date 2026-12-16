package com.dvplayer.data

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 端「当前源」偏好的持久化读写：空串 = 全部源（默认，跨源聚合），
 * 非空 = 只显示该源。断言分两层：实例内状态同步与跨实例持久化
 * （与 PlaybackPrefsTest 同款模式）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TvSourcePrefsTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("dv_tv_source", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `默认空串表示全部源`() {
        assertEquals("", TvSourcePrefs(context).activeSourceId)
    }

    @Test
    fun `setActive 后实例内状态同步`() {
        val prefs = TvSourcePrefs(context)
        prefs.setActive("s1")
        assertEquals("s1", prefs.activeSourceId)
    }

    @Test
    fun `choice survives a new instance`() {
        TvSourcePrefs(context).setActive("s2")
        assertEquals("s2", TvSourcePrefs(context).activeSourceId)
    }

    @Test
    fun `空串切回全部源并持久化`() {
        TvSourcePrefs(context).setActive("s1")
        TvSourcePrefs(context).setActive("")
        assertEquals("", TvSourcePrefs(context).activeSourceId)
    }
}
