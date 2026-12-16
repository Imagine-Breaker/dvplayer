package com.dvplayer.ui.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 敏感值脱敏回显共用件的覆盖：[tvSecretEcho] 的打点口径（纯函数）与
 * [TvSecretEyeToggle] 的交互契约（点击切换、焦点目标、OK 键切换）。
 *
 * 眼睛按钮的按键用例用 focusable 节点的既有口径（见 TvComposeSmokeTest：
 * Robolectric 触摸模式下 clickable 不可聚焦，focusable 节点的注入管线与
 * 焦点断言可用）。真机 DPAD 移焦与直播行焦点单元同套机制。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvSecretTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // ------------------------------------------------------------ 打点口径

    @Test
    fun `secret echo dots by length with a cap`() {
        // 空串恒回空串：没填就没有可回显的值。
        assertEquals("", tvSecretEcho("", false))
        assertEquals("", tvSecretEcho("", true))
        // 脱敏按实际长度打点；明文原样。
        assertEquals("•••", tvSecretEcho("abc", false))
        assertEquals("abc", tvSecretEcho("abc", true))
        // 长值打点有上限，不打满屏。
        assertEquals("•".repeat(32), tvSecretEcho("x".repeat(50), false))
        assertEquals("x".repeat(50), tvSecretEcho("x".repeat(50), true, maxDots = 32))
        // 上限可收窄。
        assertEquals("••", tvSecretEcho("abcd", false, maxDots = 2))
    }

    // ------------------------------------------------------------ 眼睛按钮

    @Test
    fun `eye toggle click switches and follows the revealed state`() {
        var toggles = 0
        compose.setContent {
            var revealed by remember { mutableStateOf(false) }
            TvSecretEyeToggle(
                revealed = revealed,
                onToggle = {
                    revealed = !revealed
                    toggles++
                },
            )
        }
        // 脱敏态：语义是「显示明文」。
        compose.onNodeWithContentDescription("显示明文").assertExists()
        compose.onNodeWithContentDescription("显示明文").performClick()
        assertEquals(1, toggles)
        // 明文态：语义翻成「隐藏明文」，可再点切回。
        compose.onNodeWithContentDescription("隐藏明文").assertExists()
        compose.onNodeWithContentDescription("隐藏明文").performClick()
        assertEquals(2, toggles)
        compose.onNodeWithContentDescription("显示明文").assertExists()
    }

    @Test
    fun `eye toggle is a focus target and ok key switches without moving focus`() {
        var toggles = 0
        compose.setContent {
            var revealed by remember { mutableStateOf(false) }
            TvSecretEyeToggle(
                revealed = revealed,
                onToggle = {
                    revealed = !revealed
                    toggles++
                },
            )
        }
        val eye = compose.onNodeWithContentDescription("显示明文")
        // 焦点目标：可被聚焦（DPAD 可达的前提；focusable 节点注册
        // RequestFocus 语义，冒烟测试同款口径）。
        eye.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        eye.assertIsFocused()
        // OK 键（DPAD 中心 / ENTER）经 preview 直落切换；切换后焦点仍在
        // 眼睛上（语义翻面但节点不变），可再按切回。
        eye.performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(1, toggles)
        compose.onNodeWithContentDescription("隐藏明文").assertIsFocused()
        compose.onNodeWithContentDescription("隐藏明文").performKeyInput { pressKey(Key.Enter) }
        assertEquals(2, toggles)
        compose.onNodeWithContentDescription("显示明文").assertIsFocused()
    }
}