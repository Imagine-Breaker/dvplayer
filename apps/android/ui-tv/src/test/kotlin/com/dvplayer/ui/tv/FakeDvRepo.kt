package com.dvplayer.ui.tv

import android.content.Context
import android.graphics.Bitmap
import com.dvplayer.core.CoreException
import com.dvplayer.core.ListQuery
import com.dvplayer.core.MediaDetail
import com.dvplayer.core.MediaItem
import com.dvplayer.core.MediaLibrary
import com.dvplayer.core.Page
import com.dvplayer.core.PlayRecord
import com.dvplayer.core.SearchResult
import com.dvplayer.core.SourceConfig
import com.dvplayer.core.SourceConnection
import com.dvplayer.data.DvRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * TV 屏幕测试的替身仓库：[:data] 的 [DvRepository] 取数口已开 `open`，
 * 这里用子类替换核心相关的取数（核心 JNI 在 JVM 上不可用），其余状态
 * （configs / connections / 偏好落盘）仍走真实现。
 *
 * - 源配置用 [seedSource] 走 addSource 落 Robolectric 的 SharedPreferences
 *   （:data DvRepositoryMoveSourceTest 同款），configs 同步更新；
 * - [gate] 非空时 search / records / favorites 挂起到 complete，测试据此
 *   钉住加载态与防重复点这类时序语义；
 * - [searchQueries] / [recordsCalls] 供断言调用契约（会被 IO 线程写，
 *   用并发容器）。
 */
class FakeDvRepo(context: Context) : DvRepository(context) {

    /** search 的返回；[searchError] 非空时优先抛出（模拟全源失败）。 */
    var searchResult: SearchResult = SearchResult()
    var searchError: Throwable? = null
    val searchQueries = CopyOnWriteArrayList<String>()

    var recordsResult: List<PlayRecord> = emptyList()
    val recordsCalls = AtomicInteger(0)

    var favoritesResult: Page<MediaItem> = Page()

    /** [libraryOf] 的返回（按 sourceId 过滤）。 */
    var libraryResult: List<MediaLibrary> = emptyList()

    /** [items] 的返回（首页「最近添加」/ hero 候选的取数口）。 */
    var itemsResult: Page<MediaItem> = Page()

    /** [detail] 的返回；未设置时抛错（hero 补全管线按失败跳过）。 */
    var detailResult: MediaDetail? = null

    /** 时序闸门：非空时 search / records / favorites 挂起到 complete。 */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun search(query: String): SearchResult {
        searchQueries += query
        gate?.await()
        searchError?.let { throw it }
        return searchResult
    }

    override suspend fun records(): List<PlayRecord> {
        recordsCalls.incrementAndGet()
        gate?.await()
        return recordsResult
    }

    override suspend fun favorites(page: Int, pageSize: Int): Page<MediaItem> {
        gate?.await()
        return favoritesResult
    }

    override suspend fun bitmap(path: String?, targetWidth: Int, cacheNamespace: String): Bitmap? = null

    override fun libraryOf(sourceId: String): List<MediaLibrary> =
        libraryResult.filter { it.sourceId == sourceId }

    override suspend fun items(
        libraryId: String,
        page: Int,
        pageSize: Int,
        query: ListQuery?,
    ): Page<MediaItem> = itemsResult

    override suspend fun detail(itemId: String): MediaDetail =
        detailResult ?: throw CoreException("detail 未设置")

    /** 落一个源进 SourceStore（configs 同步；不触发建连）。 */
    fun seedSource(id: String, name: String) {
        addSource(SourceConfig(id = id, name = name, kind = "plex", base = "http://127.0.0.1:8096"))
    }

    /** connections 里登记为已连上（HomeFeed 聚合 / matchAll 的口径）。 */
    fun markConnected(id: String, name: String = id) {
        connections[id] = SourceConnection(id = id, name = name, kind = "plex", ok = true)
    }

    /**
     * 把 [DvRepository.ready] 置真（private set，走公开入口）：空配置时
     * connect 提前返回 ready=true；非空配置时建连 JNI 失败（Error），但
     * finally 仍置 ready=true，runCatching 吞掉。无源引导 / matchAll 等
     * 「ready 且 …」的条件要用。
     */
    fun makeReady() {
        runCatching { runBlocking { connect() } }
    }
}
