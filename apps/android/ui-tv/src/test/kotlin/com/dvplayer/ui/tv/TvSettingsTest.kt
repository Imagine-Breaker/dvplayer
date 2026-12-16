package com.dvplayer.ui.tv

import android.content.Context
import com.dvplayer.data.DiscoverPrefs
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 设置页纯逻辑的单测：更新弹层的体积文案进位口径（KB 整除、MB 四舍五入、
 * GB 保留一位小数），「发现」设置表单各字段的初始草稿取值。
 * discoverInitial 依赖 SharedPreferences，走 Robolectric 真实现（:data 同款）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TvSettingsTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearDiscoverPrefs() {
        context.getSharedPreferences("dv_discover", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `不到一 KB 显 0 KB`() {
        assertEquals("0 KB", sizeLabel(0))
        assertEquals("0 KB", sizeLabel(512))
        assertEquals("0 KB", sizeLabel(1023))
    }

    @Test
    fun `KB 档整除不进位`() {
        assertEquals("1 KB", sizeLabel(1024))
        // 1536 字节 = 1.5 KB：整除显 1，不虚报。
        assertEquals("1 KB", sizeLabel(1536))
        assertEquals("1023 KB", sizeLabel(1024 * 1024 - 1))
    }

    @Test
    fun `MB 档四舍五入`() {
        assertEquals("1 MB", sizeLabel(1024 * 1024))
        assertEquals("5 MB", sizeLabel(5L * 1024 * 1024))
        // 1.5 MB 四舍五入进位。
        assertEquals("2 MB", sizeLabel(1536 * 1024))
        // GB 门槛前一字节：仍按 MB 报（1024 MB 也如实显示）。
        assertEquals("1024 MB", sizeLabel(1024L * 1024 * 1024 - 1))
    }

    @Test
    fun `GB 档保留一位小数`() {
        assertEquals("1.0 GB", sizeLabel(1024L * 1024 * 1024))
        assertEquals("2.5 GB", sizeLabel(2560L * 1024 * 1024))
    }

    // ------------------------------------------------------------ discoverInitial

    @Test
    fun `discoverInitial 各字段读各自的值`() {
        val prefs = DiscoverPrefs(context)
        prefs.saveTmdb("  key1  ", " proxy1 ")
        prefs.savePilot("http://pilot.example/", " token1 ")
        assertEquals("key1", discoverInitial(TvDiscoverField.TmdbKey, prefs))
        assertEquals("proxy1", discoverInitial(TvDiscoverField.TmdbProxy, prefs))
        // savePilot 会剥掉 URL 尾斜杠，草稿读到的就是剥完的值。
        assertEquals("http://pilot.example", discoverInitial(TvDiscoverField.PilotUrl, prefs))
        assertEquals("token1", discoverInitial(TvDiscoverField.PilotToken, prefs))
    }

    @Test
    fun `discoverInitial 默认全空`() {
        val prefs = DiscoverPrefs(context)
        for (field in TvDiscoverField.entries) {
            assertEquals("", discoverInitial(field, prefs))
        }
    }
}
