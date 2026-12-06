package com.dvplayer.ui.phone.danmaku

import java.util.Locale
import kotlin.math.roundToInt

/**
 * 弹幕排版：滚动 / 顶部 / 底部三种，按行错开，避免同一秒叠在一起。
 *
 * 移植自桌面端 `DanmakuAss`（macOS Swift / Windows C# 同一套算法）：
 * - 显示区域是画面高度的百分比（10–100），只限制弹幕占用的高度；
 * - 全片均匀取样至多 [MAX_COMMENTS] 条，避免弹幕全堆在片头；
 * - 字号不随区域缩小，靠行距下限让小区域仍能多排几行；
 * - 用户可以按 [fontSize] 直接设 ASS 脚本字号（18–54，默认 24 = 面板 16px）。
 *
 * [plan] 是唯一排版来源：播放器 UI 用它在 Compose 里画弹幕；[build] 把同一份
 * 排版写成 ASS，给仍走 ASS 的调试 / 外部工具用。两个内核不再各自渲染 ASS，
 * 因此字号、位置、滚动完全一致。
 */
object DanmakuAss {
    const val WIDTH = 1920.0
    const val HEIGHT = 1080.0

    /** 全片均匀取样上限（旧实现只取最早的 3000 条，尾部整段空）。 */
    const val MAX_COMMENTS = 1000

    /** 内部是 ASS 脚本字号；面板显示按 720p 基准换算的物理像素，12–36。 */
    const val MIN_FONT_SIZE = 18
    const val MAX_FONT_SIZE = 54
    const val MIN_FONT_PX = 12
    const val MAX_FONT_PX = 36

    /** 默认脚本字号，和 DanmakuPrefs 的默认值一致（720p 上 16px）。 */
    const val DEFAULT_FONT_SIZE = 24

    /** 脚本字号 → 面板像素（按 720p 基准，和参考播放器口径一致）。 */
    fun fontPx(script: Int): Int =
        (script * 720.0 / HEIGHT).roundToInt().coerceIn(MIN_FONT_PX, MAX_FONT_PX)

    /** 面板像素 → 脚本字号。 */
    fun fontScript(px: Int): Int =
        (px * HEIGHT / 720.0).roundToInt().coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)

    /**
     * 中文字体。Compose 用系统字体；ASS 里保留字体名给 libass / 外部工具。
     */
    private const val FONT = "Noto Sans CJK SC"

    /** 一条弹幕在画面坐标系（[WIDTH] × [HEIGHT]）里的排版结果。 */
    data class Event(
        val start: Double,
        val end: Double,
        val mode: Int,
        val text: String,
        val color: Int,
        val size: Int,
        val y: Double,
        val textWidth: Double,
    )

    data class Plan(
        val usableHeight: Double,
        val laneCount: Int,
        /** 行距跟随字号，避免大字号压行。 */
        val lineHeight: Double,
        val events: List<Event>,
    )

    /** 排版：两个内核共用，UI 按播放时间直接画。 */
    fun plan(
        comments: List<DanmakuComment>,
        areaPercent: Int,
        fontSize: Int = DEFAULT_FONT_SIZE,
    ): Plan {
        val area = areaPercent.coerceIn(10, 100)
        val sorted = comments.sortedBy { it.time }
        val sampled = uniformSample(sorted, MAX_COMMENTS)

        // 区域 = 从画面顶部往下的一块。字号不随区域缩；行距跟随字号但有
        // 46 的下限：默认 24 时落在该下限、小区域能排 5 行，大字号按 1.3 倍不压行。
        val scale = (area / 100.0).coerceIn(0.1, 1.0)
        val usableHeight = HEIGHT * scale
        val lineHeight = (fontSize.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE) * 1.3).coerceAtLeast(46.0)
        val verticalMargin = 120 * scale
        val laneCount = maxOf(1, ((usableHeight - verticalMargin) / lineHeight).toInt())
        val edgeInset = maxOf(8.0, 40 * scale)
        val scrollInset = maxOf(6.0, 30 * scale)

        val scrollFree = DoubleArray(laneCount)
        val topFree = DoubleArray(maxOf(1, laneCount / 2))
        val bottomFree = DoubleArray(maxOf(1, laneCount / 2))
        val events = ArrayList<Event>(sampled.size)

        for (comment in sampled) {
            val text = sanitize(comment.text)
            if (text.isEmpty()) continue

            // 用户设的就是字号：默认弹幕直接用它，自带字号的弹幕按同一比例
            // 跟着变（相对关系与桌面端一致）。显示区域不影响字号。
            val nominal = if (comment.size > 0) minOf(64, maxOf(28, comment.size * 2)) else 48
            val size = Math.round(fontSize.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE) * nominal / 48.0)
                .toInt().coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
            val start = maxOf(0.0, comment.time)
            val textWidth = text.length * size * 0.95

            when (comment.mode) {
                4, 5 -> {
                    val isTop = comment.mode == 5
                    val free = if (isTop) topFree else bottomFree
                    var lane = free.indexOfFirst { it <= start }
                    if (lane < 0) lane = 0
                    val y = edgeInset + lane * lineHeight
                    free[lane] = start + 4
                    events += Event(start, start + 4, comment.mode, text, comment.color, size, y, textWidth)
                }

                else -> {
                    var lane = scrollFree.indexOfFirst { it <= start }
                    if (lane < 0) lane = 0
                    val y = scrollInset + lane * lineHeight
                    scrollFree[lane] = start + 9.0 * 0.45
                    events += Event(start, start + 9, comment.mode, text, comment.color, size, y, textWidth)
                }
            }
        }
        return Plan(usableHeight, laneCount, lineHeight, events)
    }

    /** 把同一份排版写成 ASS（供调试 / 外部工具；App 本身不再用 ASS 渲染）。 */
    fun build(
        comments: List<DanmakuComment>,
        areaPercent: Int,
        fontSize: Int = DEFAULT_FONT_SIZE,
    ): String {
        val plan = plan(comments, areaPercent, fontSize)
        val lines = ArrayList<String>(plan.events.size + 16)
        lines += "[Script Info]"
        lines += "ScriptType: v4.00+"
        lines += "PlayResX: ${WIDTH.toInt()}"
        lines += "PlayResY: ${HEIGHT.toInt()}"
        lines += "WrapStyle: 2"
        lines += "ScaledBorderAndShadow: yes"
        lines += ""
        lines += "[V4+ Styles]"
        lines += "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding"
        lines += "Style: DM,$FONT,$DEFAULT_FONT_SIZE,&H00FFFFFF,&H00FFFFFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2,1,7,0,0,0,1"
        lines += ""
        lines += "[Events]"
        lines += "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text"

        val styleCache = HashMap<Int, String>()
        for (event in plan.events) {
            val key = (event.size shl 24) or (event.color and 0x00FF_FFFF)
            val style = styleCache.getOrPut(key) {
                "{\\fs${event.size}\\c${assColor(event.color)}}"
            }
            val position = when (event.mode) {
                5 -> "{\\an8\\pos(${WIDTH.toInt() / 2},${event.y.toInt()})}"
                4 -> "{\\an2\\pos(${WIDTH.toInt() / 2},${(plan.usableHeight - event.y).toInt()})}"
                else -> "{\\move(${WIDTH.toInt()},${event.y.toInt()},-${event.textWidth.toInt()},${event.y.toInt()})}"
            }
            lines += dialogue(event.start, event.end, position + event.text, style)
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
