package com.dvplayer.ui.phone.player

import com.dvplayer.core.PlayRecord
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 一部剧（或一部电影）的片头 / 片尾标记，时间都是**绝对毫秒**。
 *
 * `introEndMs` 是片头结束（从这往后正常看），`outroStartMs` 是片尾开始
 * （到这提示「跳过片尾」）。和桌面端 `skip-markers.json` 同一套思路。
 */
@Serializable
data class SkipMarker(
    val introEndMs: Long? = null,
    val outroStartMs: Long? = null,
    /** 这部剧的跳过开关：关掉后标记保留但全部不生效。 */
    val enabled: Boolean = true,
    /** 片尾自动跳（true）还是只浮「跳过片尾」按钮（false，和桌面端一致）。 */
    val autoOutro: Boolean = false,
) {
    val isEmpty: Boolean get() = introEndMs == null && outroStartMs == null

    /**
     * 起播点落在片头里才返回要跳到的位置；续播点已经在片头后面就不动。
     *
     * 和桌面端同一套边界：标记太靠前（≤1 秒）当误触，标记贴着片尾（离结束
     * 不到 1 秒）也当误触，免得一跳就播完。
     */
    fun introTarget(startMs: Long, durationMs: Long): Long? {
        if (!enabled) return null
        val intro = introEndMs ?: return null
        if (intro <= 1_000) return null
        if (durationMs > 1_000 && intro >= durationMs - 1_000) return null
        return if (startMs < intro - 500) intro else null
    }

    /** 进度进了片尾区间：浮出「跳过片尾」，但不自动跳。 */
    fun inOutro(positionMs: Long, durationMs: Long): Boolean {
        if (!enabled) return false
        val outro = outroStartMs ?: return false
        if (outro <= 1_000) return false
        if (positionMs < outro) return false
        return durationMs <= 0 || positionMs < durationMs
    }
}

/**
 * 片头片尾的键：剧名优先。各源的 `PlayRecord.seriesTitle` 给的就是剧名；
 * 电影 / 没有剧名时用条目 id。
 *
 * [episodeSeriesTitle] 是选集加载拿到的标题：从剧 id 进来是剧名，从季 id
 * 进来是季名——所以记录里的剧名要排在它前面，否则同一部剧的标记会被季
 * 拆开。
 */
fun skipMarkerKey(
    itemId: String,
    episodeSeriesTitle: String?,
    recordSeriesTitle: String?,
    recordTitle: String?,
): String = recordSeriesTitle?.takeIf { it.isNotBlank() }
    ?: episodeSeriesTitle?.takeIf { it.isNotBlank() }
    ?: recordTitle?.takeIf { it.isNotBlank() }
    ?: itemId

/**
 * 从播放记录里挑出这部剧的剧名：当前集自己的记录优先，其次同季的任一记录
 * （季详情页 / 继续观看第一次播某一集时，当前集可能还没有记录）。
 *
 * [seriesId] 为空时不做同季回退——那时「同季」无从谈起，`parentId` 为空
 * 的电影 / 合集记录不能被当成这一集的剧名。
 */
fun recordSeriesTitleFor(
    records: List<PlayRecord>,
    itemId: String,
    seriesId: String?,
): String? {
    records.firstOrNull { it.itemId == itemId }
        ?.seriesTitle?.takeIf { it.isNotBlank() }
        ?.let { return it }
    if (seriesId == null) return null
    return records.firstOrNull {
        it.parentId == seriesId && it.seriesTitle?.isNotBlank() == true
    }?.seriesTitle
}

/**
 * 标记的本地存储：`filesDir/skip-markers.json`。
 *
 * 键是剧名——同一部剧所有集通用；电影没有剧，键就是它自己的条目 id，
 * 等于只对这部片生效。文件坏了就当没标过，不让一个手改过的 json 把播放页
 * 卡住。
 */
class SkipMarkerStore(private val file: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun load(): Map<String, SkipMarker> = runCatching {
        if (!file.isFile) emptyMap() else json.decodeFromString<Map<String, SkipMarker>>(file.readText())
    }.getOrDefault(emptyMap())

    fun marker(key: String): SkipMarker = load()[key] ?: SkipMarker()

    /** 空标记顺手把键删掉，文件不会越攒越大。 */
    fun save(key: String, marker: SkipMarker) {
        val all = load().toMutableMap()
        if (marker.isEmpty) all.remove(key) else all[key] = marker
        runCatching {
            file.parentFile?.mkdirs()
            // 先写同目录临时文件再 rename：写到一半进程被杀不会留下半截 JSON
            // （半截 JSON 会被 load 当成「没标过」，整份标记一起丢）。
            val tmp = File(file.absolutePath + ".tmp")
            tmp.writeText(json.encodeToString(all))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
