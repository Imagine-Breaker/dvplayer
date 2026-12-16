package com.dvplayer.ui.tv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 基础组件的交互契约（仅 Compose 层）：开关翻转递出取反值、胶囊点击与
 * 条数徽标的显隐（0 / null 不露数）、空态提示双行文案、行内文字按钮回调、
 * 源徽标按仓库配置出名称（未知 id 兜底「源」）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvKitUiTest : TvScreenTestBase() {

    private lateinit var repo: FakeDvRepo

    @Before
    fun setUp() {
        clearTvTestState(context)
        repo = FakeDvRepo(context)
    }

    // ------------------------------------------------------------ TvSwitch

    /** 开关无文本语义：此组合里只有它一个可点节点。 */
    private val onlyClickable = SemanticsMatcher("clickable without text") { node ->
        SemanticsActions.OnClick in node.config &&
            SemanticsProperties.Text !in node.config
    }

    @Test
    fun `switch click reports the flipped value`() {
        var on = false
        val received = mutableListOf<Boolean>()
        compose.setContent {
            DvTheme(darkTheme = true) {
                TvSwitch(on = on) { next -> received += next }
            }
        }
        compose.onNode(onlyClickable).performClick()
        settle()
        assertEquals(listOf(true), received)
        compose.onNode(onlyClickable).performClick()
        settle()
        // 外部状态没跟上（on 仍 false）：第二次点击仍递出取反值 true。
        assertEquals(listOf(true, true), received)
    }

    @Test
    fun `switch driven by state flips back and forth`() {
        val on = mutableStateOf(false)
        compose.setContent {
            DvTheme(darkTheme = true) {
                TvSwitch(on = on.value) { next -> on.value = next }
            }
        }
        compose.onNode(onlyClickable).performClick()
        settle()
        assertEquals(true, on.value)
        compose.onNode(onlyClickable).performClick()
        settle()
        assertEquals(false, on.value)
    }

    // ------------------------------------------------------------ TvPill

    @Test
    fun `pill click reports and badge shows only positive counts`() {
        var clicks = 0
        compose.setContent {
            DvTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column {
                    TvPill(text = "继续观看", selected = true, badge = 3, onClick = { clicks++ })
                    TvPill(text = "观看历史", selected = false, badge = 0, onClick = { clicks++ })
                    TvPill(text = "无徽标", selected = false, badge = null, onClick = { clicks++ })
                }
            }
        }
        compose.onNodeWithText("继续观看").assertExists()
        compose.onNodeWithText("3").assertExists()
        // 0 与 null 都不露数：「观看历史」「无徽标」旁没有数字节点。
        compose.onNodeWithText("0").assertDoesNotExist()
        compose.onNodeWithText("观看历史").performClick()
        compose.onNodeWithText("继续观看").performClick()
        compose.onNodeWithText("无徽标").performClick()
        assertEquals(3, clicks)
    }

    // ------------------------------------------------------------ TvEmptyHint / TvBarAction

    @Test
    fun `empty hint shows title and message`() {
        compose.setContent {
            DvTheme(darkTheme = true) {
                TvEmptyHint(DvGlyph.Media, "还没有内容", "先去添加一个媒体源")
            }
        }
        compose.onNodeWithText("还没有内容").assertExists()
        compose.onNodeWithText("先去添加一个媒体源").assertExists()
    }

    @Test
    fun `bar action click reports`() {
        var clicks = 0
        compose.setContent {
            DvTheme(darkTheme = true) {
                TvBarAction(text = "清除", onClick = { clicks++ })
            }
        }
        compose.onNodeWithText("清除").performClick()
        assertEquals(1, clicks)
    }

    // ------------------------------------------------------------ SourceBadge

    @Test
    fun `source badge shows configured name and falls back for unknown ids`() {
        repo.seedSource("s1", "客厅")
        compose.setContent {
            CompositionLocalProvider(LocalDvRepo provides repo) {
                DvTheme(darkTheme = true) {
                    androidx.compose.foundation.layout.Column {
                        SourceBadge("s1")
                        SourceBadge("missing")
                    }
                }
            }
        }
        compose.onNodeWithText("客厅").assertExists()
        // 未知 id 兜底「源」，不抛不空白。
        compose.onNodeWithText("源").assertExists()
    }
}
