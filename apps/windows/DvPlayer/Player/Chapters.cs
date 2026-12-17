using System.Text.Json;

namespace DvPlayer.Player;

/// <summary>
/// mpv <c>chapter-list</c> 里的一章：<see cref="Index"/> 是 0 基章号
/// （和 <c>set_property chapter</c> 的参数同一个数），<see cref="StartSeconds"/>
/// 是该章起点（秒，和 <c>time-pos</c> 同一时间基）。
/// </summary>
public sealed record ChapterMark(int Index, string Title, double StartSeconds);

/// <summary>
/// 章节快照派生与进度条刻度命中 / 抽稀的纯函数；PlayWindow 的进度条和单元测试共用。
/// 无状态、不碰 mpv。macOS 端 <c>Player/Chapters.swift</c> 与本文件同构。
/// </summary>
public static class Chapters
{
    /// <summary>点击命中半径（像素）：离刻度不超过这个距离算点中该章。</summary>
    public const double TickHitRadiusPx = 6;

    /// <summary>刻度之间的最小间距（像素）：章节密集时抽稀，别糊成一条线。</summary>
    public const double MinTickSpacingPx = 3;

    /// <summary>起点为 0 的章视为片子开头，不画刻度（进度条左缘就是起点）。</summary>
    public const double ZeroStartSeconds = 0.05;

    /// <summary>
    /// 解析 mpv <c>chapter-list</c> 的返回值（<c>[{title, time}, ...]</c>）。
    /// 无章节 / 数据不对就返回空，调用方按「无刻度」降级，不报错。
    /// </summary>
    public static List<ChapterMark> Parse(JsonElement value)
    {
        var marks = new List<ChapterMark>();
        if (value.ValueKind != JsonValueKind.Array)
        {
            return marks;
        }

        var position = 0;
        foreach (var item in value.EnumerateArray())
        {
            // 章号取数组位置（mpv 的编号）：坏条目跳过也不影响后面章的编号。
            if (item.ValueKind == JsonValueKind.Object &&
                item.TryGetProperty("time", out var time) &&
                time.ValueKind == JsonValueKind.Number)
            {
                var seconds = time.GetDouble();
                if (seconds >= 0)
                {
                    var title = item.TryGetProperty("title", out var titleElement) &&
                                titleElement.ValueKind == JsonValueKind.String
                        ? titleElement.GetString() ?? ""
                        : "";
                    marks.Add(new ChapterMark(position, title, seconds));
                }
            }

            position++;
        }

        return marks;
    }

    /// <summary>
    /// 要画的刻度：去掉起点为 0 的章、越界的章，密集时抽稀
    /// （离上一条不足 <see cref="MinTickSpacingPx"/> 的不画）。
    /// </summary>
    public static List<ChapterMark> ForDrawing(
        IReadOnlyList<ChapterMark> chapters, double durationSeconds, double width)
    {
        var drawn = new List<ChapterMark>();
        if (chapters.Count == 0 || durationSeconds <= 0 || width <= 0)
        {
            return drawn;
        }

        var lastX = double.NegativeInfinity;
        foreach (var chapter in chapters)
        {
            if (chapter.StartSeconds <= ZeroStartSeconds)
            {
                continue;
            }

            var x = width * chapter.StartSeconds / durationSeconds;
            if (x < 0 || x > width || x - lastX < MinTickSpacingPx)
            {
                continue;
            }

            lastX = x;
            drawn.Add(chapter);
        }

        return drawn;
    }

    /// <summary>
    /// 悬停提示文本：标题（非空时）或「第 N 章」，加该章的时间区间
    /// （起点–终点；终点是下一章的起点，最后一章取总片长）。
    /// 片长未知又没有下一章时只给起点。时间格式化由调用方传入
    /// （和进度条时间文本同口径，双端一致）。
    /// </summary>
    public static string HoverText(
        ChapterMark chapter, IReadOnlyList<ChapterMark> chapters,
        double totalSeconds, Func<double, string> formatTime)
    {
        // 终点 = min(下一章起点, 已知片长)；都没有就只剩起点。
        double? end = null;
        foreach (var other in chapters)
        {
            if (other.Index > chapter.Index && (end is null || other.StartSeconds < end))
            {
                end = other.StartSeconds;
            }
        }

        if (totalSeconds > 0 && (end is null || totalSeconds < end))
        {
            end = totalSeconds;
        }

        var title = chapter.Title.Trim();
        var label = title.Length > 0 ? title : $"第 {chapter.Index + 1} 章";
        var range = end is { } endTime && endTime > chapter.StartSeconds
            ? $"{formatTime(chapter.StartSeconds)}–{formatTime(endTime)}"
            : formatTime(chapter.StartSeconds);
        return $"{label} · {range}";
    }

    /// <summary>
    /// 点击进度条上的 x（宽 width 像素、总长 durationSeconds 秒）命中的章：
    /// 最近的刻度都不超过 <see cref="TickHitRadiusPx"/> 才返回，多条挨着时取最近的；
    /// 否则返回 null（按普通点击 seek 处理）。返回 mpv 章号。
    /// </summary>
    public static int? HitIndex(
        IReadOnlyList<ChapterMark> chapters, double durationSeconds, double x, double width)
    {
        if (chapters.Count == 0 || durationSeconds <= 0 || width <= 0)
        {
            return null;
        }

        int? best = null;
        var bestDistance = TickHitRadiusPx;
        foreach (var chapter in chapters)
        {
            var tick = width * chapter.StartSeconds / durationSeconds;
            var distance = Math.Abs(x - tick);
            if (distance <= bestDistance)
            {
                best = chapter.Index;
                bestDistance = distance;
            }
        }

        return best;
    }
}