package com.dvplayer.ui.phone.screens

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [SettingsField] 敏感字段的脱敏回显 + 眼睛切换交互。
 *
 * 覆盖脱敏回显与查看切换两条口径：
 * - 脱敏回显：isSecret 默认以密文形态出现，右侧带眼睛；
 * - 切换不改值：点眼睛只在脱敏 / 明文间切换显示，不触发 onChange（值不变）。
 *
 * 跑在 Robolectric JVM 上（与 :ui-tv 同一套 createComposeRule 配置）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SettingsFieldSecretRevealUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `secret field defaults to masked with a reveal toggle`() {
        compose.setContent {
            SettingsField(
                label = "TMDB API Key（v3）",
                value = "stored-secret-value",
                isSecret = true,
                onChange = {},
            )
        }
        // 默认脱敏：右侧出现「显示敏感信息」的眼睛；此时还没有「隐藏」。
        compose.onNodeWithContentDescription("显示敏感信息").assertExists()
        compose.onNodeWithContentDescription("隐藏敏感信息").assertDoesNotExist()
    }

    @Test
    fun `clicking the eye toggles masked and plaintext without changing the value`() {
        var changeCalls = 0
        compose.setContent {
            SettingsField(
                label = "密码",
                value = "unchanged",
                isSecret = true,
                onChange = { changeCalls++ },
            )
        }
        compose.onNodeWithContentDescription("显示敏感信息").performClick()
        // 切换后变为明文态的眼睛（「隐藏敏感信息」），脱敏态的眼睛撤下。
        compose.onNodeWithContentDescription("隐藏敏感信息").assertExists()
        compose.onNodeWithContentDescription("显示敏感信息").assertDoesNotExist()
        // 切换只改显示：不该触发 onChange，值保持原样。
        assertEquals(0, changeCalls)

        // 再点一次切回脱敏。
        compose.onNodeWithContentDescription("隐藏敏感信息").performClick()
        compose.onNodeWithContentDescription("显示敏感信息").assertExists()
        compose.onNodeWithContentDescription("隐藏敏感信息").assertDoesNotExist()
        assertEquals(0, changeCalls)
    }

    @Test
    fun `non secret field has no reveal toggle`() {
        compose.setContent {
            SettingsField(
                label = "WebDAV 地址",
                value = "http://example",
                isSecret = false,
                onChange = {},
            )
        }
        compose.onNodeWithContentDescription("显示敏感信息").assertDoesNotExist()
        compose.onNodeWithContentDescription("隐藏敏感信息").assertDoesNotExist()
    }
}