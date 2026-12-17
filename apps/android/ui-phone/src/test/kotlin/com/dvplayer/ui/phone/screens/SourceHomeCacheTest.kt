package com.dvplayer.ui.phone.screens

import android.content.Context
import com.dvplayer.core.CoreException
import com.dvplayer.core.ListQuery
import com.dvplayer.core.MediaItem
import com.dvplayer.core.MediaLibrary
import com.dvplayer.core.Page
import com.dvplayer.core.PlayRecord
import com.dvplayer.data.DvRepository
import com.dvplayer.data.SourceHomeSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 源首页首屏取数与磁盘缓存先显的语义（Robolectric 上驱动 [loadSourceHome] /
 * [applyCachedHome] / [persistCachedHome]，取数口用测试替身替换——核心 JNI
 * 在 JVM 上不可用，与 [com.dvplayer.data.DvRepositoryMoveSourceTest] 同一注入口径）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceHomeCacheTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** 取数替身：记录每次 items 请求的参数；failAll 模拟整轮断网。 */
    private class FakeRepo(context: Context) : DvRepository(context) {
        val itemRequests = mutableListOf<Triple<String, Int, Int>>()
        var failAll = false
        var pageSizeOverride: Int? = null

        override suspend fun items(
            libraryId: String,
            page: Int,
            pageSize: Int,
            query: ListQuery?,
        ): Page<MediaItem> {
            itemRequests += Triple(libraryId, page, pageSize)
            if (failAll) throw CoreException("断网")
            val size = pageSizeOverride ?: pageSize
            return Page(items = (1..size).map { item("$libraryId-$it") }, total = 100)
        }

        override suspend fun records(): List<PlayRecord> = emptyList()
    }

    private fun repo() = FakeRepo(context)

    // ---------------------------------------------------------------- 首屏取数

    @Test
    fun `first screen requests page 1 with pageSize 12 per library`() = runBlocking {
        val repo = repo()
        val state = SourceHomeState()
        val libs = listOf(lib("lib-a"), lib("lib-b"))
        val fresh = loadSourceHome(repo, state, "src-1", libs)
        assertTrue(fresh)
        // 与桌面端同口径：page=1、pageSize=12（原来是 pageSize=24）。
        assertEquals(
            setOf(Triple("lib-a", 1, 12), Triple("lib-b", 1, 12)),
            repo.itemRequests.toSet(),
        )
        assertEquals(2, state.libRows.size)
        assertTrue(state.loaded)
    }

    @Test
    fun `rows keep at most 12 items per library`() = runBlocking {
        val repo = repo()
        val state = SourceHomeState()
        loadSourceHome(repo, state, "src-1", listOf(lib("lib-a")))
        // 替身按请求页大小给满 12 条；行展示上限 12。
        assertEquals(12, state.libRows["lib-a"]?.size)
    }

    @Test
    fun `total failure without preserve clears rows but marks loaded`() = runBlocking {
        val repo = repo().apply { failAll = true }
        val state = SourceHomeState()
        val fresh = loadSourceHome(repo, state, "src-1", listOf(lib("lib-a")))
        // 无旧数据可保：照旧口径标 loaded、行清空（界面出「还没有内容」）。
        assertTrue(fresh)
        assertTrue(state.loaded)
        assertTrue(state.libRows["lib-a"].isNullOrEmpty())
    }

    @Test
    fun `total failure with preserve keeps previous rows`() = runBlocking {
        val repo = repo()
        val state = SourceHomeState()
        loadSourceHome(repo, state, "src-1", listOf(lib("lib-a")))
        val before = state.libRows["lib-a"]
        repo.failAll = true
        val fresh = loadSourceHome(
            repo, state, "src-1", listOf(lib("lib-a")), preserveOnFailure = true,
        )
        // 整轮断网 + 有旧数据：整段不动，保留上一次内容。
        assertFalse(fresh)
        assertEquals(before, state.libRows["lib-a"])
    }

    // ---------------------------------------------------------------- 缓存先显

    @Test
    fun `cached home is applied when library set matches`() = runBlocking {
        val repo = repo()
        val libs = listOf(lib("lib-a"), lib("lib-b"))
        val snap = SourceHomeSnapshot(
            libIds = libs.map { it.id },
            rows = mapOf(
                "lib-a" to listOf(item("cached-a1"), item("cached-a2")),
                "lib-b" to listOf(item("cached-b1")),
            ),
            candidates = listOf(item("cached-a1"), item("cached-b1")),
            watches = listOf(
                PlayRecord(
                    itemId = "cached-a1", title = "记录", sourceId = "src-1",
                    positionSeconds = 60, durationSeconds = 600,
                ),
            ),
        )
        repo.homeStore.save("src-1", snap)

        val state = SourceHomeState()
        applyCachedHome(repo, state, "src-1", libs)
        assertTrue(state.loaded)
        assertEquals(2, state.libRows.size)
        assertEquals(listOf("cached-a1", "cached-a2"), state.libRows["lib-a"]?.map { it.id })
        // hero 从候选重建；继续观看照快照。
        assertEquals(listOf("cached-a1", "cached-b1"), state.heroes.map { it.id })
        assertEquals(1, state.watches.size)
        assertEquals(setOf("lib-a", "lib-b"), state.loadedLibIds)
    }

    @Test
    fun `cached home is skipped when library set changed`() = runBlocking {
        val repo = repo()
        val oldLibs = listOf(lib("lib-a"))
        repo.homeStore.save(
            "src-1",
            SourceHomeSnapshot(
                libIds = oldLibs.map { it.id },
                rows = mapOf("lib-a" to listOf(item("cached-a1"))),
                candidates = listOf(item("cached-a1")),
            ),
        )
        // 用户隐藏 / 服务器增删了库：快照与当前列表对不上，不先显（等网络拉全）。
        val state = SourceHomeState()
        applyCachedHome(repo, state, "src-1", listOf(lib("lib-a"), lib("lib-new")))
        assertFalse(state.loaded)
        assertTrue(state.libRows.isEmpty())
    }

    @Test
    fun `missing or corrupt snapshot leaves state untouched`() = runBlocking {
        val repo = repo()
        val state = SourceHomeState()
        // 没有快照：什么都不做，回骨架等网络。
        applyCachedHome(repo, state, "no-such-source", listOf(lib("lib-a")))
        assertFalse(state.loaded)

        // 坏文件：store 回 null，同样不动状态。
        val corruptDir = java.io.File(context.filesDir, "dv_home_cache")
        corruptDir.mkdirs()
        java.io.File(corruptDir, "dv_home_corrupt-src.json").writeText("{not json")
        val state2 = SourceHomeState()
        applyCachedHome(repo, state2, "corrupt-src", listOf(lib("lib-a")))
        assertFalse(state2.loaded)
    }

    @Test
    fun `persisted snapshot round-trips back into state`() = runBlocking {
        val repo = repo()
        val libs = listOf(lib("lib-a"))
        val state = SourceHomeState()
        loadSourceHome(repo, state, "src-1", libs)
        persistCachedHome(repo, state, "src-1")

        // 下次启动：快照能读回来，并且能直接先显。
        val restored = repo.homeStore.load("src-1")
        assertTrue(restored != null)
        assertEquals(setOf("lib-a"), restored!!.libIds.toSet())
        val fresh = SourceHomeState()
        applyCachedHome(repo, fresh, "src-1", libs)
        assertTrue(fresh.loaded)
        assertEquals(state.libRows.keys, fresh.libRows.keys)
        assertEquals(state.candidates.map { it.id }, fresh.candidates.map { it.id })
    }
}

// 文件级私有构造器：测试方法与嵌套的 FakeRepo 共用（嵌套类访问不到外层成员）。
private fun item(id: String) = MediaItem(
    id = id, title = "条目 $id", kind = "movie", sourceId = "src-1",
    posterPath = "poster/$id.jpg",
)

private fun lib(id: String) = MediaLibrary(id = id, title = id, sourceId = "src-1")