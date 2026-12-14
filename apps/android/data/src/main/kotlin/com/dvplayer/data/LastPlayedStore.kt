package com.dvplayer.data

import android.content.Context
import com.dvplayer.core.PlayRecord
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 源卡片「最后播放」的磁盘缓存（sourceId → epoch 毫秒）。
 *
 * 媒体首页打开时先读这里立即渲染，再在后台用 `records()` 刷新回写——
 * 网络差时卡片那行「最后播放 X 前」不用等网络往返。只存展示性数据：
 * 连接状态 / 可达性 / 延迟是实时态，不落这里。
 *
 * 失效与刷新策略（与 [SourceListScreen] 的约定一致）：
 * - 每次成功的 records() 拉取后整表回写；某条源这轮没回来（失败 / 未连接）
 *   就保留旧值——宁可晚一点，不在网络抖动时把已有数据刷没；
 * - 源被删除时由调用方按存活配置剪掉；
 * - 文件损坏当作没有缓存（不抛），下次成功刷新直接覆盖重建。
 *
 * **线程**：读写都是小文件同步 IO，调用方放工作线程。
 */
class LastPlayedStore(private val file: File) {

    fun load(): Map<String, Long> {
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyMap()
        return runCatching {
            json.decodeFromString(serializer, text)
        }.getOrDefault(emptyMap())
    }

    /** 整表覆盖写。先写临时文件再改名，避免进程中途退出留下半个 JSON。 */
    fun save(snapshot: Map<String, Long>) {
        runCatching {
            val text = json.encodeToString(serializer, snapshot)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(text)
            // rename 在目标已存在时行为依平台而异：先删旧名再改，失败就算了——
            // 缓存只是加速器，写不进去下次再写。
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        private const val FILE = "dv_last_played.json"

        fun forContext(context: Context): LastPlayedStore =
            LastPlayedStore(File(context.applicationContext.filesDir, FILE))

        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = MapSerializer(String.serializer(), Long.serializer())
    }
}

/**
 * records() → 按源聚合「最后播放」（epoch 毫秒）。
 *
 * 核心给的 [PlayRecord.lastPlayed] 是秒；同一源取最新一条。没有记录（null /
 * 非正数）的条目跳过，调用方按「有没有这个 key」决定画不画那行。
 */
fun aggregateLastPlayed(records: List<PlayRecord>): Map<String, Long> =
    records
        .mapNotNull { rec ->
            rec.lastPlayed?.takeIf { it > 0 }?.let { rec.sourceId to it }
        }
        .groupBy { it.first }
        .mapValues { (_, pairs) -> pairs.maxOf { it.second } * 1000 }
