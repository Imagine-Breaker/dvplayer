package com.dvplayer.ui.tv

import com.dvplayer.core.IptvChannel
import com.dvplayer.core.IptvChannels
import com.dvplayer.core.IptvCore
import com.dvplayer.core.IptvList
import com.dvplayer.core.IptvPlayPlan
import com.dvplayer.core.IptvProgramme
import com.dvplayer.core.IptvSubscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.TimeZone

/**
 * 直播页对共享核心的读写接缝。
 *
 * [IptvCore] 的调用全是阻塞的网络 / 文件操作，界面层统一经本接口走挂起
 * 函数（真实实现见 [IptvCoreTvLiveStore]，内部切 IO 线程）。测试注入替身
 * 喂种子数据，不必碰 JNI。
 */
internal interface TvLiveStore {
    suspend fun list(): IptvList

    /** 保存订阅；[refresh] 为真时紧接着刷新一次（同手机「保存并刷新」）。 */
    suspend fun save(subscription: IptvSubscription, refresh: Boolean): IptvSubscription

    suspend fun remove(id: String)

    suspend fun activate(id: String)

    suspend fun refresh(id: String)

    /** 自动刷新已到期的订阅（进页后台补一轮）。 */
    suspend fun refreshDue(): List<IptvSubscription>

    suspend fun channels(
        id: String,
        group: String = "",
        query: String = "",
        favoritesOnly: Boolean = false,
    ): IptvChannels

    suspend fun favorite(id: String, channelId: String, favorite: Boolean)

    /** 起播计划：直链 + 订阅配置折算的请求头 / 代理（同手机 core.play 口径）。 */
    suspend fun play(id: String, channelId: String): IptvPlayPlan

    /** 节目单预览：返回频道 id → 节目表（时区偏移在实现里折算）。 */
    suspend fun epg(id: String, channelIds: List<String>): Map<String, List<IptvProgramme>>

    /** 延迟测速：返回频道 id → 毫秒。 */
    suspend fun probe(id: String, channelIds: List<String>): Map<String, Long>

    suspend fun setGlobalEpg(url: String)
}

/** [TvLiveStore] 的真实实现：[IptvCore] 的挂起包装，全部切 IO。 */
internal class IptvCoreTvLiveStore(private val core: IptvCore) : TvLiveStore {

    override suspend fun list(): IptvList = withContext(Dispatchers.IO) { core.list() }

    override suspend fun save(subscription: IptvSubscription, refresh: Boolean): IptvSubscription =
        withContext(Dispatchers.IO) {
            val saved = core.save(subscription)
            if (refresh) core.refresh(saved.id) else saved
        }

    override suspend fun remove(id: String) = withContext(Dispatchers.IO) { core.remove(id) }

    override suspend fun activate(id: String) {
        withContext(Dispatchers.IO) { core.activate(id) }
    }

    override suspend fun refresh(id: String) {
        withContext(Dispatchers.IO) { core.refresh(id) }
    }

    override suspend fun refreshDue(): List<IptvSubscription> =
        withContext(Dispatchers.IO) { core.refreshDue() }

    override suspend fun channels(
        id: String,
        group: String,
        query: String,
        favoritesOnly: Boolean,
    ): IptvChannels = withContext(Dispatchers.IO) {
        core.channels(id, group, query, favoritesOnly)
    }

    override suspend fun favorite(id: String, channelId: String, favorite: Boolean) {
        withContext(Dispatchers.IO) { core.favorite(id, channelId, favorite) }
    }

    override suspend fun play(id: String, channelId: String): IptvPlayPlan =
        withContext(Dispatchers.IO) { core.play(id, channelId) }

    override suspend fun epg(id: String, channelIds: List<String>): Map<String, List<IptvProgramme>> =
        withContext(Dispatchers.IO) {
            val offsetMinutes =
                TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000
            core.epg(id, channelIds, offsetMinutes).channels
        }

    override suspend fun probe(id: String, channelIds: List<String>): Map<String, Long> =
        withContext(Dispatchers.IO) { core.probe(id, channelIds) }

    override suspend fun setGlobalEpg(url: String) =
        withContext(Dispatchers.IO) { core.setGlobalEpg(url) }
}

/** 频道行的展示投影（列表组合数据：频道 + 该频道的 EPG / 延迟快照）。 */
internal data class TvLiveChannelRowModel(
    val channel: IptvChannel,
    val programme: List<IptvProgramme>?,
    val latencyMs: Long?,
)