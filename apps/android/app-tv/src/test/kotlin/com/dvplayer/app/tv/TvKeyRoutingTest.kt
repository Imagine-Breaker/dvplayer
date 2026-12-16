package com.dvplayer.app.tv

import android.view.KeyEvent
import com.dvplayer.ui.tv.TvPlaybackUi
import com.dvplayer.ui.tv.TvTrackPanelKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放页键路由判定的单测：逐条钉住遥控器键语义——MENU 开合信息层、
 * OK 让位 / 重试 / 暂停、↓ 开选集抽屉、↑ 四级收起、←→ seek ±10s、
 * 会话缺失时的让位、非 ACTION_DOWN 放行。键语义或判定顺序的任何变化
 * 都先在这里红。
 */
class TvKeyRoutingTest {

    /** 假会话：只记调用，不碰引擎。 */
    private class FakeControls(
        override var errorText: String? = null,
        override var positionMs: Long = 0,
    ) : TvPlaybackControls {
        val calls = mutableListOf<String>()
        override fun togglePause() { calls += "togglePause" }
        override fun retry() { calls += "retry" }
        override fun seekTo(positionMs: Long) {
            calls += "seekTo:$positionMs"
            this.positionMs = positionMs
        }
        override fun cycleAudio(): Boolean {
            calls += "cycleAudio"
            return true
        }
    }

    private val down = KeyEvent.ACTION_DOWN

    // ------------------------------------------------------------ MENU 信息层

