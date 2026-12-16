package com.dvplayer.ui.tv

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dvplayer.core.CloudAccount
import com.dvplayer.core.CloudLogin
import com.dvplayer.core.CloudLoginApp
import com.dvplayer.core.CloudLoginPoll
import com.dvplayer.core.CloudLoginStart
import com.dvplayer.core.CloudQr
import com.dvplayer.design.DvTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 网盘扫码登录区的状态机覆盖（仅 Compose 层）：新增自动出码、夸克 / 115 文案、
 * 扫码端胶囊与切端重发、轮询授权回调、过期 / 取消 / 失败各终态文案、取消按钮、
 * 出码失败报错、有凭据不自动出码只给重新登录。
 *
 * 核心的扫码会话是同步 JNI（JVM 不可用），经 [CloudLogin.gateway] 注入
 * [FakeGateway] 替身——会话、轮询结果与取消记录全部由替身给定；轮询节奏
 * （1500ms 起）用虚拟时间推进。[CloudLogin.gateway] 是全局态，@After 复位。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvCloudLoginUiTest : TvScreenTestBase() {

    /** 扫码登录替身：结果与错误由用例设定，调用全程记录。 */
    private class FakeGateway(
        var startResult: CloudLoginStart = CloudLoginStart(
            session = "sess-1",
            qr = CloudQr(size = 21, rows = listOf("0")),
        ),
        var startError: Throwable? = null,
        var pollResult: CloudLoginPoll = CloudLoginPoll(state = "waiting"),
        var pollError: Throwable? = null,
    ) : CloudLogin.Gateway {

        /** (kind, app, proxy) 逐次记录。 */
        val starts = mutableListOf<Triple<String, String, String>>()
        val polls = mutableListOf<String>()
        val cancels = mutableListOf<String>()

        override fun start(kind: String, app: String, cookie: String, proxy: String): CloudLoginStart {
            starts += Triple(kind, app, proxy)
            startError?.let { throw it }
            return startResult
        }

        override fun poll(session: String): CloudLoginPoll {
            polls += session
            pollError?.let { throw it }
            return pollResult
        }

        override fun cancel(session: String) {
            cancels += session
        }
    }

    @Before
    fun setUp() {
        clearTvTestState(context)
    }

    @After
    fun tearDown() {
        CloudLogin.gateway = null
    }

    private fun renderLogin(
        kind: String = "p115",
        initialCredential: String = "",
        initialAccount: String = "",
        onAuthenticated: (String, String) -> Unit = { _, _ -> },
    ) {
        compose.setContent {
            DvTheme(darkTheme = true) {
                TvCloudLogin(
                    kind = kind,
                    proxy = "",
                    initialCredential = initialCredential,
                    initialAccount = initialAccount,
                    onAuthenticated = onAuthenticated,
                )
            }
        }
    }

    private fun awaitText(text: String) {
        awaitUi {
            compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * 等扫码会话激活（「取消登录」是会话在时的标志钮）。[FakeGateway.starts]
     * 在 start 入口就记录，回包处理与出码上屏要再晚一拍，轮询测试都先收敛
     * 到这里再推虚拟时间，免得轮询协程还没挂上 delay 就推进了。
     */
    private fun awaitSessionActive() {
        awaitUi {
            compose.onAllNodes(hasText("取消登录")).fetchSemanticsNodes().isNotEmpty()
        }
        settle()
    }

    // ------------------------------------------------------------ 出码与文案

    @Test
    fun `new login auto starts a session and shows hint with cancel button`() {
        val gw = FakeGateway(
            startResult = CloudLoginStart(
                session = "sess-1",
                qr = CloudQr(size = 21, rows = listOf("0")),
                hint = "用手机 App 扫码",
            ),
        )
        CloudLogin.gateway = gw
        renderLogin(kind = "p115")
        // 无凭据新增：自动发起扫码会话（默认支付宝小程序端）。
        awaitUi { gw.starts.isNotEmpty() }
        assertEquals(Triple("p115", "alipaymini", ""), gw.starts.single())
        // 回包落定后：文案 / 提示 / 取消钮都在。
        awaitSessionActive()
        compose.onNodeWithText("用 115 App 扫码；默认支付宝小程序，不影响网页端").assertExists()
        compose.onNodeWithText("用手机 App 扫码").assertExists()
        // 会话进行中：取消登录钮在。
        compose.onNodeWithText("取消登录").assertExists()
        compose.onNodeWithText("获取二维码").assertDoesNotExist()
    }

    @Test
    fun `quark login shows its own copy and no app pills`() {
        CloudLogin.gateway = FakeGateway()
        renderLogin(kind = "quark")
        awaitUi { compose.onAllNodes(hasText("取消登录")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("用夸克 App 扫码授权登录").assertExists()
        // 夸克没有扫码端可切。
        compose.onNodeWithText("扫码端").assertDoesNotExist()
    }

    @Test
    fun `app pills list options and switching restarts with the picked app`() {
        val gw = FakeGateway(
            startResult = CloudLoginStart(
                session = "sess-1",
                qr = CloudQr(size = 21, rows = listOf("0")),
                app = "alipaymini",
                apps = listOf(
                    CloudLoginApp(id = "alipaymini", label = "支付宝小程序（推荐）", recommended = true),
                    CloudLoginApp(id = "115life", label = "115 生活"),
                ),
            ),
        )
        CloudLogin.gateway = gw
        renderLogin(kind = "p115")
        // 等首次出码落定（busy 撤下）再点胶囊切端。
        awaitSessionActive()
        compose.onNodeWithText("扫码端").assertExists()
        // 胶囊去掉（推荐）后缀。
        compose.onNodeWithText("支付宝小程序").assertExists()
        compose.onNodeWithText("115 生活").assertExists()
        // 切端：先撤旧会话，再按新端重发。
        compose.onNodeWithText("115 生活").performClick()
        awaitUi { gw.starts.size == 2 }
        assertEquals("115life", gw.starts[1].second)
        awaitUi { gw.cancels.isNotEmpty() }
        assertEquals(listOf("sess-1"), gw.cancels)
    }

    // ------------------------------------------------------------ 轮询终态

    @Test
    fun `poll authorization calls back and flips to logged in`() {
        var cred: String? = null
        var acct: String? = null
        val gw = FakeGateway(
            startResult = CloudLoginStart(session = "sess-1", qr = CloudQr(size = 21, rows = listOf("0"))),
            pollResult = CloudLoginPoll(
                state = "authorized",
                credential = "tok-1",
                account = CloudAccount(userId = "u-9", userName = "小明"),
            ),
        )
        CloudLogin.gateway = gw
        renderLogin(onAuthenticated = { c, a -> cred = c; acct = a })
        awaitSessionActive()
        // 轮询 1500ms 起：推虚拟时间触发第一次轮询。
        compose.mainClock.advanceTimeBy(2_000)
        awaitUi { cred != null }
        assertEquals("tok-1", cred)
        assertEquals("小明", acct)
        // 「已登录：小明」两处：右栏账号头 + 状态行。
        assertEquals(
            2,
            compose.onAllNodes(hasText("已登录：小明")).fetchSemanticsNodes().size,
        )
        // 会话结束：换「重新登录」。
        compose.onNodeWithText("重新登录").assertExists()
        compose.onNodeWithText("取消登录").assertDoesNotExist()
    }

    @Test
    fun `authorized poll without credential reports missing credential`() {
        var authCalls = 0
        val gw = FakeGateway(
            startResult = CloudLoginStart(session = "sess-1", qr = CloudQr(size = 21, rows = listOf("0"))),
            pollResult = CloudLoginPoll(state = "authorized", credential = null),
        )
        CloudLogin.gateway = gw
        renderLogin(onAuthenticated = { _, _ -> authCalls++ })
        awaitSessionActive()
        compose.mainClock.advanceTimeBy(2_000)
        awaitText("核心没有返回登录凭据")
        assertEquals("没有凭据不应回调授权", 0, authCalls)
        compose.onNodeWithText("获取二维码").assertExists()
    }

    @Test
    fun `expired poll stops with a rescan hint`() {
        val gw = FakeGateway(
            startResult = CloudLoginStart(session = "sess-1", qr = CloudQr(size = 21, rows = listOf("0"))),
            pollResult = CloudLoginPoll(state = "expired"),
        )
        CloudLogin.gateway = gw
        renderLogin()
        awaitSessionActive()
        compose.mainClock.advanceTimeBy(2_000)
        awaitText("扫码已过期，请重新扫码登录")
        // 终态不自动重发：回到「获取二维码」，取消钮撤下。
        compose.onNodeWithText("获取二维码").assertExists()
        compose.onNodeWithText("取消登录").assertDoesNotExist()
    }

    @Test
    fun `canceled poll reports cancellation as non error`() {
        val gw = FakeGateway(
            startResult = CloudLoginStart(session = "sess-1", qr = CloudQr(size = 21, rows = listOf("0"))),
            pollResult = CloudLoginPoll(state = "canceled"),
        )
        CloudLogin.gateway = gw
        renderLogin()
        awaitSessionActive()
        compose.mainClock.advanceTimeBy(2_000)
        awaitText("已取消登录")
        compose.onNodeWithText("获取二维码").assertExists()
    }

    @Test
    fun `cancel button cancels the session and offers a new qr`() {
        val gw = FakeGateway()
        CloudLogin.gateway = gw
        renderLogin()
        awaitUi { gw.starts.isNotEmpty() }
        compose.onNodeWithText("取消登录").performClick()
        settle()
        compose.onNodeWithText("已取消登录").assertExists()
        compose.onNodeWithText("获取二维码").assertExists()
        awaitUi { gw.cancels.isNotEmpty() }
        assertEquals(listOf("sess-1"), gw.cancels)
    }

    @Test
    fun `poll network failure retries with a hint and keeps the session`() {
        val gw = FakeGateway(
            startResult = CloudLoginStart(session = "sess-1", qr = CloudQr(size = 21, rows = listOf("0"))),
            pollError = RuntimeException("网络抖动"),
        )
        CloudLogin.gateway = gw
        renderLogin()
        awaitSessionActive()
        compose.mainClock.advanceTimeBy(2_000)
        awaitText("网络暂时不可用，正在重试…")
        // 非终态：会话还在，取消钮不下场。
        compose.onNodeWithText("取消登录").assertExists()
    }

    @Test
    fun `poll auth expired error points to a fresh scan`() {
        val gw = FakeGateway(
            startResult = CloudLoginStart(session = "sess-1", qr = CloudQr(size = 21, rows = listOf("0"))),
            pollError = RuntimeException("AUTH_EXPIRED: token 失效"),
        )
        CloudLogin.gateway = gw
        renderLogin()
        awaitSessionActive()
        compose.mainClock.advanceTimeBy(2_000)
        awaitText("扫码已过期或凭据已失效，请重新扫码登录")
        compose.onNodeWithText("获取二维码").assertExists()
    }

    // ------------------------------------------------------------ 出码失败 / 有凭据

    @Test
    fun `start failure surfaces the reason and keeps a retry button`() {
        val gw = FakeGateway(startError = RuntimeException("核心未加载"))
        CloudLogin.gateway = gw
        renderLogin()
        awaitText("核心未加载")
        // 没会话：取消钮不在，重试走「获取二维码」。
        compose.onNodeWithText("取消登录").assertDoesNotExist()
        compose.onNodeWithText("获取二维码").assertExists()
    }

    @Test
    fun `existing credential skips auto start and offers relogin`() {
        val gw = FakeGateway()
        CloudLogin.gateway = gw
        renderLogin(initialCredential = "tok-old", initialAccount = "旧号")
        settle()
        compose.onNodeWithText("已登录：旧号").assertExists()
        compose.onNodeWithText("重新登录").assertExists()
        assertEquals("有凭据不自动出码", 0, gw.starts.size)
        // 点重新登录：按原类型重发。
        compose.onNodeWithText("重新登录").performClick()
        awaitUi { gw.starts.size == 1 }
        assertEquals("p115", gw.starts.single().first)
    }
}