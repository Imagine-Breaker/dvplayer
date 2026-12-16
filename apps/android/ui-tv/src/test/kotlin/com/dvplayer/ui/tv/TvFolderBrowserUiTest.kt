package com.dvplayer.ui.tv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dvplayer.design.DvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 目录浏览器的链路覆盖：根列表 → 逐级进目录 → 选当前目录回填，「上一层」
 * 与 BACK 的层级语义（目录里先回上一层、根层回根列表、根列表才关弹层）、
 * 空目录提示、编辑态 initialDir 直达与坏路径回退、隐藏目录 / 文件不列。
 *
 * 目录结构建在 Robolectric 的 filesDir 真文件系统里（tvBrowsableRoots 一定
 * 收应用私有目录），不 mock、不出网络。tvFolderEntries 的纯函数口径已在
 * TvSourceFormTest 覆盖，这里只钉浏览器渲染与导航。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvFolderBrowserUiTest : TvScreenTestBase() {

    private lateinit var alpha: File
    private lateinit var beta: File
    private lateinit var emptyDir: File

    private var picked: String? = null
    private var dismissed = 0

    @Before
    fun setUp() {
        clearTvTestState(context)
        alpha = File(context.filesDir, "alpha").apply { mkdirs() }
        beta = File(alpha, "beta").apply { mkdirs() }
        File(alpha, ".hidden").mkdirs()
        File(alpha, "file.txt").writeText("x")
        emptyDir = File(context.filesDir, "emptydir").apply { mkdirs() }
    }

    private fun renderBrowser(initialDir: String? = null) {
        compose.setContent {
            DvTheme(darkTheme = true) {
                TvFolderBrowserDialog(
                    initialDir = initialDir,
                    onPick = { picked = it },
                    onDismiss = { dismissed++ },
                )
            }
        }
    }

    /** 从根列表进应用私有目录，再进 alpha。 */
    private fun enterAlpha() {
        compose.onNodeWithText("应用私有目录").performClick()
        settle()
        compose.onNodeWithText("alpha").performClick()
        settle()
    }

    @Test
    fun `root list shows browsable roots and pick is inert at root`() {
        renderBrowser()
        compose.onNodeWithText("选择文件夹").assertExists()
        compose.onNodeWithText("应用可读的根目录").assertExists()
        // 应用私有目录一定可读：根里必须有它。
        compose.onNodeWithText("应用私有目录").assertExists()
        // 根层没有「当前目录」：选择钮在但点了不回调。
        compose.onNodeWithText("选择当前目录").performClick()
        settle()
        assertNull(picked)
        compose.onNodeWithText("取消").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `enter a root then pick the current directory`() {
        renderBrowser()
        compose.onNodeWithText("应用私有目录").performClick()
        settle()
        // 进了根：路径上屏，子目录列出来。
        compose.onNodeWithText(context.filesDir.absolutePath).assertExists()
        compose.onNodeWithText("alpha").assertExists()
        compose.onNodeWithText("alpha").performClick()
        settle()
        compose.onNodeWithText(alpha.absolutePath).assertExists()
        compose.onNodeWithText("beta").assertExists()
        compose.onNodeWithText("选择当前目录").performClick()
        settle()
        assertEquals(alpha.absolutePath, picked)
    }

    @Test
    fun `hidden dirs and plain files are not listed`() {
        renderBrowser()
        enterAlpha()
        compose.onNodeWithText("beta").assertExists()
        compose.onNodeWithText(".hidden").assertDoesNotExist()
        compose.onNodeWithText("file.txt").assertDoesNotExist()
    }

    @Test
    fun `up row appears two levels deep and goes back one level`() {
        renderBrowser()
        compose.onNodeWithText("应用私有目录").performClick()
        settle()
        compose.onNodeWithText("alpha").performClick()
        settle()
        // alpha 是根的直属子目录：没有上一层（不往系统目录里钻）。
        compose.onNodeWithText("上一层").assertDoesNotExist()
        compose.onNodeWithText("beta").performClick()
        settle()
        // 两层深：上一层出现，目标是 alpha。
        compose.onNodeWithText("上一层").assertExists()
        compose.onNodeWithText("上一层").performClick()
        settle()
        // 回到 alpha：上一层撤下，beta 重新列在条目里。
        compose.onNodeWithText(alpha.absolutePath).assertExists()
        compose.onNodeWithText("上一层").assertDoesNotExist()
        compose.onNodeWithText("beta").assertExists()
    }

    @Test
    fun `back walks up levels then dismisses from the root list`() {
        renderBrowser()
        compose.onNodeWithText("应用私有目录").performClick()
        settle()
        compose.onNodeWithText("alpha").performClick()
        settle()
        compose.onNodeWithText("beta").performClick()
        settle()
        // BACK ①：beta → alpha。
        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        compose.onNodeWithText(alpha.absolutePath).assertExists()
        // BACK ②：alpha → 根列表（alpha 是根的直属子目录，直接回根）。
        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        compose.onNodeWithText("应用可读的根目录").assertExists()
        compose.onNodeWithText("应用私有目录").assertExists()
        // BACK ③：根列表才关弹层。
        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        assertEquals(1, dismissed)
    }

    @Test
    fun `empty dir shows the hint and can still be picked`() {
        renderBrowser()
        compose.onNodeWithText("应用私有目录").performClick()
        settle()
        compose.onNodeWithText("emptydir").performClick()
        settle()
        compose.onNodeWithText("空目录").assertExists()
        compose.onNodeWithText("选择当前目录").performClick()
        settle()
        assertEquals(emptyDir.absolutePath, picked)
    }

    @Test
    fun `initial dir starts inside it without the root list`() {
        renderBrowser(initialDir = alpha.absolutePath)
        // 编辑态直达：头部就是该目录，条目是它的子目录，不出根列表。
        compose.onNodeWithText(alpha.absolutePath).assertExists()
        compose.onNodeWithText("beta").assertExists()
        compose.onNodeWithText("应用可读的根目录").assertDoesNotExist()
        compose.onNodeWithText("应用私有目录").assertDoesNotExist()
        // alpha 是起始目录（rootBase）：没有上一层。
        compose.onNodeWithText("上一层").assertDoesNotExist()
        // BACK 回根列表（起始目录退无可退就回根）。
        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        compose.onNodeWithText("应用可读的根目录").assertExists()
    }

    @Test
    fun `unreadable initial dir falls back to the root list`() {
        renderBrowser(initialDir = "/definitely/not/here")
        compose.onNodeWithText("应用可读的根目录").assertExists()
        compose.onNodeWithText("应用私有目录").assertExists()
    }
}