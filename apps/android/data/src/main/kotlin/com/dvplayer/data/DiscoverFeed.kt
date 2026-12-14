package com.dvplayer.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dvplayer.core.MediaItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * TV「发现」页的一行：一个库一行。卡片来自该库第一页，徽标标出处。
 *
 * [loaded] 区分「还在流式填充」和「库真的是空的」：前者 UI 显示加载占位，
 * 后者显示「暂无内容」。取数失败的库也按 loaded 处理（空卡片），不让一行
 * 永远停在加载态。
 */
data class DiscoverRow(
    val libraryId: String,
    val title: String,
    val sourceId: String,
    val cards: List<HomeCard> = emptyList(),
    val loaded: Boolean = false,
)

/**
 * TV「发现」页的跨源内容聚合 feed。
 *
 * 与 [HomeFeed] 的「最近添加」同一套模式——对每个已连接源的每个库并发取
 * 第一页，谁先返回谁先填，行从骨架到部分填充再到全填，不等最慢的源；
 * 区别是首页每源只取第一个库，发现覆盖全部库（B1「库」的落点）。
 *
 * 只读 [DvRepository] 的既有管线（connections / libraryOf / items），不另起炉灶。
 */
class DiscoverFeed(private val repo: DvRepository) {

    var rows by mutableStateOf<List<DiscoverRow>>(emptyList())
        private set

    var loading by mutableStateOf(false)
        private set

    /** 至少完整跑过一轮 load：进入页面时只自动拉一次，刷新靠手动。 */
    var loadedOnce by mutableStateOf(false)
        private set

    /** load 的世代号：每轮 +1，还在跑的旧一轮结果作废（同 [HomeFeed.heroes] 的做法）。 */
    private var generation = 0

    /** 最近一轮加载时的 [DvRepository.sourcesRevision]，见 [loadIfRevisionChanged]。 */
    private var revisionLoaded = -1

    /**
     * 源集合自上轮加载后变过（[DvRepository.sourcesRevision] 变了）才重拉一轮。
     *
     * 发现页默认只在首次进入拉一次、之后靠手动刷新；但添加 / 删除源之后库行
     * 已经陈旧，回到页面要按新修订号补一轮。修订号没变返回 false，不发请求。
     */
    suspend fun loadIfRevisionChanged(revision: Int): Boolean {
        if (revision == revisionLoaded) return false
        revisionLoaded = revision
        load()
        return true
    }

    suspend fun load() {
        val gen = ++generation
        loading = true
        try {
            // 源顺序跟着 connections 的顺序；行骨架先摆好，卡片到了再填。
            val sources = repo.connections.filterValues { it.ok }.keys.toList()
            // 重连过（设置页「重连」）的源，hub 会把旧一代和新一代库都报回来
            // （同标题两条）：按（源, 标题）去重保留后一条，不然发现页会重复
            // 两行直到下次启动。正常单代库不受影响。
            val deduped = LinkedHashMap<String, DiscoverRow>()
            sources.flatMap { sid ->
                repo.libraryOf(sid).map { lib -> DiscoverRow(lib.id, lib.title, sid) }
            }.forEach { deduped[it.sourceId + '\u0000' + it.title] = it }
            val skeleton = deduped.values.toList()
            rows = skeleton
            if (skeleton.isEmpty()) {
                loadedOnce = true
                return
            }
            // byLibrary 被并发 launch 写、又被 publish 读：linkedMapOf 非线程安全，
            // 但这里只按 key 取不用顺序，仍与 HomeFeed 同款用 synchronized 兜底。
            val byLibrary = linkedMapOf<String, List<HomeCard>>()
            coroutineScope {
                skeleton.forEach { row ->
                    launch {
                        val cards = runCatchingNoCancellation { repo.items(row.libraryId, 1, 12) }
                            .getOrNull()
                            ?.items
                            ?.map(::cardOf)
                            .orEmpty()
                        synchronized(byLibrary) { byLibrary[row.libraryId] = cards }
                        publish(skeleton, byLibrary, gen)
                    }
                }
            }
            publish(skeleton, byLibrary, gen)
            loadedOnce = true
        } finally {
            if (gen == generation) loading = false
        }
    }

    private fun publish(
        skeleton: List<DiscoverRow>,
        byLibrary: Map<String, List<HomeCard>>,
        gen: Int,
    ) {
        if (gen != generation) return
        rows = synchronized(byLibrary) {
            skeleton.map { row ->
                row.copy(
                    cards = byLibrary[row.libraryId].orEmpty(),
                    loaded = byLibrary.containsKey(row.libraryId),
                )
            }
        }
    }

    private fun cardOf(item: MediaItem) = HomeCard(
        itemId = item.id,
        title = item.title,
        subtitle = item.year?.toString(),
        posterPath = item.posterPath,
        sourceId = item.sourceId,
        progress = item.progress,
    )
}