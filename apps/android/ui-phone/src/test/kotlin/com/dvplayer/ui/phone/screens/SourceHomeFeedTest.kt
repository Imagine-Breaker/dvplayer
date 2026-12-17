package com.dvplayer.ui.phone.screens

import com.dvplayer.core.MediaItem
import com.dvplayer.core.MediaLibrary
import com.dvplayer.core.Page
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 源首页首屏的新增取数逻辑（纯函数部分）：
 * - [sourceHomeGateOpen]：early refresh 放宽后的门控时序；
 * - [fetchHomePages]：每库并行拉取、单库失败隔离；
 * - [posterArtsOf] / [backdropArtsOf]：行素材提取口径。
 */
class SourceHomeFeedTest {

    // ---------------------------------------------------------------- 门控时序

    @Test
    fun `gate opens as before when the connect round is over`() {
        // 整轮建连结束：维持旧口径，直接放行（源连没连上都按原逻辑走）。
        assertTrue(sourceHomeGateOpen(connecting = false, sourceReconnecting = false, sourceConnected = true, hasLibraries = true))
        assertTrue(sourceHomeGateOpen(connecting = false, sourceReconnecting = false, sourceConnected = false, hasLibraries = false))
    }

    @Test
    fun `gate waits while the source itself reconnects`() {
        // 本源重连中：无论连没连上都等它落定，避免拿半新不旧的库列表拉首屏。
        assertTrue(!sourceHomeGateOpen(connecting = false, sourceReconnecting = true, sourceConnected = true, hasLibraries = true))
        assertTrue(!sourceHomeGateOpen(connecting = true, sourceReconnecting = true, sourceConnected = true, hasLibraries = true))
    }

    @Test
    fun `gate lets a connected source through during the connect round`() {
        // early refresh 的核心：整轮建连还在跑，但本源已连上且库列表在手 → 放行，
        // 不陪最慢的源等。
        assertTrue(sourceHomeGateOpen(connecting = true, sourceReconnecting = false, sourceConnected = true, hasLibraries = true))
    }

    @Test
    fun `gate holds sources without connection or libraries during the round`() {
        // 本源还没连上：没东西可拉，等整轮结束。
        assertTrue(!sourceHomeGateOpen(connecting = true, sourceReconnecting = false, sourceConnected = false, hasLibraries = true))
        // 连上了但库列表还没到（early refresh 预取在途）：不能把「没拉到」
        // 当成「没有库」铺空态，等 libIds 变化后 effect 重启。
        assertTrue(!sourceHomeGateOpen(connecting = true, sourceReconnecting = false, sourceConnected = true, hasLibraries = false))
    }

    // ---------------------------------------------------------------- 并行拉取

    private fun lib(id: String) = MediaLibrary(id = id, title = id, sourceId = "src-1")

    private fun item(id: String) = MediaItem(id = id, title = id, kind = "movie", sourceId = "src-1")

    private fun page(vararg ids: String) = Page(items = ids.map(::item), total = ids.size.toLong())

    @Test
    fun `fetchHomePages runs libraries in parallel`() = runBlocking {
        // 两个库互相 rendezvous：各自等对方启动后才返回。串行执行会互等到
        // 超时（withTimeout 抛出即失败），并行才能跑完——测的就是并行性本身。
        val aStarted = CompletableDeferred<Unit>()
        val bStarted = CompletableDeferred<Unit>()
        withTimeout(5_000) {
            val pages = fetchHomePages(listOf(lib("a"), lib("b"))) { library ->
                if (library.id == "a") {
                    aStarted.complete(Unit)
                    bStarted.await()
                } else {
                    bStarted.complete(Unit)
                    aStarted.await()
                }
                page("${library.id}-1")
            }
            assertEquals(setOf("a", "b"), pages.keys)
            assertEquals(listOf("a-1"), pages["a"]?.items?.map { it.id })
            assertEquals(listOf("b-1"), pages["b"]?.items?.map { it.id })
        }
    }

    @Test
    fun `fetchHomePages isolates a failing library`() = runBlocking {
        val pages = fetchHomePages(listOf(lib("a"), lib("b"), lib("c"))) { library ->
            if (library.id == "b") throw IllegalStateException("断网")
            page("${library.id}-1")
        }
        // 单库失败只让它自己回 null，别的库照常；键序与入参一致。
        assertEquals(1, pages["a"]?.items?.size)
        assertNull(pages["b"])
        assertEquals(1, pages["c"]?.items?.size)
        assertEquals(listOf("a", "b", "c"), pages.keys.toList())
    }

    @Test
    fun `fetchHomePages with no libraries returns empty`() = runBlocking {
        val pages = fetchHomePages(emptyList()) { page("unused") }
        assertTrue(pages.isEmpty())
    }

    // ---------------------------------------------------------------- 行素材提取

    @Test
    fun `arts helpers dedupe, drop blanks and cap at 24`() {
        val many = (1..30).map { index ->
            MediaItem(
                id = "i$index",
                title = "i$index",
                kind = "movie",
                sourceId = "src-1",
                posterPath = if (index % 2 == 0) "p$index.jpg" else null,
                backdropPath = if (index == 1) "  " else "b$index.jpg",
            )
        }
        // 空串 / 空白过滤、重复只留一份、上限 24。
        assertEquals(15, posterArtsOf(many).size)
        assertEquals(24, backdropArtsOf(many).size)
        assertTrue(posterArtsOf(many).all { it.isNotBlank() })
        assertEquals(emptyList<String>(), posterArtsOf(emptyList()))
    }
}