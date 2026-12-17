using System.Text.Json;
using DvPlayer.Player;
using Xunit;

/// <summary>
/// 章节快照派生与进度条刻度命中 / 抽稀（macOS ChaptersTests 同构，覆盖同一组场景）：
/// 1. mpv chapter-list 的解析（正常 / 缺 title / 坏数据 / 空）；
/// 2. 刻度绘制清单：起点为 0 的首章不画、越界不画、密集抽稀；
/// 3. 点击命中：刻度附近取最近章、半径外不命中、无章节不命中；
/// 4. 悬停信息文本：标题 / 「第 N 章」+ 时间区间、片长未知只给起点。
/// </summary>
public class ChapterTests
{
    private static JsonElement ParseJson(string text) => JsonDocument.Parse(text).RootElement;

    // MARK: - 解析

    [Fact]
    public void ParseStandardChapterList()
    {
        // 调查实证的形状：[{title, time}, ...]，time 是浮点秒。
        var value = ParseJson(
            """[{"title":"OP","time":0.0},{"title":"本文","time":9.0},{"title":"ED","time":27.0}]""");
        var marks = Chapters.Parse(value);
        Assert.Equal([0, 1, 2], marks.Select(mark => mark.Index));
        Assert.Equal(["OP", "本文", "ED"], marks.Select(mark => mark.Title));
        Assert.Equal([0.0, 9.0, 27.0], marks.Select(mark => mark.StartSeconds));
    }

    [Fact]
    public void ParseMissingTitleFallsBackToEmpty()
    {
        var marks = Chapters.Parse(ParseJson("""[{"time":3.0}]"""));
        Assert.Single(marks);
        Assert.Equal("", marks[0].Title);
        Assert.Equal(0, marks[0].Index);
    }

    [Fact]
    public void ParseKeepsArrayPositionAsIndex()
    {
        // 坏条目（缺 time / 负 time）跳过，但后面章的编号仍是数组位置
        // （mpv 的章号 = set_property chapter 的参数，不能错位）。
        var value = ParseJson(
            """[{"title":"A","time":0.0},{"title":"坏"},{"title":"B","time":-1.0},{"title":"C","time":12.0}]""");
        var marks = Chapters.Parse(value);
        Assert.Equal(2, marks.Count);
        Assert.Equal(0, marks[0].Index);
        Assert.Equal(3, marks[1].Index);
        Assert.Equal(12.0, marks[1].StartSeconds);
    }

    [Fact]
    public void ParseEmptyAndBadInput()
    {
        // 无章节 = 空数组；非数组 / 元素不是对象都按无章节降级，不报错。
        Assert.Empty(Chapters.Parse(ParseJson("[]")));
        Assert.Empty(Chapters.Parse(ParseJson("null")));
        Assert.Empty(Chapters.Parse(ParseJson("\"junk\"")));
        Assert.Empty(Chapters.Parse(ParseJson("[1,\"x\",{}]")));
        Assert.Empty(Chapters.Parse(default));
    }

    // MARK: - 刻度绘制清单

    [Fact]
    public void DrawableSkipsZeroStartChapter()
    {
        // 起点为 0 的首章不画刻度（进度条左缘就是起点），后面的章照画。
        var marks = new List<ChapterMark>
        {
            new(0, "OP", 0),
            new(1, "本文", 9),
            new(2, "ED", 27),
        };
        var drawn = Chapters.ForDrawing(marks, 30, 300);
        Assert.Equal([1, 2], drawn.Select(mark => mark.Index));
    }

    [Fact]
    public void DrawableDropsOutOfRangeChapters()
    {
        var marks = new List<ChapterMark>
        {
            new(0, "早", -5),
            new(1, "晚", 999),
        };
        Assert.Empty(Chapters.ForDrawing(marks, 30, 300));
    }

    [Fact]
    public void DrawableThinsDenseChapters()
    {
        // 300 像素宽、30 秒：每 0.1 秒一章 = 每 1 像素一章，远小于 3 像素最小间距，
        // 抽稀后相邻刻度间距必须 >= 3 像素。
        var marks = Enumerable.Range(0, 300)
            .Select(i => new ChapterMark(i, $"c{i}", i / 10.0))
            .ToList();
        var drawn = Chapters.ForDrawing(marks, 30, 300);
        Assert.NotEmpty(drawn);
        Assert.True(drawn.Count < marks.Count);

        double? last = null;
        foreach (var chapter in drawn)
        {
            var x = 300.0 * chapter.StartSeconds / 30;
            if (last is { } previous)
            {
                Assert.True(x - previous >= Chapters.MinTickSpacingPx);
            }

            last = x;
        }
    }

