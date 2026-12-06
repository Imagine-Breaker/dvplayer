package com.dvplayer.ui.phone.danmaku

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.security.MessageDigest
import java.util.Base64

/**
 * 一条弹幕（弹弹play v2 的 `{"p":"时间,模式,颜色,用户","m":"文本"}`）。
 * 字段含义与桌面端 `DanmakuComment` 一致：
 * - [mode]：1–3 滚动，4 底部，5 顶部。
 * - [size]：字号（v2 JSON 没有，只有老 XML 才有；0 表示按基准 48 处理）。
 * - [color]：0xRRGGBB。
 */
data class DanmakuComment(
    val time: Double,
    val mode: Int,
    val size: Int,
    val color: Int,
    val text: String,
)

/** 取弹幕失败时抛出的可读异常（信息直接展示给用户）。 */
class DanmakuException(message: String) : Exception(message)

/** 一次取弹幕的结果：匹配到的 episodeId + 解析好的弹幕（改区域复用它，不重新联网）。 */
data class DanmakuResult(val episodeId: Int, val comments: List<DanmakuComment>)

/**
 * 弹幕体解析：v2 现在是 JSON（`{"comments":[{"p":"...","m":"..."}]}`），
 * 老接口 / 缓存是 XML（`<d p="时间,模式,字号,颜色,…">文本</d>`）。两种都认。
 */
object DanmakuParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val xmlDialog = Regex(
        """<d\s+p="([^"]*)"[^>]*>(.*?)</d>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    fun parse(body: String): List<DanmakuComment> {
        val text = body.trim()
        if (text.isEmpty()) return emptyList()

        // 先按 JSON 试。
        if (text.startsWith("{")) {
            val comments = runCatching { parseJson(text) }.getOrDefault(emptyList())
            if (comments.isNotEmpty()) return comments
        }
        // 退回 XML。
        return parseXml(text)
    }

    private fun parseJson(body: String): List<DanmakuComment> {
        val root = json.parseToJsonElement(body).jsonObject
        val list = root["comments"]?.jsonArray ?: return emptyList()
        return list.mapNotNull { element ->
            val item = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val raw = item["p"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val text = item["m"]?.jsonPrimitive?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            commentFromP(raw, text)
        }
    }

    private fun parseXml(body: String): List<DanmakuComment> {
        return xmlDialog.findAll(body).mapNotNull { match ->
            val raw = match.groupValues[1]
            val text = unescapeXml(match.groupValues[2]).trim()
            if (text.isEmpty()) null else commentFromP(raw, text)
        }.toList()
    }

    /**
     * `p` 字段：JSON 是 4 段（时间,模式,颜色,用户），XML 是 8 段（时间,模式,字号,颜色,…）。
     * 少于 4 段直接丢弃。
     */
    private fun commentFromP(raw: String, text: String): DanmakuComment? {
        val fields = raw.split(',')
        if (fields.size < 4) return null
        val time = fields[0].trim().toDoubleOrNull() ?: return null
        val mode = fields[1].trim().toIntOrNull() ?: return null
        var size = 0
        val color: Int
        if (fields.size >= 8) {
            size = fields[2].trim().toIntOrNull() ?: 0
            color = fields[3].trim().toIntOrNull() ?: return null
        } else {
            color = fields[2].trim().toIntOrNull() ?: return null
        }
        return DanmakuComment(time = time, mode = mode, size = size, color = color, text = text)
    }

    private fun unescapeXml(text: String): String = text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

/**
 * 按「剧名 + 集号」从搜索结果里挑 episodeId。
 * 移植自桌面端 `DanmakuService.episodeId` / `movieEpisodeId`：
 * - 先找标题里带「第 N 话 / 集」的；
 * - 再退回第 N 条；
 * - 再退回第一条。
 * 电影只认 `type == "movie"` 且片名归一化后完全相等的条目。
 */
object DanmakuMatch {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 片名比对：去掉空白和标点，全半角 / 空格差异不影响。 */
    fun normalized(title: String): String =
        title.lowercase().filter { it.isLetterOrDigit() }

    /** 标题里是不是这一集：「第1」不能命中「第10」，数字后面还有数字就不算。 */
    fun matchesEpisode(title: String, episode: Int): Boolean {
        val number = episode.toString()
        for (prefix in listOf("第", "第 ")) {
            val needle = prefix + number
            var from = 0
            while (true) {
                val at = title.indexOf(needle, from)
                if (at < 0) break
                val afterIndex = at + needle.length
                val after = title.getOrNull(afterIndex)
                if (after == null || !after.isDigit()) return true
                from = afterIndex
            }
        }
        return false
    }

    fun episodeIdFromSearch(body: String, episode: Int): Int? {
        val animes = animesOf(body)
        for (anime in animes) {
            val episodes = anime["episodes"]?.jsonArray ?: continue
            if (episodes.isEmpty()) continue

            for (element in episodes) {
                val item = runCatching { element.jsonObject }.getOrNull() ?: continue
                val title = item["episodeTitle"]?.jsonPrimitive?.contentOrNull ?: ""
                if (matchesEpisode(title, episode)) {
                    item["episodeId"]?.jsonPrimitive?.intOrNull?.let { return it }
                }
            }
            episodes.getOrNull(episode - 1)?.let { element ->
                runCatching { element.jsonObject }.getOrNull()
                    ?.get("episodeId")?.jsonPrimitive?.intOrNull?.let { return it }
            }
            episodes.firstOrNull()?.let { element ->
                runCatching { element.jsonObject }.getOrNull()
                    ?.get("episodeId")?.jsonPrimitive?.intOrNull?.let { return it }
            }
        }
        return null
    }

    fun movieEpisodeIdFromSearch(body: String, title: String): Int? {
        val wanted = normalized(title)
        for (anime in animesOf(body)) {
            if (anime["type"]?.jsonPrimitive?.contentOrNull != "movie") continue
            val name = normalized(anime["animeTitle"]?.jsonPrimitive?.contentOrNull ?: "")
            if (name != wanted) continue
            val first = anime["episodes"]?.jsonArray?.firstOrNull() ?: continue
            runCatching { first.jsonObject }.getOrNull()
                ?.get("episodeId")?.jsonPrimitive?.intOrNull?.let { return it }
        }
        return null
    }

    private fun animesOf(body: String): List<kotlinx.serialization.json.JsonObject> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val animes = root["animes"]?.jsonArray ?: return emptyList()
        return animes.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
    }
}

/**
 * 弹弹play v2 客户端（AppId + 签名鉴权）。
 *
 * 只做两件事：按「剧名 + 集号」找 episodeId，再取这一集的弹幕。
 * 鉴权三件套：`X-AppId` / `X-Timestamp` / `X-Signature`，
 * 签名 = Base64(SHA256(AppId + Timestamp + Path + AppSecret))。
 */
class DanmakuService(
    private val base: String = DEFAULT_BASE,
    private val client: OkHttpClient = OkHttpClient(),
) {
    companion object {
        const val DEFAULT_BASE = "https://api.dandanplay.net"
    }

    suspend fun fetch(
        title: String,
        episode: Int?,
        appId: String,
        appSecret: String,
    ): DanmakuResult = withContext(Dispatchers.IO) {
        val episodeId = if (episode != null) {
            val body = get(
                path = "/api/v2/search/episodes",
                query = mapOf("anime" to title, "episode" to episode.toString()),
                appId = appId,
                appSecret = appSecret,
            )
            DanmakuMatch.episodeIdFromSearch(body, episode)
                ?: throw DanmakuException("弹弹play 没匹配到这一集")
        } else {
            val body = get(
                path = "/api/v2/search/episodes",
                query = mapOf("anime" to title, "episode" to "1"),
                appId = appId,
                appSecret = appSecret,
            )
            DanmakuMatch.movieEpisodeIdFromSearch(body, title)
                ?: throw DanmakuException("弹弹play 库里没有这部片")
        }

        val commentBody = get(
            path = "/api/v2/comment/$episodeId",
            query = mapOf("withRelated" to "true", "chConvert" to "1"),
            appId = appId,
            appSecret = appSecret,
        )
        val comments = DanmakuParser.parse(commentBody)
        if (comments.isEmpty()) throw DanmakuException("这一集没有弹幕")
        DanmakuResult(episodeId = episodeId, comments = comments)
    }

    private fun get(
        path: String,
        query: Map<String, String>,
        appId: String,
        appSecret: String,
    ): String {
        val url = (base.trimEnd('/') + path).toHttpUrl().newBuilder().apply {
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()

        val request = Request.Builder()
            .url(url)
            .apply {
                headers(path, appId, appSecret).forEach { (k, v) -> header(k, v) }
            }
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = response.header("X-Error-Message").orEmpty()
                throw DanmakuException(
                    if (detail.isEmpty()) "弹弹play 返回 HTTP ${response.code}"
                    else "弹弹play 返回 HTTP ${response.code}（$detail）",
                )
            }
            return body
        }
    }

    private fun headers(path: String, appId: String, appSecret: String): Map<String, String> {
        val timestamp = (System.currentTimeMillis() / 1000).toString()
        val raw = appId + timestamp + path + appSecret
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val signature = Base64.getEncoder().encodeToString(digest)
        return mapOf(
            "X-AppId" to appId,
            "X-Timestamp" to timestamp,
            "X-Signature" to signature,
            "Accept" to "application/json",
            "User-Agent" to "DVPlayer/1.0",
        )
    }
}
