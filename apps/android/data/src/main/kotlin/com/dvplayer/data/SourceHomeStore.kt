package com.dvplayer.data

import android.content.Context
import com.dvplayer.core.MediaItem
import com.dvplayer.core.PlayRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 源首页首屏的磁盘快照：每库一行条目 / hero 候选池 / 继续观看记录。
 *
 * 第二次启动先显上一次缓存（内容秒出），再在后台刷新回写——与 [LastPlayedStore]、
 * 核心库统计缓存同一套 cache-first 思路。只存展示数据：连接状态 / 延迟 /
 * 可达性是实时态，不落这里。
 *
 * 失效与刷新策略：
 * - 每次首屏拉取成功后按源整份回写；拉取失败保留旧快照——宁可晚一点，
 *   不在网络抖动时把已有内容刷没；
 * - 源被删除时由调用方（[DvRepository.removeSource]）删掉该源快照；
 * - 文件损坏当作没有缓存（[load] 回 null、不抛），下次成功刷新直接覆盖重建；
 * - 快照只是「先显」加速器，本身没有 TTL：是否重拉、何时重拉由页面按库
 * 列表 / 内容修订号决定（见 SourceHomeScreen 的门控）。
 *
 * **线程**：读写都是小文件同步 IO，调用方放工作线程。
 */
@Serializable
data class SourceHomeSnapshot(
    /** 快照按哪份库列表拉的；只作排查与校验参考，不作失效判据。 */
    val libIds: List<String> = emptyList(),
    /** libraryId → 该库第一页前 12 条（首页每库一行的版式上限）。 */
    val rows: Map<String, List<MediaItem>> = emptyMap(),
    /** hero 候选池（打散、带图过滤后的顺序原样保留）。 */
    val candidates: List<MediaItem> = emptyList(),
    /** 该源的继续观看记录（与页面 refreshWatches 同口径，至多 8 条）。 */
    val watches: List<PlayRecord> = emptyList(),
    /** 写入时刻（epoch 毫秒）；只作排查参考。 */
    val savedAt: Long = 0L,
)

/**
 * 按源各一份快照文件（`filesDir/dv_home_cache/dv_home_<sourceId>.json`）。
 *
 * 分源存而不是整表存：单源刷新成功只重写自己那份，别的源不受牵连；
 * 某个文件损坏也只丢一个源的先显。
 */
class SourceHomeStore(private val dir: File) {

    /** 没有缓存 / 文件损坏都回 null（不抛），调用方按「无缓存」处理。 */
    fun load(sourceId: String): SourceHomeSnapshot? {
        val text = runCatching { fileFor(sourceId).readText() }.getOrNull() ?: return null
        return runCatching { json.decodeFromString(serializer, text) }.getOrNull()
    }

    /** 整份覆盖写。先写临时文件再改名，避免进程中途退出留下半个 JSON。 */
    fun save(sourceId: String, snapshot: SourceHomeSnapshot) {
        runCatching {
            if (!dir.isDirectory) dir.mkdirs()
            val file = fileFor(sourceId)
            val text = json.encodeToString(serializer, snapshot)
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeText(text)
            // rename 在目标已存在时行为依平台而异：先删旧名再改，失败就算了——
            // 缓存只是加速器，写不进去下次再写。
            file.delete()
            tmp.renameTo(file)
        }
    }

    /** 源被删除时调用：快照不留着给下一次「复活」先显。 */
    fun remove(sourceId: String) {
        runCatching { fileFor(sourceId).delete() }
    }

    private fun fileFor(sourceId: String): File {
        // sourceId 正常是 UUID 一类的安全字符；防御性过滤路径分隔符等，
        // 前缀保留原名便于排查。过滤后为空（理论上不会）用固定占位。
        val safe = sourceId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return File(dir, "dv_home_${safe.ifEmpty { "src" }}.json")
    }

    companion object {
        fun forContext(context: Context): SourceHomeStore =
            SourceHomeStore(File(context.applicationContext.filesDir, "dv_home_cache"))

        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = SourceHomeSnapshot.serializer()
    }
}