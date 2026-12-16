package com.dvplayer.ui.tv

import com.dvplayer.core.HttpHeader
import com.dvplayer.core.IptvChannels
import com.dvplayer.core.IptvList
import com.dvplayer.core.IptvPlayPlan
import com.dvplayer.core.IptvProgramme
import com.dvplayer.core.IptvSubscription

/** 一次 [FakeTvLiveStore.channels] 调用的参数记录。 */
internal data class TvLiveChannelsCall(
    val id: String,
    val group: String,
    val query: String,
    val favoritesOnly: Boolean,
)

/**
 * [TvLiveStore] 的种子数据替身：模拟共享核心的订阅 / 频道读写口径
 * （save upsert、remove 删卡、activate 切 activeId、channels 按
 * 分组 / 搜索词 / 仅收藏过滤、favorite 翻星标），调用全部记录在案供断言。
 * 测试不必碰 JNI，也不依赖网络（种子数据本地给全）。
 */
internal class FakeTvLiveStore(
    initial: IptvList = IptvList(),
    private val seedChannels: MutableMap<String, IptvChannels> = mutableMapOf(),
    private val epgProgrammes: Map<String, List<IptvProgramme>> = emptyMap(),
    private val probeLatency: Map<String, Long> = emptyMap(),
    /** 进页 refreshDue 补刷返回的订阅（模拟有自动刷新到期的订阅）。 */
    private val dueOnEntry: List<IptvSubscription> = emptyList(),
    /** 起播计划种子：频道 id → 计划（缺省时 play 抛错，模拟解析失败）。 */
    private val playPlans: Map<String, IptvPlayPlan> = emptyMap(),
) : TvLiveStore {

    var current: IptvList = initial
        private set

    val channelsCalls = mutableListOf<TvLiveChannelsCall>()
    val favoriteCalls = mutableListOf<Triple<String, String, Boolean>>()
    val playCalls = mutableListOf<Pair<String, String>>()
    val activated = mutableListOf<String>()
    val refreshed = mutableListOf<String>()
    val removed = mutableListOf<String>()
    val globalEpgWrites = mutableListOf<String>()
    var listCalls = 0
        private set
    var refreshDueCalls = 0
        private set
    private var savedSeq = 0

    override suspend fun list(): IptvList {
        listCalls += 1
        return current
    }

    override suspend fun save(subscription: IptvSubscription, refresh: Boolean): IptvSubscription {
        val id = subscription.id.ifBlank { "fake-${++savedSeq}" }
        val saved = subscription.copy(id = id)
        val subs = current.subscriptions.toMutableList()
        val index = subs.indexOfFirst { it.id == id }
        if (index >= 0) subs[index] = saved else subs += saved
        current = current.copy(subscriptions = subs)
        if (refresh) refreshed += id
        return saved
    }

    override suspend fun remove(id: String) {
        removed += id
        val subs = current.subscriptions.filterNot { it.id == id }
        current = current.copy(
            subscriptions = subs,
            activeId = if (current.activeId == id) subs.firstOrNull()?.id.orEmpty() else current.activeId,
        )
    }

    override suspend fun activate(id: String) {
        activated += id
        current = current.copy(activeId = id)
    }

    override suspend fun refresh(id: String) {
        refreshed += id
    }

    override suspend fun refreshDue(): List<IptvSubscription> {
        refreshDueCalls += 1
        return dueOnEntry
    }

    override suspend fun channels(
        id: String,
        group: String,
        query: String,
        favoritesOnly: Boolean,
    ): IptvChannels {
        channelsCalls += TvLiveChannelsCall(id, group, query, favoritesOnly)
        val base = seedChannels[id] ?: return IptvChannels()
        var rows = base.channels
        if (group.isNotEmpty()) rows = rows.filter { group in it.groups }
        if (query.isNotEmpty()) rows = rows.filter { it.name.contains(query, ignoreCase = true) }
        if (favoritesOnly) rows = rows.filter { it.favorite }
        return base.copy(channels = rows, total = rows.size)
    }

    override suspend fun play(id: String, channelId: String): IptvPlayPlan {
        playCalls += id to channelId
        return playPlans[channelId]
            ?: throw IllegalStateException("没有频道 $channelId 的起播计划")
    }

    override suspend fun favorite(id: String, channelId: String, favorite: Boolean) {
        favoriteCalls += Triple(id, channelId, favorite)
        val base = seedChannels[id] ?: return
        seedChannels[id] = base.copy(
            channels = base.channels.map {
                if (it.id == channelId) it.copy(favorite = favorite) else it
            },
        )
        val subs = current.subscriptions.map {
            if (it.id == id) {
                it.copy(favoriteCount = it.favoriteCount + if (favorite) 1 else -1)
            } else {
                it
            }
        }
        current = current.copy(subscriptions = subs)
    }

    override suspend fun epg(id: String, channelIds: List<String>): Map<String, List<IptvProgramme>> =
        epgProgrammes.filterKeys { it in channelIds }

    override suspend fun probe(id: String, channelIds: List<String>): Map<String, Long> =
        probeLatency.filterKeys { it in channelIds }

    override suspend fun setGlobalEpg(url: String) {
        globalEpgWrites += url
        current = current.copy(globalEpgUrl = url)
    }
}