    [Fact]
    public void DrawableEmptyWithoutDurationOrWidth()
    {
        var marks = new List<ChapterMark> { new(1, "x", 9) };
        Assert.Empty(Chapters.ForDrawing(marks, 0, 300));
        Assert.Empty(Chapters.ForDrawing(marks, 30, 0));
        Assert.Empty(Chapters.ForDrawing([], 30, 300));
    }

    // MARK: - 点击命中

    [Fact]
    public void HitIndexFindsNearestTick()
    {
        // 300 像素宽、30 秒：章起点 9s / 27s 落在 90 / 270 像素。
        var marks = new List<ChapterMark>
        {
            new(0, "OP", 0),
            new(1, "本文", 9),
            new(2, "ED", 27),
        };
        Assert.Equal(1, Chapters.HitIndex(marks, 30, 92, 300));
        Assert.Equal(2, Chapters.HitIndex(marks, 30, 268, 300));
        // 起点为 0 的章也算命中目标（点最左边 = 回到开头）。
        Assert.Equal(0, Chapters.HitIndex(marks, 30, 2, 300));
    }

    [Fact]
    public void HitIndexPicksNearestAmongDense()
    {
        // 两条刻度挨着时取更近的那条。
        var marks = new List<ChapterMark>
        {
            new(0, "A", 10),
            new(1, "B", 10.5),
        };
        // 300 像素宽、30 秒：10s=100 像素、10.5s=105 像素；103 像素离 B 更近。
        Assert.Equal(1, Chapters.HitIndex(marks, 30, 103, 300));
        Assert.Equal(0, Chapters.HitIndex(marks, 30, 101, 300));
    }

    [Fact]
    public void HitIndexOutsideRadiusMisses()
    {
        var marks = new List<ChapterMark> { new(1, "本文", 9) };
        // 90 像素处有刻度；半径 6 像素外不命中（按普通点击 seek 处理）。
        Assert.Null(Chapters.HitIndex(marks, 30, 97, 300));
        Assert.Null(Chapters.HitIndex(marks, 30, 83, 300));
        // 半径内命中（边界值算命中）。
        Assert.Equal(1, Chapters.HitIndex(marks, 30, 90 + Chapters.TickHitRadiusPx, 300));
    }

    [Fact]
    public void HitIndexEmptyChaptersMisses()
    {
        // 无章节视频：任何位置都不命中，交互与现状完全一致。
        Assert.Null(Chapters.HitIndex([], 30, 90, 300));
        Assert.Null(Chapters.HitIndex([new ChapterMark(0, "a", 0)], 0, 90, 300));
        Assert.Null(Chapters.HitIndex([new ChapterMark(0, "a", 0)], 30, 90, 0));
    }

    // MARK: - 悬停信息文本

    private static string Sec(double seconds) => ((long)seconds).ToString();

    [Fact]
    public void HoverTextShowsTitleAndChapterRange()
    {
        // 有标题：标题 + 起点–终点，终点是下一章起点。
        var marks = new List<ChapterMark>
        {
            new(0, "OP", 0),
            new(1, "本文", 9),
            new(2, "ED", 27),
        };
        Assert.Equal("本文 · 9–27", Chapters.HoverText(marks[1], marks, 30, Sec));
    }

    [Fact]
    public void HoverTextFallsBackToChapterNumberWithoutTitle()
    {
        // 无标题（缺 / 全空白）退回「第 N 章」，N = 章号 + 1。
        var marks = new List<ChapterMark>
        {
            new(0, "OP", 0),
            new(1, "", 9),
            new(2, "   ", 27),
        };
        Assert.Equal("第 2 章 · 9–27", Chapters.HoverText(marks[1], marks, 30, Sec));
        // 最后一章没下一章：终点取总片长。
        Assert.Equal("第 3 章 · 27–30", Chapters.HoverText(marks[2], marks, 30, Sec));
    }

    [Fact]
    public void HoverTextTrimsTitle()
    {
        var marks = new List<ChapterMark> { new(0, "  OP  ", 0), new(1, " 本文 ", 9) };
        Assert.Equal("OP · 0–9", Chapters.HoverText(marks[0], marks, 30, Sec));
        Assert.Equal("本文 · 9–30", Chapters.HoverText(marks[1], marks, 30, Sec));
    }

    [Fact]
    public void HoverTextUnknownDurationShowsStartOnly()
    {
        // 片长未知（<=0）又是最后一章：只给起点，不编终点。
        var marks = new List<ChapterMark> { new(0, "A", 0), new(1, "B", 12) };
        Assert.Equal("B · 12", Chapters.HoverText(marks[1], marks, 0, Sec));
        // 有下一章时区间仍然成立（终点不依赖片长）。
        Assert.Equal("A · 0–12", Chapters.HoverText(marks[0], marks, 0, Sec));
    }
}