package com.dvplayer.ui.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.dvplayer.design.DvGlyph
import com.dvplayer.design.DvTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

/**
 * 频道台标加载（口径同手机侧 IptvScreen 的 RemoteLogo / rememberLogo）。
 *
 * 台标是订阅源里的外链地址，[com.dvplayer.data.DvRepository.bitmap] 走
 * hub 的 `源 id:路径` 路由、解析不了外部 URL，所以和手机一样直连下载：
 * 缓存 + 在途去重（同 URL 并发只发一次请求）+ 限长读流 + 8 秒超时。
 * 失败记 null，坏地址不反复重试；缓存超 512 张整表清空（台标都是小图）。
 */

/// 台标缓存。列表在后台线程也可能触发加载（预取 / 重建），普通 HashMap
/// 并发读写会损坏，必须加锁；失败记 null，坏地址不反复重试。
private val logoCache: MutableMap<String, Bitmap?> =
    Collections.synchronizedMap(HashMap())

/// 在途去重：同一 URL 的并发加载共享一个下载。先登记者负责下载，其余等结果。
private val logoInFlight: MutableMap<String, CompletableDeferred<Bitmap?>> =
    Collections.synchronizedMap(HashMap())

/// 台标字节上限：图标都是小图，超限一律当坏地址，别把带宽吃光。
private const val MAX_LOGO_BYTES = 2 * 1024 * 1024

/** 限长读流：超过 limit 直接返回 null（调用方当加载失败处理）。 */
internal fun readBoundedLogo(input: InputStream, limit: Int): ByteArray? {
    val output = java.io.ByteArrayOutputStream(limit)
    val chunk = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val read = input.read(chunk)
        if (read <= 0) break
        total += read
        if (total > limit) return null
        output.write(chunk, 0, read)
    }
    return output.toByteArray()
}

/** 记住一个台标地址的位图；下载中 / 失败都是 null（调用方落占位图标）。 */
@Composable
internal fun rememberTvLiveLogo(url: String): Bitmap? {
    var bitmap by remember(url) { mutableStateOf(synchronized(logoCache) { logoCache[url] }) }
    LaunchedEffect(url) {
        if (synchronized(logoCache) { logoCache.containsKey(url) }) return@LaunchedEffect
        // 在途去重：先登记者负责下载，并发同 URL 等它的结果。
        val registration = synchronized(logoInFlight) {
            logoInFlight[url]?.let { it to false } ?: run {
                val created = CompletableDeferred<Bitmap?>()
                logoInFlight[url] = created
                created to true
            }
        }
        val (deferred, owner) = registration
        var loaded: Bitmap? = null
        if (owner) {
            try {
                loaded = withContext(Dispatchers.IO) {
                    try {
                        val connection = URL(url).openConnection() as HttpURLConnection
                        connection.connectTimeout = 8_000
                        connection.readTimeout = 8_000
                        connection.connect()
                        if (!connection.responseCode.toString().startsWith("2")) {
                            null
                        } else {
                            connection.inputStream.use { stream ->
                                readBoundedLogo(stream, MAX_LOGO_BYTES)
                                    ?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                            }
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
                synchronized(logoCache) {
                    // 频道最多几万个，台标位图不能无限囤：超量整表清空重来。
                    if (logoCache.size > 512) logoCache.clear()
                    logoCache[url] = loaded
                }
            } finally {
                // 唤醒等待者：owner 协程中途被取消时 loaded 还是 null，等待者
                // 拿到空台标；缓存不写，后续组合会重试。
                deferred.complete(loaded)
                synchronized(logoInFlight) {
                    if (logoInFlight[url] === deferred) logoInFlight.remove(url)
                }
            }
        } else {
            loaded = deferred.await()
        }
        bitmap = loaded
    }
    return bitmap
}

/**
 * 行内台标块：地址为空 / 下载失败都落 [DvGlyph.Live] 占位（同手机口径），
 * 加载成功画原图。外层是带底色的方框，这里只画内容。
 */
@Composable
internal fun TvLiveLogo(url: String?) {
    val palette = DvTheme.palette
    if (url.isNullOrBlank()) {
        DvGlyph(DvGlyph.Live, tint = palette.faint, sizeDp = 16)
        return
    }
    val bitmap = rememberTvLiveLogo(url)
    if (bitmap != null) {
        Image(
            bitmap.asImageBitmap(),
            null,
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Fit,
        )
    } else {
        DvGlyph(DvGlyph.Live, tint = palette.faint, sizeDp = 16)
    }
}