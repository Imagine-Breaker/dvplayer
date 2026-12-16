package com.dvplayer.ui.tv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.dvplayer.core.ItemSource
import com.dvplayer.core.MediaDetail
import com.dvplayer.core.MediaItem
import com.dvplayer.core.Person
import com.dvplayer.design.DvTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 详情页的交互覆盖：收藏 / 标记已看两态切换（乐观更新 + 失败回滚 + 仓库
 * 调用契约）、播放按钮的 playItemId 路由、播放源行渲染与起播、演职人员行
 * 开作品浮层（取作品 / 空提示不进页 / 点作品跳详情 / BACK 先收浮层）、
 * 信息区缺省位与 genre 行、加载 / 失败态。
 *
 * 取数全部走 [FakeDvRepo]（detail / itemSources / people / personWorks /
 * setFavorite / setWatched 都是替身），不碰核心 JNI、不出网络。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp")
class TvDetailScreenUiTest : TvScreenTestBase() {

    private val itemId = "m-1"

    @Before
    fun setUp() {
        clearTvTestState(context)
    }

    private fun detail(
        id: String = itemId,
        title: String = "某片",
        kind: String = "movie",
    ) = MediaDetail(id = id, title = title, kind = kind)

    private fun renderDetail(
        repo: FakeDvRepo,
        onPlay: (String) -> Unit = {},
        onOpenDetail: (String) -> Unit = {},
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalDvRepo provides repo) {
                DvTheme(darkTheme = true) {
                    TvDetailScreen(itemId, onPlay, onOpenDetail)
                }
            }
        }
    }

    /** 等详情（或它带出的行）落定：后台协程写回的状态用轮询收敛。 */
    private fun awaitText(text: String) {
        awaitUi {
            compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * 把目标滚进视口再点：hero 区占满一屏高（视口高 - 60dp），播放源 /
     * 演职人员行都折在首屏之下——语义存在但视口外，直接点中心会落空。
     * 演职员行是 LazyRow，视口外条目没有布局边界（performScrollToNode
     * 定位不到、滚不动），所以直接用 ScrollBy 语义动作滚到底——内容只
     * 比视口高出一截，滚到底后 LazyRow 才把条目布局出来。页面里竖向滚动
     * 容器与演职员横向 LazyRow 都带 ScrollBy，按 VerticalScrollAxisRange
     * 键区分出竖向那个。
     */
    private fun clickBelowTheFold(text: String) {
        val verticalScroller = hasScrollAction() and
            SemanticsMatcher("vertical scroll container") { node ->
                SemanticsProperties.VerticalScrollAxisRange in node.config
            }
        compose.onNode(verticalScroller).performSemanticsAction(
            SemanticsActions.ScrollBy,
        ) { scrollBy -> scrollBy(0f, 10_000f) }
        settle()
        advanceFrames()
        compose.onNodeWithText(text).performClick()
    }

    private fun repoWithDetail(d: MediaDetail = detail()): FakeDvRepo {
        val repo = FakeDvRepo(context)
        repo.detailResult = d
        repo.makeReady()
        return repo
    }

    // ------------------------------------------------------------ 信息区

    @Test
    fun `detail lands with kind title meta genres and overview`() {
        val repo = FakeDvRepo(context).apply {
            detailResult = MediaDetail(
                id = itemId,
                title = "某片",
                kind = "movie",
                rating = 8.5,
                releaseDate = "2024-05-01",
                genres = listOf("剧情", "犯罪"),
                overview = "一段简介。",
            )
            makeReady()
        }
        renderDetail(repo)
        awaitText("某片")
        compose.onNodeWithText("电影").assertExists()
        compose.onNodeWithText("★ 8.5 · 2024").assertExists()
        compose.onNodeWithText("剧情 · 犯罪").assertExists()
        compose.onNodeWithText("一段简介。").assertExists()
        compose.onNodeWithText("播放").assertExists()
    }

    @Test
    fun `missing fields render nothing in place`() {
        // 全缺省：只有类型 / 标题 / 播放钮，meta / genre / 简介行都不占位。
        val repo = repoWithDetail()
        renderDetail(repo)
        awaitText("某片")
        compose.onNodeWithText("电影").assertExists()
        compose.onNodeWithText("★").assertDoesNotExist()
        compose.onNodeWithText(" · ").assertDoesNotExist()
    }

    @Test
    fun `original title equal to title after trim is not rendered`() {
        // 服务端 originalTitle 常带尾空格：与标题 trim 后相同就不渲染，
        // 不摆一行重复标题。
        val repo = repoWithDetail(detail().copy(originalTitle = "  某片  "))
        renderDetail(repo)
        awaitText("某片")
        compose.onAllNodes(hasText("某片")).fetchSemanticsNodes().let { nodes ->
            assertEquals("重复标题只应有一处", 1, nodes.size)
        }
    }

    @Test
    fun `different original title is rendered`() {
        val repo = repoWithDetail(
            detail().copy(originalTitle = "The Other", title = "译名"),
        )
        renderDetail(repo)
        awaitText("译名")
        compose.onNodeWithText("The Other").assertExists()
    }

    @Test
    fun `play button routes playItemId to the playback page`() {
        var played: String? = null
        val repo = repoWithDetail(detail().copy(playItemId = "ep-3"))
        renderDetail(repo, onPlay = { played = it })
        awaitText("某片")
        compose.onNodeWithText("播放").performClick()
        assertEquals("ep-3", played)
    }

    @Test
    fun `play button without playItemId routes the item id`() {
        var played: String? = null
        renderDetail(repoWithDetail(), onPlay = { played = it })
        awaitText("某片")
        compose.onNodeWithText("播放").performClick()
        assertEquals(itemId, played)
    }

    // ------------------------------------------------------------ 收藏 / 已看

    @Test
    fun `favorite button toggles both states and reaches the repo`() {
        val repo = repoWithDetail()
        renderDetail(repo)
        awaitText("收藏")
        compose.onNodeWithText("收藏").performClick()
        settle()
        compose.onNodeWithText("已收藏").assertExists()
        compose.onNodeWithText("收藏").assertDoesNotExist()
        assertEquals(listOf(itemId to true), repo.favoriteCalls.toList())
        // 再点一次取消收藏。
        compose.onNodeWithText("已收藏").performClick()
        settle()
        compose.onNodeWithText("收藏").assertExists()
        assertEquals(listOf(itemId to true, itemId to false), repo.favoriteCalls.toList())
    }

    @Test
    fun `favorite failure rolls the button back`() {
        val repo = repoWithDetail().apply { favoriteError = RuntimeException("boom") }
        renderDetail(repo)
        awaitText("收藏")
        compose.onNodeWithText("收藏").performClick()
        settle()
        // 乐观更新先上「已收藏」，仓库失败后回滚回「收藏」。
        // 「已收藏」含「收藏」子串，回滚判定必须用精确匹配。
        awaitUi {
            compose.onAllNodes(hasTextExactly("收藏"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(listOf(itemId to true), repo.favoriteCalls.toList())
    }

    @Test
    fun `favorite initial state follows the detail`() {
        val repo = repoWithDetail(detail().copy(isFavorite = true))
        renderDetail(repo)
        awaitText("已收藏")
        compose.onNodeWithText("收藏").assertDoesNotExist()
    }

    @Test
    fun `watched button toggles label and reaches the repo`() {
        val repo = repoWithDetail()
        renderDetail(repo)
        awaitText("标记已看")
        compose.onNodeWithText("标记已看").performClick()
        settle()
        compose.onNodeWithText("已观看").assertExists()
        compose.onNodeWithText("标记已看").assertDoesNotExist()
        assertEquals(listOf(itemId to true), repo.watchedCalls.toList())
    }

    @Test
    fun `watched initial state follows the detail`() {
        val repo = repoWithDetail(detail().copy(isWatched = true))
        renderDetail(repo)
        awaitText("已观看")
        compose.onNodeWithText("标记已看").assertDoesNotExist()
    }

    @Test
    fun `watched failure rolls the button back`() {
        val repo = repoWithDetail().apply { watchedError = RuntimeException("boom") }
        renderDetail(repo)
        awaitText("标记已看")
        compose.onNodeWithText("标记已看").performClick()
        settle()
        awaitUi {
            compose.onAllNodes(hasText("标记已看")).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(listOf(itemId to true), repo.watchedCalls.toList())
    }

    @Test
    fun `watched success refetches the source strip`() {
        val repo = repoWithDetail().apply {
            sourcesResult = listOf(
                ItemSource(itemId = "other", sourceId = "s1", sourceName = "源A"),
            )
        }
        renderDetail(repo)
        awaitText("播放源")
        val before = repo.sourcesCalls.get()
        compose.onNodeWithText("标记已看").performClick()
        // 标记成功后源卡快照要重取（口径在 onToggleWatched 的 onSuccess）。
        awaitUi { repo.sourcesCalls.get() > before }
    }

    // ------------------------------------------------------------ 播放源行

    @Test
    fun `source strip renders tags resolution progress and plays on click`() {
        var played: String? = null
        val repo = repoWithDetail().apply {
            sourcesResult = listOf(
                ItemSource(
                    itemId = "other",
                    sourceId = "s1",
                    sourceName = "源A",
                    resolution = "4K",
                    progress = 0.42,
                ),
                ItemSource(itemId = itemId, sourceId = "s2", sourceName = "源B"),
            )
        }
        renderDetail(repo, onPlay = { played = it })
        awaitText("播放源")
        compose.onNodeWithText("2 个来源").assertExists()
        compose.onNodeWithText("源A").assertExists()
        compose.onNodeWithText("源B").assertExists()
        // 首位非当前带「推荐」，条目所属源带「当前」。
        compose.onNodeWithText("推荐").assertExists()
        compose.onNodeWithText("当前").assertExists()
        compose.onNodeWithText("4K").assertExists()
        compose.onNodeWithText("看过 42%").assertExists()
        compose.onNodeWithText("未看").assertExists()
        // 点源卡用该源条目起播。
        clickBelowTheFold("源A")
        assertEquals("other", played)
    }

    @Test
    fun `empty source strip renders nothing`() {
        val repo = repoWithDetail()
        renderDetail(repo)
        awaitText("某片")
        compose.onNodeWithText("播放源").assertDoesNotExist()
    }

    // ------------------------------------------------------------ 演职人员

    @Test
    fun `cast strip renders names and roles`() {
        val repo = repoWithDetail().apply {
            peopleResult = listOf(
                Person(id = "p1", name = "甲", role = "饰 男主"),
                Person(id = "p2", name = "乙", job = "导演"),
            )
        }
        renderDetail(repo)
        awaitText("演职人员")
        compose.onNodeWithText("甲").assertExists()
        compose.onNodeWithText("饰 男主").assertExists()
        compose.onNodeWithText("乙").assertExists()
        compose.onNodeWithText("导演").assertExists()
    }

    @Test
    fun `person card opens the works overlay and jumps to a work`() {
        var opened: String? = null
        val repo = repoWithDetail().apply {
            // 作品卡的可点区是海报图 Box（标题文字在其外）；种两个源让
            // 卡内 SourceBadge 各带唯一文本，作点击锚点。
            seedSource("s1", "源一")
            seedSource("s2", "源二")
            peopleResult = listOf(Person(id = "p1", name = "甲", role = "饰 男主"))
            personWorksResult = listOf(
                MediaItem(id = "w1", title = "作品一", kind = "movie", sourceId = "s1"),
                MediaItem(id = "w2", title = "作品二", kind = "movie", sourceId = "s2"),
            )
        }
        renderDetail(repo, onOpenDetail = { opened = it })
        awaitText("演职人员")
        clickBelowTheFold("甲")
        awaitText("2 部作品")
        compose.onNodeWithText("作品一").assertExists()
        compose.onNodeWithText("作品二").assertExists()
        // 点作品卡：交详情路由并收浮层。
        compose.onNodeWithText("源一").performClick()
        settle()
        assertEquals("w1", opened)
        compose.onNodeWithText("2 部作品").assertDoesNotExist()
    }

    @Test
    fun `empty person works only hints and does not open the overlay`() {
        val repo = repoWithDetail().apply {
            peopleResult = listOf(Person(id = "p1", name = "甲"))
            personWorksResult = emptyList()
        }
        renderDetail(repo)
        awaitText("演职人员")
        clickBelowTheFold("甲")
        awaitUi { repo.personWorksCalls.get() == 1 }
        settle()
        compose.onNodeWithText("部作品").assertDoesNotExist()
    }

    @Test
    fun `back closes the works overlay before leaving the page`() {
        val repo = repoWithDetail().apply {
            peopleResult = listOf(Person(id = "p1", name = "甲"))
            personWorksResult = listOf(
                MediaItem(id = "w1", title = "作品一", kind = "movie", sourceId = "s1"),
            )
        }
        renderDetail(repo)
        awaitText("演职人员")
        clickBelowTheFold("甲")
        awaitText("1 部作品")
        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        compose.onNodeWithText("1 部作品").assertDoesNotExist()
        // 详情页还在。
        compose.onNodeWithText("某片").assertExists()
    }

    // ------------------------------------------------------------ 加载 / 失败态

    @Test
    fun `loading state holds until the detail lands`() {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeDvRepo(context).apply {
            detailGate = gate
            detailResult = detail()
            makeReady()
        }
        renderDetail(repo)
        settle()
        compose.onNodeWithText("正在连接媒体源…").assertExists()
        gate.complete(Unit)
        awaitText("某片")
        compose.onNodeWithText("正在连接媒体源…").assertDoesNotExist()
    }

    @Test
    fun `failed detail shows the failure hint`() {
        // detailResult 未设置：替身抛错，走失败分支。
        val repo = FakeDvRepo(context).apply { makeReady() }
        renderDetail(repo)
        awaitText("详情加载失败")
        compose.onNodeWithText("按 BACK 返回").assertExists()
    }
}