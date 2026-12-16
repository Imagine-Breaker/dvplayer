package com.dvplayer.ui.tv

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dvplayer.core.IptvSubscription
import com.dvplayer.design.DvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [TvLiveFormDialog] 的交互覆盖：键盘打字落字段、校验错误内联、开关与
 * 九档间隔、「仅保存 / 保存并刷新」的 onSave 调用契约（表单开合与
 * BACK 链路见 [TvLiveUiTest]）。
 *
 * 落盘口注入记录（不碰真核心）：onSave 收 (订阅, 是否刷新)；
 * [saveFailure] 非空时模拟核心报错，验证弹层留场 + 错误内联。
 * 打字走键盘键点击（不拉 IME），与真机 DPAD 逐键 OK 同一条回写链路。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvLiveFormDialogUiTest : TvScreenTestBase() {

    private val savedCalls = mutableListOf<Pair<IptvSubscription, Boolean>>()
    private var dismissCount = 0
    private var saveFailure: String? = null

    private fun renderForm(initial: IptvSubscription? = null) {
        compose.setContent {
            DvTheme(darkTheme = true) {
                TvLiveFormDialog(
                    initial = initial,
                    onDismiss = { dismissCount++ },
                    onSave = { subscription, refresh ->
                        saveFailure?.let { throw IllegalStateException(it) }
                        savedCalls += subscription to refresh
                    },
                )
            }
        }
        settle()
    }

    /** 逐键点击（键标签唯一；草稿回显与键重名时由调用方保证时序）。 */
    private fun typeKeys(vararg keys: String) {
        keys.forEach { key ->
            compose.onNodeWithText(key).performClick()
            settle()
        }
    }

    /** 键盘输一个合法链接：字母 → 符号层（`:` `/`）→ 回字母层 → 尾段。 */
    private fun typeUrlViaKeyboard(urlTail: Array<out String>, secure: Boolean) {
        compose.onNodeWithText("https://example.com/live.m3u").performClick()
        settle()
        typeKeys(*if (secure) arrayOf("h", "t", "t", "p", "s") else arrayOf("h", "t", "t", "p"))
        compose.onNodeWithText("符号").performClick()
        settle()
        typeKeys(":", "/", "/")
        compose.onNodeWithText("字母").performClick()
        settle()
        typeKeys(*urlTail)
        compose.onNodeWithText("完成").performClick()
        settle()
    }

    // ------------------------------------------------------------ 校验

    @Test
    fun `empty link submit surfaces inline error`() {
        renderForm()
        compose.onNodeWithText("保存并刷新").performClick()
        settle()
        compose.onNodeWithText("请填写配置链接。").assertExists()
        assertTrue("校验拦下后不应落盘", savedCalls.isEmpty())
    }

    @Test
    fun `non-http link surfaces prefix error`() {
        renderForm()
        // 配置链接字段 → 键盘输 ftp（不带协议头）→ 完成 → 提交被拦。
        compose.onNodeWithText("https://example.com/live.m3u").performClick()
        settle()
        typeKeys("f", "t", "p")
        compose.onNodeWithText("完成").performClick()
        settle()
        compose.onNodeWithText("保存并刷新").performClick()
        settle()
        compose.onNodeWithText("配置链接必须是 HTTP(S) 地址。").assertExists()
        assertTrue(savedCalls.isEmpty())
    }

    // ------------------------------------------------------------ 键盘打字

    @Test
    fun `keyboard typing writes the value back to the field`() {
        renderForm()
        compose.onNodeWithText("https://example.com/live.m3u").performClick()
        settle()
        // 键盘视图：字段标题上屏。
        compose.onNodeWithText("配置链接").assertExists()
        typeKeys("a", "b")
        // 草稿回显（单字符与键标签重名，只断言组合串）。
        compose.onNodeWithText("ab").assertExists()
        compose.onNodeWithText("完成").performClick()
        settle()
        // 回表单，字段行回写刚输入的值。
        compose.onNodeWithText("ab").assertExists()
        compose.onNodeWithText("配置链接 · 必填").assertExists()
    }

    // ------------------------------------------------------------ 开关与间隔档位

    @Test
    fun `auto refresh toggle hides and restores the interval row`() {
        renderForm()
        // 默认开自动刷新：间隔行在，值是当前档（1440 分钟 = 每 1 天）。
        compose.onNodeWithText("刷新间隔").assertExists()
        compose.onNodeWithText("每 1 天").assertExists()
        // 整行可点（同手机侧行级点击约定）：关自动刷新，间隔行收起。
        compose.onNodeWithText("自动刷新配置").performClick()
        settle()
        compose.onNodeWithText("刷新间隔").assertDoesNotExist()
        // 再点开：间隔行回来。
        compose.onNodeWithText("自动刷新配置").performClick()
        settle()
        compose.onNodeWithText("刷新间隔").assertExists()
    }

    @Test
    fun `interval picker lists nine tiers and writes the pick back`() {
        renderForm()
        compose.onNodeWithText("每 1 天").performClick()
        settle()
        // 九档选择弹层：首尾档都在（行标签与弹层标题重名，用档位文案断言）。
        compose.onNodeWithText("每 15 分钟").assertExists()
        compose.onNodeWithText("每 7 天").assertExists()
        compose.onNodeWithText("每 7 天").performClick()
        settle()
        // 弹层收起，间隔行落新档位。
        compose.onNodeWithText("每 7 天").assertExists()
        compose.onNodeWithText("每 1 天").assertDoesNotExist()
    }

    // ------------------------------------------------------------ 保存动作

    @Test
    fun `save only calls onSave without refresh and dismisses`() {
        renderForm()
        typeUrlViaKeyboard(urlTail = arrayOf("a"), secure = false)
        compose.onNodeWithText("仅保存").performClick()
        awaitUi { savedCalls.size == 1 }
        val (saved, refresh) = savedCalls.single()
        assertEquals("http://a", saved.url)
        assertFalse(refresh)
        // 新增订阅走核心默认值（自动刷新开、1440 分钟档）。
        assertTrue(saved.autoRefresh)
        assertEquals(24 * 60, saved.refreshMinutes)
        assertEquals(1, dismissCount)
    }

    @Test
    fun `save and refresh calls onSave with refresh`() {
        renderForm()
        typeUrlViaKeyboard(urlTail = arrayOf("a"), secure = true)
        compose.onNodeWithText("保存并刷新").performClick()
        awaitUi { savedCalls.size == 1 }
        val (saved, refresh) = savedCalls.single()
        assertEquals("https://a", saved.url)
        assertTrue(refresh)
        assertEquals(1, dismissCount)
    }

    @Test
    fun `save failure keeps the dialog and surfaces the error`() {
        saveFailure = "核心连不上订阅地址"
        renderForm()
        typeUrlViaKeyboard(urlTail = arrayOf("a"), secure = true)
        compose.onNodeWithText("仅保存").performClick()
        awaitUi {
            compose.onAllNodes(hasText("核心连不上订阅地址")).fetchSemanticsNodes().isNotEmpty()
        }
        // 错误内联 + 弹层留场（表单还在、没走 dismiss）。
        compose.onNodeWithText("核心连不上订阅地址").assertExists()
        compose.onNodeWithText("配置链接 · 必填").assertExists()
        assertEquals(0, dismissCount)
        assertTrue(savedCalls.isEmpty())
    }

    @Test
    fun `cancel dismisses without saving`() {
        renderForm()
        compose.onNodeWithText("取消").performClick()
        settle()
        assertEquals(1, dismissCount)
        assertTrue(savedCalls.isEmpty())
    }
}