    @Test
    fun `MENU 开合信息层且消费`() {
        val ui = TvPlaybackUi()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_MENU, ui, null))
        assertTrue(ui.infoOpen)
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_MENU, ui, null))
        assertFalse(ui.infoOpen)
    }

    @Test
    fun `MENU 不需要会话`() {
        // 信息层开合与播放会话无关：会话为 null 也消费。
        val ui = TvPlaybackUi()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_MENU, ui, null))
        assertTrue(ui.infoOpen)
    }

    // ------------------------------------------------------------ OK 键

    @Test
    fun `OK 在抽屉开着时放行`() {
        val ui = TvPlaybackUi().apply { drawerOpen = true }
        val controls = FakeControls()
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, ui, controls))
        assertTrue(controls.calls.isEmpty())
    }

    @Test
    fun `OK 在面板开着时放行`() {
        val ui = TvPlaybackUi().apply { trackPanel = TvTrackPanelKind.AUDIO }
        val controls = FakeControls()
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, ui, controls))
        assertTrue(controls.calls.isEmpty())
    }

    @Test
    fun `OK 在焦点于控制条时放行`() {
        val ui = TvPlaybackUi().apply { barFocused = true }
        val controls = FakeControls()
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, ui, controls))
        assertTrue(controls.calls.isEmpty())
    }

    @Test
    fun `OK 在会话缺失时放行`() {
        val ui = TvPlaybackUi()
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, ui, null))
    }

    @Test
    fun `OK 有错误时重试`() {
        val ui = TvPlaybackUi()
        val controls = FakeControls(errorText = "解码失败")
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, ui, controls))
        assertEquals(listOf("retry"), controls.calls)
    }

    @Test
    fun `OK 无错误时切换暂停`() {
        val ui = TvPlaybackUi()
        val controls = FakeControls()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, ui, controls))
        assertEquals(listOf("togglePause"), controls.calls)
    }

    // ------------------------------------------------------------ ↓ 键

    @Test
    fun `DOWN 在抽屉或面板开着时放行`() {
        val drawerUi = TvPlaybackUi().apply { drawerOpen = true }
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, drawerUi, FakeControls()))
        val panelUi = TvPlaybackUi().apply { trackPanel = TvTrackPanelKind.SUBTITLE }
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, panelUi, FakeControls()))
    }

    @Test
    fun `第一下 DOWN 把焦点送进控制条不开抽屉`() {
        val ui = TvPlaybackUi().apply { episodesAvailable = true }
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, ui, FakeControls()))
        assertTrue(ui.focusBarRequested)
        assertFalse(ui.drawerOpen)
    }

    @Test
    fun `条内再按 DOWN 开抽屉`() {
        val ui = TvPlaybackUi().apply {
            episodesAvailable = true
            barFocused = true
        }
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, ui, FakeControls()))
        assertTrue(ui.drawerOpen)
    }

    @Test
    fun `条内再按 DOWN 没有选集不开抽屉`() {
        // 没有选集就不开，别弹空壳；键仍消费。
        val ui = TvPlaybackUi().apply {
            episodesAvailable = false
            barFocused = true
        }
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, ui, FakeControls()))
        assertFalse(ui.drawerOpen)
    }

    @Test
    fun `连按两次 DOWN 第二下开抽屉`() {
        // 第一下 ↓ 的 requestFocus 是异步的：第二下时 barFocused 可能还是 false，
        // focusBarRequested 为 true 也要当「已在条内」，不然快速双击抽屉永远不开。
        val ui = TvPlaybackUi().apply { episodesAvailable = true }
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, ui, FakeControls()))
        assertFalse(ui.barFocused)
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, ui, FakeControls()))
        assertTrue(ui.drawerOpen)
    }

    // ------------------------------------------------------------ ↑ 键

    @Test
    fun `UP 先收抽屉且焦点回控制条`() {
        // 抽屉从控制条里打开时 barFocused 还挂着 true：必须先判抽屉。
        val ui = TvPlaybackUi().apply {
            drawerOpen = true
            barFocused = true
        }
        val controls = FakeControls()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_UP, ui, controls))
        assertFalse(ui.drawerOpen)
        assertFalse(ui.barFocused)
        assertTrue(ui.focusBarRequested)
        assertTrue("收抽屉这一步不切音轨", controls.calls.isEmpty())
    }

    @Test
    fun `UP 收面板且焦点回控制条`() {
        val ui = TvPlaybackUi().apply { trackPanel = TvTrackPanelKind.AUDIO }
        val controls = FakeControls()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_UP, ui, controls))
        assertNull(ui.trackPanel)
        assertFalse(ui.barFocused)
        assertTrue(ui.focusBarRequested)
        assertTrue(controls.calls.isEmpty())
    }

    @Test
    fun `UP 在抽屉面板都没开时只去控制条焦点`() {
        val ui = TvPlaybackUi().apply { barFocused = true }
        val controls = FakeControls()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_UP, ui, controls))
        assertFalse(ui.barFocused)
        assertTrue("去了条焦点就不该切音轨", controls.calls.isEmpty())
    }

    @Test
    fun `UP 在条焦点也没有时循环音轨`() {
        val ui = TvPlaybackUi()
        val controls = FakeControls()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_UP, ui, controls))
        assertEquals(listOf("cycleAudio"), controls.calls)
    }

    @Test
    fun `UP 在会话缺失时仍消费键`() {
        val ui = TvPlaybackUi()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_UP, ui, null))
    }

    // ------------------------------------------------------------ ←→ 键

    @Test
    fun `右键快进 10 秒`() {
        val ui = TvPlaybackUi()
        val controls = FakeControls(positionMs = 65_000)
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_RIGHT, ui, controls))
        assertEquals(listOf("seekTo:75000"), controls.calls)
        assertEquals("快进 10s", ui.seekHint)
    }

    @Test
    fun `左键快退 10 秒`() {
        val ui = TvPlaybackUi()
        val controls = FakeControls(positionMs = 65_000)
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_LEFT, ui, controls))
        assertEquals(listOf("seekTo:55000"), controls.calls)
        assertEquals("快退 10s", ui.seekHint)
    }

    @Test
    fun `快退不低于零`() {
        val ui = TvPlaybackUi()
        val controls = FakeControls(positionMs = 5_000)
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_LEFT, ui, controls))
        assertEquals(listOf("seekTo:0"), controls.calls)
    }

    @Test
    fun `左右键在抽屉面板条焦点或会话缺失时放行`() {
        val drawerUi = TvPlaybackUi().apply { drawerOpen = true }
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_LEFT, drawerUi, FakeControls()))
        val panelUi = TvPlaybackUi().apply { trackPanel = TvTrackPanelKind.AUDIO }
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_RIGHT, panelUi, FakeControls()))
        val barUi = TvPlaybackUi().apply { barFocused = true }
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_LEFT, barUi, FakeControls()))
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_RIGHT, TvPlaybackUi(), null))
    }

    // ------------------------------------------------------------ 通用语义

    @Test
    fun `非 ACTION_DOWN 一律放行且不动状态`() {
        val ui = TvPlaybackUi()
        val controls = FakeControls()
        assertFalse(routeTvKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, ui, controls))
        assertFalse(routeTvKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU, ui, controls))
        assertEquals(0, ui.controlsTick)
        assertFalse(ui.infoOpen)
    }

    @Test
    fun `未处理的键放行但仍算控制条活动`() {
        // BACK 等不在这里消费（放行进默认链），但控制层要重新出现：
        // controlsTick 照加。
        val ui = TvPlaybackUi()
        val controls = FakeControls()
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_BACK, ui, controls))
        assertEquals(1, ui.controlsTick)
        assertTrue(controls.calls.isEmpty())
    }

    @Test
    fun `每次 ACTION_DOWN 都算控制条活动`() {
        val ui = TvPlaybackUi()
        routeTvKey(down, KeyEvent.KEYCODE_BACK, ui, null)
        routeTvKey(down, KeyEvent.KEYCODE_MENU, ui, null)
        assertEquals(2, ui.controlsTick)
    }

    // ------------------------------------------------------------ 直播直链（seek 禁用）

    @Test
    fun `直播下左右键吃掉不 seek`() {
        // 直播无时长语义：←→ 消费掉但不动会话、不出提示。
        val ui = TvPlaybackUi().apply { live = true }
        val controls = FakeControls(positionMs = 65_000)
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_RIGHT, ui, controls))
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_LEFT, ui, controls))
        assertTrue(controls.calls.isEmpty())
        assertNull(ui.seekHint)
    }

    @Test
    fun `直播下左右键在条焦点或会话缺失时仍放行`() {
        val liveUi = TvPlaybackUi().apply {
            live = true
            barFocused = true
        }
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_RIGHT, liveUi, FakeControls()))
        val nullControls = TvPlaybackUi().apply { live = true }
        assertFalse(routeTvKey(down, KeyEvent.KEYCODE_DPAD_LEFT, nullControls, null))
    }

    @Test
    fun `直播下 OK 暂停与重试照旧`() {
        val pauseUi = TvPlaybackUi().apply { live = true }
        val pauseControls = FakeControls()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, pauseUi, pauseControls))
        assertEquals(listOf("togglePause"), pauseControls.calls)

        val retryUi = TvPlaybackUi().apply { live = true }
        val retryControls = FakeControls(errorText = "流断了")
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_CENTER, retryUi, retryControls))
        assertEquals(listOf("retry"), retryControls.calls)
    }

    @Test
    fun `直播下 UP 音轨与 MENU 信息层照旧`() {
        val ui = TvPlaybackUi().apply { live = true }
        val controls = FakeControls()
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_UP, ui, controls))
        assertEquals(listOf("cycleAudio"), controls.calls)
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_MENU, ui, controls))
        assertTrue(ui.infoOpen)
    }

    @Test
    fun `直播下 DOWN 送焦点进控制条但不开选集抽屉`() {
        // 直播无选集（episodesAvailable 恒 false）：条内再按 ↓ 也不开抽屉。
        val ui = TvPlaybackUi().apply { live = true }
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, ui, FakeControls()))
        assertTrue(ui.focusBarRequested)
        assertFalse(ui.drawerOpen)
        ui.barFocused = true
        assertTrue(routeTvKey(down, KeyEvent.KEYCODE_DPAD_DOWN, ui, FakeControls()))
        assertFalse(ui.drawerOpen)
    }
}
