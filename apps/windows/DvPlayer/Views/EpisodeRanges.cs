using System;
using System.Collections.Generic;
using System.Linq;

namespace DvPlayer.Views;

/// <summary>
/// 快捷选集区间计算。按季分别分段，每段 <see cref="DefaultSize"/> 集；
/// 绝不把多季的集数合在一起算，也不给不足一段的季显示区间。
///
/// 纯函数，方便脱离界面构造用例验证。
/// </summary>
internal static class EpisodeRanges
{
    public const int DefaultSize = 100;

    /// <param name="episodes">(季号, 本季集号) 序列，可乱序、可重复。</param>
    /// <param name="size">每段几集。</param>
    public static IReadOnlyList<EpisodeRange> Build(
        IEnumerable<(int Season, int Episode)> episodes, int size = DefaultSize)
    {
        if (size <= 0)
        {
            return Array.Empty<EpisodeRange>();
        }

        var ranges = new List<EpisodeRange>();

        foreach (var group in episodes
                     .Where(e => e.Season > 0 && e.Episode > 0)
                     .GroupBy(e => e.Season)
                     .OrderBy(g => g.Key))
        {
            var numbers = group
                .Select(e => e.Episode)
                .Distinct()
                .OrderBy(n => n)
                .ToList();

            if (numbers.Count == 0)
            {
                continue;
            }

            // 整季装得下一段就没有跳转价值（正好 100 集也不显示）。
            var max = numbers[^1];
            if (max <= size)
            {
                continue;
            }

            for (var from = 1; from <= max; from += size)
            {
                var to = Math.Min(from + size - 1, max);
                if (numbers.Any(n => n >= from && n <= to))
                {
                    ranges.Add(new EpisodeRange(group.Key, from, to));
                }
            }
        }

        return ranges;
    }
}

/// <summary>一段快捷选集：「第 2 季 101-200 集」。</summary>
internal readonly record struct EpisodeRange(int Season, int From, int To)
{
    public string Title => Season > 0 ? $"S{Season} {From}-{To}" : $"{From}-{To}";
}
