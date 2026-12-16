package com.dvplayer.ui.tv

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dvplayer.core.MediaItem
import com.dvplayer.core.Page
import com.dvplayer.core.PlayRecord
import com.dvplayer.data.TvSourcePrefs
import com.dvplayer.design.DvTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 观看页三视图 / 计数徽标 / 记录卡播放 / ON_RESUME 重拉 / 按源过滤的
 * 交互覆盖（取数走 [FakeDvRepo]，核心 JNI 在 JVM 不可用）。
 *
 * 记录卡的可点击区只包图片盒（标题在盒外），卡片经盒内的剩余时间角标
 * （合并语义后带 click action）定位点击；徽标计数用 hasText 组合断言
 * 胶囊合并节点。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvWatchUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        clearTvTestState(context)
    }

    private fun record(
        itemId: String,
        title: String,
        sourceId: String = "s1",
        positionSeconds: Long = 0,
        durationSeconds: Long = 0,
    ) = PlayRecord(
        itemId = itemId,
        title = title,
        sourceId = sourceId,
        positionSeconds = positionSeconds,
        durationSeconds = durationSeconds,
    )

    private fun mediaItem(id: String, title: String, sourceId: String = "s1") = MediaItem(
        id = id,
        title = title,
        kind = "movie",
        sourceId = sourceId,
    )

    private fun render(
        repo: FakeDvRepo,
        sourcePrefs: TvSourcePrefs = TvSourcePrefs(context),
        onPlayItem: (String) -> Unit = {},
        onOpenDetail: (String) -> Unit = {},
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalDvRepo provides repo) {
                DvTheme(darkTheme = true) {
                    TvWatchScreen(sourcePrefs, onPlayItem, onOpenDetail)
                }
            }
        }
    }

    @Test
    fun `three views switch with badge counts`() {
        val repo = FakeDvRepo(context).apply {
            seedSource("s1", "源一")
            recordsResult = listOf(
                record("s1:1", "追到一半的片", positionSeconds = 300, durationSeconds = 1200),
                record("s1:2", "继续追的片", positionSeconds = 600, durationSeconds = 1200),
                record("s1:3", "看完的片", positionSeconds = 1200, durationSeconds = 1200),
            )
            favoritesResult = Page(
                items = listOf(mediaItem("s1:f1", "收藏一"), mediaItem("s1:f2", "收藏二")),
            )
        }
        render(repo)
        // 三个胶囊的计数：继续观看 2（没看完的）/ 观看历史 3 / 收藏 2。
        compose.onNode(hasText("继续观看") and hasText("2")).assertExists()
        compose.onNode(hasText("观看历史") and hasText("3")).assertExists()
        compose.onNode(hasText("收藏") and hasText("2")).assertExists()
        // 默认继续观看视图：只列没看完的。
        compose.onNodeWithText("追到一半的片").assertExists()
        compose.onNodeWithText("继续追的片").assertExists()
        compose.onNodeWithText("看完的片").assertDoesNotExist()
        // 切观看历史：看完的也进来。
        compose.onNodeWithText("观看历史").performClick()
        compose.onNodeWithText("看完的片").assertExists()
        // 切收藏：海报卡条目。
        compose.onNodeWithText("收藏").performClick()
        compose.onNodeWithText("收藏一").assertExists()
        compose.onNodeWithText("收藏二").assertExists()
        compose.onNodeWithText("追到一半的片").assertDoesNotExist()
    }

    @Test
    fun `record card click plays the item`() {
        val repo = FakeDvRepo(context).apply {
            seedSource("s1", "源一")
            recordsResult = listOf(
                record("s1:1", "追到一半的片", positionSeconds = 300, durationSeconds = 1200),
            )
        }
        var played: String? = null
        render(repo, onPlayItem = { played = it })
        // 剩余时间角标在可点击盒内（合并语义）：经它点卡片。角标文案与卡片
        // 外的副标题重名，用 hasClickAction 限定到可点击的合并节点。
        compose.onNode(hasText(remainingLabel(900)) and hasClickAction()).performClick()
        assertEquals("s1:1", played)
    }

    @Test
    fun `resume refetches records when returning to the page`() {
        val repo = FakeDvRepo(context)
        render(repo)
        compose.waitForIdle()
        assertEquals(1, repo.recordsCalls.get())
        compose.onNodeWithText("没有继续观看的内容").assertExists()
        // 模拟从播放页返回：走一遍 Activity 生命周期（ON_RESUME 重拉）。
        repo.recordsResult = listOf(
            record("s1:9", "回来再看", positionSeconds = 60, durationSeconds = 1200),
        )
        val registry = compose.activity.lifecycle as androidx.lifecycle.LifecycleRegistry
        registry.currentState = androidx.lifecycle.Lifecycle.State.STARTED
        compose.waitForIdle()
        registry.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
        compose.waitForIdle()
        assertEquals(2, repo.recordsCalls.get())
        compose.onNodeWithText("回来再看").assertExists()
        compose.onNodeWithText("没有继续观看的内容").assertDoesNotExist()
    }

    @Test
    fun `active source filters records and favorites`() {
        val repo = FakeDvRepo(context).apply {
            seedSource("s1", "源一")
            seedSource("s2", "源二")
            recordsResult = listOf(
                record("s1:1", "源一的片", "s1", positionSeconds = 300, durationSeconds = 1200),
                record("s1:2", "源一的第二部", "s1", positionSeconds = 600, durationSeconds = 1200),
                record("s2:1", "源二的片", "s2", positionSeconds = 300, durationSeconds = 1200),
            )
            favoritesResult = Page(
                items = listOf(mediaItem("s1:f1", "源一收藏"), mediaItem("s2:f1", "源二收藏", "s2")),
            )
        }
        val prefs = TvSourcePrefs(context).apply { setActive("s1") }
        render(repo, prefs)
        compose.onNode(hasText("继续观看") and hasText("2")).assertExists()
        compose.onNode(hasText("观看历史") and hasText("2")).assertExists()
        compose.onNode(hasText("收藏") and hasText("1")).assertExists()
        compose.onNodeWithText("源一的片").assertExists()
        compose.onNodeWithText("源二的片").assertDoesNotExist()
        compose.onNodeWithText("收藏").performClick()
        compose.onNodeWithText("源一收藏").assertExists()
        compose.onNodeWithText("源二收藏").assertDoesNotExist()
    }

    @Test
    fun `deleted source id falls back to all sources`() {
        val repo = FakeDvRepo(context).apply {
            seedSource("s1", "源一")
            seedSource("s2", "源二")
            recordsResult = listOf(
                record("s1:1", "源一的片", "s1", positionSeconds = 300, durationSeconds = 1200),
                record("s2:1", "源二的片", "s2", positionSeconds = 300, durationSeconds = 1200),
            )
        }
        // 当前源 id 已不在配置里（源被删）：退回全部源聚合。
        val prefs = TvSourcePrefs(context).apply { setActive("ghost") }
        render(repo, prefs)
        compose.onNode(hasText("观看历史") and hasText("2")).assertExists()
        compose.onNodeWithText("源一的片").assertExists()
        compose.onNodeWithText("源二的片").assertExists()
    }

    @Test
    fun `empty views show guide hints`() {
        render(FakeDvRepo(context))
        compose.onNodeWithText("没有继续观看的内容").assertExists()
        compose.onNodeWithText("把片子追到一半，它会出现在这里。").assertExists()
        compose.onNodeWithText("观看历史").performClick()
        compose.onNodeWithText("还没有播放记录").assertExists()
        compose.onNodeWithText("从详情页开始播放，看过的内容会出现在这里。").assertExists()
        compose.onNodeWithText("收藏").performClick()
        compose.onNodeWithText("还没有收藏").assertExists()
        compose.onNodeWithText("详情页点「收藏」就会出现在这里。").assertExists()
    }

    @Test
    fun `skeleton holds until data lands`() {
        val repo = FakeDvRepo(context)
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        repo.recordsResult = listOf(
            record("s1:1", "追到一半的片", positionSeconds = 300, durationSeconds = 1200),
        )
        render(repo)
        compose.waitForIdle()
        // 数据没回来：既不空态也不卡片，骨架占位（加载态语义）。
        compose.onNodeWithText("没有继续观看的内容").assertDoesNotExist()
        compose.onNodeWithText("追到一半的片").assertDoesNotExist()
        gate.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText("追到一半的片").assertExists()
    }
}
