package com.dvplayer.ui.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dvplayer.core.SourceConfig
import com.dvplayer.data.DvRepository
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TvSourceFormDialog 的字段联动试点（校验文案上屏 + 字段→键盘→回写）。
 *
 * 表单顶部就读 [LocalDvRepo]，给一个真 [DvRepository]（Robolectric 的
 * SharedPreferences 实现，:data 的 DvRepositoryMoveSourceTest 同款）；
 * 本文件的用例都停在「校验拦截 / 字段回写」，不触发落盘与测连。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvSourceFormDialogUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun renderForm(presetKind: String = "fnos") {
        val repo = DvRepository(RuntimeEnvironment.getApplication())
        compose.setContent {
            CompositionLocalProvider(LocalDvRepo provides repo) {
                TvSourceFormDialog(initial = null, presetKind = presetKind, onDismiss = {})
            }
        }
    }

    @Test
    fun `submit with empty name surfaces validation error`() {
        renderForm()
        compose.onNodeWithText("添加 飞牛影视").assertExists()
        // 飞牛的名称必填（emby/jellyfin/plex 可留空用服务器名）：空名称提交
        // 被校验拦下，报错文案上屏——提交在落盘前返回，不碰 repo。
        compose.onNodeWithText("添加并连接").performClick()
        compose.onNodeWithText("名称不能为空").assertExists()
    }

    @Test
    fun `host field opens keyboard and writes the typed value back`() {
        renderForm()
        // 点「服务器地址」字段的值区（占位文案）进屏幕键盘。
        compose.onNodeWithText("192.168.1.10").performClick()
        compose.onNodeWithText("服务器地址").assertExists()
        compose.onNodeWithText("a").performClick()
        compose.onNodeWithText("b").performClick()
        // 键盘视图里的草稿回显（单字符与键标签重名，只断言组合串）。
        compose.onNodeWithText("ab").assertExists()
        compose.onNodeWithText("完成").performClick()
        // 回表单，字段行回写刚输入的值。
        compose.onNodeWithText("ab").assertExists()
    }

    @Test
    fun `scheme pills toggle the self-signed row`() {
        renderForm()
        // http 态没有自签名开关；切 https 出现，切回 http 撤下。
        compose.onNodeWithText("允许自签名证书").assertDoesNotExist()
        compose.onNodeWithText("https").performClick()
        compose.onNodeWithText("允许自签名证书").assertExists()
        compose.onNodeWithText("http").performClick()
        compose.onNodeWithText("允许自签名证书").assertDoesNotExist()
    }

    // ------------------------------------------------------------ 密码脱敏回显

    private fun renderEditForm(password: String) {
        val repo = DvRepository(RuntimeEnvironment.getApplication())
        compose.setContent {
            CompositionLocalProvider(LocalDvRepo provides repo) {
                TvSourceFormDialog(
                    initial = SourceConfig(
                        id = "s1",
                        name = "客厅",
                        kind = "emby",
                        base = "http://192.168.1.10:8096",
                        password = password,
                    ),
                    presetKind = null,
                    onDismiss = {},
                )
            }
        }
    }

    @Test
    fun `edit form echoes the stored password masked and the eye reveals it`() {
        renderEditForm("oldpass")
        // 已存密码脱敏回显（非空白）：按实际长度 7 个圆点。
        compose.onNodeWithText("•".repeat(7)).assertExists()
        compose.onNodeWithText("留空表示不修改").assertDoesNotExist()
        // 眼睛切换：明文 ↔ 脱敏，只影响显示。
        compose.onNodeWithContentDescription("显示明文").performClick()
        compose.onNodeWithText("oldpass").assertExists()
        compose.onNodeWithContentDescription("隐藏明文").performClick()
        compose.onNodeWithText("oldpass").assertDoesNotExist()
        compose.onNodeWithText("•".repeat(7)).assertExists()
    }

    @Test
    fun `password keyboard masks the draft and the eye reveals it`() {
        renderEditForm("oldpass")
        // 点密码值框进键盘：草稿空 = 不修改，旧密码不回填进草稿。
        compose.onNodeWithText("•".repeat(7)).performClick()
        compose.onNodeWithText("不改动直接「完成」，保持原密码").assertExists()
        compose.onNodeWithContentDescription("显示明文").assertDoesNotExist()
        // 敲入草稿：回显打点，有内容即给眼睛切换目标。
        compose.onNodeWithText("x").performClick()
        compose.onNodeWithText("y").performClick()
        compose.onNodeWithText("••").assertExists()
        compose.onNodeWithContentDescription("显示明文").assertExists()
        compose.onNodeWithContentDescription("显示明文").performClick()
        compose.onNodeWithText("xy").assertExists()
        compose.onNodeWithContentDescription("隐藏明文").performClick()
        compose.onNodeWithText("••").assertExists()
        compose.onNodeWithText("xy").assertDoesNotExist()
    }
}
