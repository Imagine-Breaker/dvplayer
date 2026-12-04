package com.dvplayer.ui.phone.danmaku

import java.util.Locale

/**
 * 弹幕 → ASS。滚动 / 顶部 / 底部三种，按行错开，避免同一秒叠在一起。
 *
 * 移植自桌面端 `DanmakuAss`（macOS Swift / Windows C# 同一套算法）：
 * - 显示区域是画面高度的百分比（10–100），限制弹幕占用的高度；
 * - 全片均匀取样至多 [MAX_COMMENTS] 条，避免弹幕全堆在片头；
 * - 区域越小，字号 / 行高 / 边距同比收敛。
 *
 * 生成的 ASS 交给 mpv 当**次字幕**显示，时轴由 mpv 按播放器时间走，
 * 与滚动 / 倍速 / seek 天然同步。
 */
object DanmakuAss {
    const val WIDTH = 1920.0
    const val HEIGHT = 1080.0

    /** 全片均匀取样上限（旧实现只取最早的 3000 条，尾部整段空）。 */
    const val MAX_COMMENTS = 1000

    /**
     * 中文字体。Android 系统自带 Noto Sans CJK；libass 找不到时按 fontconfig 退回。
     */
    private const val FONT = "Noto Sans CJK SC"

    fun build(comments: List<DanmakuComment>, areaPercent: Int): String {
        val area = areaPercent.coerceIn(10, 100)
        val lines = ArrayList<String>(comments.size + 16)
        lines += "[Script Info]"
        lines += "ScriptType: v4.00+"
        lines += "PlayResX: ${WIDTH.toInt()}"
        lines += "PlayResY: ${HEIGHT.toInt()}"
        lines += "WrapStyle: 2"
        lines += "ScaledBorderAndShadow: yes"
        lines += ""
        lines += "[V4+ Styles]"
        lines += "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding"
        lines += "Style: DM,$FONT,48,&H00FFFFFF,&H00FFFFFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2,1,7,0,0,0,1"
        lines += ""
        lines += "[Events]"
        lines += "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text"

        val sorted = comments.sortedBy { it.time }
        val sampled = uniformSample(sorted, MAX_COMMENTS)

        // 区域 = 从画面顶部往下的一块；全屏（100）时下面的算式和原行为一致。
        val scale = (area / 100.0).coerceIn(0.1, 1.0)
        val usableHeight = HEIGHT * scale
        val lineHeight = minOf(62.0, maxOf(28.0, 62 * scale))
        val verticalMargin = 120 * scale
        val laneCount = maxOf(1, ((usableHeight - verticalMargin) / lineHeight).toInt())
        val edgeInset = maxOf(8.0, 40 * scale)
        val scrollInset = maxOf(6.0, 30 * scale)

        val scrollFree = DoubleArray(laneCount)
        val topFree = DoubleArray(maxOf(1, laneCount / 2))
        val bottomFree = DoubleArray(maxOf(1, laneCount / 2))

        // 样式串缓存：同一集里字号 / 颜色反复出现，别每条都做一次格式化。
        val styleCache = HashMap<Int, String>()
        val textCache = HashMap<String, String>()

        for (comment in sampled) {
            val text = textCache.getOrPut(comment.text) { sanitize(comment.text) }
            if (text.isEmpty()) continue

            // 全屏档不缩字号；区域受限时收敛到 24–48。
            val nominal = if (comment.size > 0) minOf(64, maxOf(28, comment.size * 2)) else 48
            val size = if (scale >= 1.0) {
                nominal
            } else {
                minOf(48, maxOf(24, Math.round(nominal * scale).toInt()))
            }
            val styleKey = (size shl 24) or (comment.color and 0x00FF_FFFF)
            val style = styleCache.getOrPut(styleKey) {
                "{\\fs$size\\c${assColor(comment.color)}}"
            }
            val start = maxOf(0.0, comment.time)

            when (comment.mode) {
                4, 5 -> {
                    // 顶部 / 底部：固定 4 秒，占一行。
                    val isTop = comment.mode == 5
                    val free = if (isTop) topFree else bottomFree
                    var lane = free.indexOfFirst { it <= start }
                    if (lane < 0) lane = 0
                    val y = edgeInset + lane * lineHeight
                    free[lane] = start + 4
                    val position = if (isTop) {
                        "{\\an8\\pos(${WIDTH.toInt() / 2},${y.toInt()})}"
                    } else {
                        "{\\an2\\pos(${WIDTH.toInt() / 2},${(usableHeight - y).toInt()})}"
                    }
                    lines += dialogue(start, start + 4, position + text, style)
                }

                else -> {
                    // 滚动：9 秒从右到左；估算文字宽度，排队等前面的让出位置。
                    val textWidth = text.length * size * 0.95
                    val duration = 9.0
                    var lane = scrollFree.indexOfFirst { it <= start }
                    if (lane < 0) lane = 0
                    val y = scrollInset + lane * lineHeight
                    scrollFree[lane] = start + duration * 0.45
                    val x1 = WIDTH
                    val x2 = -textWidth
                    val effect = "{\\move(${x1.toInt()},${y.toInt()},${x2.toInt()},${y.toInt()})}"
                    lines += dialogue(start, start + duration, effect + text, style)
                }
            }
        }

        return lines.joinToString("\n") + "\n"
    }

    /** 全片均匀取样：排序后按时间等距挑最多 [limit] 条，保持顺序、不重复。 */
    internal fun uniformSample(
        sorted: List<DanmakuComment>,
        limit: Int,
    ): List<DanmakuComment> {
        if (sorted.size <= limit || limit <= 0) return sorted
        val picked = ArrayList<DanmakuComment>(limit)
        for (i in 0 until limit) {
            val index = (i.toDouble() * sorted.size / limit).toInt()
            if (index < sorted.size) picked += sorted[index]
        }
        return picked
    }

    private fun dialogue(start: Double, end: Double, text: String, style: String): String =
        "Dialogue: 0,${timestamp(start)},${timestamp(end)},DM,,0,0,0,,$style$text"

    private fun timestamp(seconds: Double): String {
        val total = maxOf(0.0, seconds)
        val hours = total.toInt() / 3600
        val minutes = total.toInt() % 3600 / 60
        val secs = total - total.toInt()
        return String.format(
            Locale.US,
            "%d:%02d:%05.2f",
            hours,
            minutes,
            (total.toInt() % 60) + secs,
        )
    }

    /** ASS 颜色是 `&HAABBGGRR`。 */
    private fun assColor(rgb: Int): String {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        return String.format(Locale.US, "&H00%02X%02X%02X&", b, g, r)
    }

    /** ASS 的 `{}` 是样式指令、`\` 是转义符；弹幕文本里全换成全角 / 空格。 */
    internal fun sanitize(text: String): String = text
        .replace("\r", " ")
        .replace("\n", " ")
        .replace("{", "｛")
        .replace("}", "｝")
        .replace("\\", "／")
        .trim()
}
