using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace DvPlayer.Services;

/// <summary>自动挑选播放版本的方式。</summary>
public enum VersionMode
{
    /// <summary>按进度 / 上次选择自动决定,回落到当前源。</summary>
    Auto,

    /// <summary>优先用户指定的实际来源 / 账号。</summary>
    PreferSource,

    /// <summary>有多个候选时先问,不替用户起播。</summary>
    Ask,
}

/// <summary>为什么选中这一版:只用于日志和提示,不参与播放。</summary>
public enum VersionReason
{
    Explicit,
    Resume,
    Remembered,
    Current,
    Preferred,
    Automatic,
}

/// <summary>解析结果;<see cref="Ask"/> 为 true 时调用方先让用户选,不自动起播。</summary>
public sealed record VersionPick(ItemSourceDto Row, VersionReason Reason, bool Ask);

/// <summary>
/// 多版本选择偏好:%LOCALAPPDATA%\dvplayer\version-prefs.json。
///
/// 只记「用户明确选过的那一版」、按来源偏好的模式,以及有多个候选时是否先问;
/// 不动 AppSettings。进度只认具体资源自己的 <see cref="ItemSourceDto.Progress"/>,
/// 不按百分比把别的剪辑 / 版本的秒数搬过来。
/// </summary>
public static class VersionPrefs
{
    private sealed class Entry
    {
        public string ItemId { get; set; } = "";
        public string SourceId { get; set; } = "";
        public string? Label { get; set; }
        public long At { get; set; }
    }

    private sealed class Store
    {
        public string Mode { get; set; } = "auto";
        public string? PreferredSourceId { get; set; }
        public Dictionary<string, Entry> Remembered { get; set; } = new();
    }

    /// <summary>记住的作用域条目上限:只留最近选过的,别把文件越写越大。</summary>
    private const int KeepEntries = 80;

    private static readonly object Gate = new();
    private static Store? _store;

    private static readonly JsonSerializerOptions Json = new()
    {
        WriteIndented = true,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
    };

    private static string FilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "dvplayer", "version-prefs.json");

    public static VersionMode Mode
    {
        get => Load().Mode switch
        {
            "source" => VersionMode.PreferSource,
            "ask" => VersionMode.Ask,
            _ => VersionMode.Auto,
        };
        set
        {
            Load().Mode = value switch
            {
                VersionMode.PreferSource => "source",
                VersionMode.Ask => "ask",
                _ => "auto",
            };
            Persist();
        }
    }

    public static string? PreferredSourceId
    {
        get => Load().PreferredSourceId;
        set
        {
            Load().PreferredSourceId = string.IsNullOrWhiteSpace(value) ? null : value.Trim();
            Persist();
        }
    }

    /// <summary>同一作品的版本作用域:剧集按季 + 集分开记,电影按作品记。</summary>
    public static string Scope(string? kind, string? tmdbId, string? imdbId, string? title,
        int? year, int? season = null, int? episode = null)
    {
        var key = !string.IsNullOrWhiteSpace(tmdbId)
            ? "tmdb:" + tmdbId.Trim()
            : !string.IsNullOrWhiteSpace(imdbId)
                ? "imdb:" + imdbId.Trim()
                : "title:" + (title ?? "").Trim().ToLowerInvariant() + ":" + (year ?? 0);

        return (kind ?? "").ToLowerInvariant() is "series" or "season" or "episode" or "tv"
            ? $"episode:{key}:{season ?? 0}:{episode ?? 0}"
            : $"movie:{key}";
    }

    /// <summary>用户明确选了某一版:记住,下次同一作品 / 同一集默认用它。</summary>
    public static void Remember(string scope, ItemSourceDto row)
    {
        if (string.IsNullOrWhiteSpace(scope) || string.IsNullOrWhiteSpace(row.ItemId))
        {
            return;
        }

        var store = Load();
        store.Remembered[scope] = new Entry
        {
            ItemId = row.ItemId,
            SourceId = row.SourceId,
            Label = row.Label,
            At = DateTimeOffset.UtcNow.ToUnixTimeSeconds(),
        };

        if (store.Remembered.Count > KeepEntries)
        {
            foreach (var stale in store.Remembered
                         .OrderByDescending(pair => pair.Value.At)
                         .Skip(KeepEntries)
                         .ToList())
            {
                store.Remembered.Remove(stale.Key);
            }
        }

        Persist();
    }

    /// <summary>记住的那一版:优先按条目 id;条目重建后按来源 + 标签认。</summary>
    public static ItemSourceDto? Recall(string scope, IReadOnlyList<ItemSourceDto> rows)
    {
        if (string.IsNullOrWhiteSpace(scope))
        {
            return null;
        }

        if (!Load().Remembered.TryGetValue(scope, out var entry))
        {
            return null;
        }

        return rows.FirstOrDefault(row => row.ItemId == entry.ItemId)
               ?? rows.FirstOrDefault(row =>
                   row.SourceId == entry.SourceId &&
                   !string.IsNullOrWhiteSpace(entry.Label) &&
                   string.Equals(row.Label, entry.Label, StringComparison.Ordinal));
    }

    /// <summary>是否网盘条目(id 的源前缀对应 p115 / quark)。网盘不预取直链。</summary>
    public static bool IsCloudItem(string? qualifiedId)
    {
        if (string.IsNullOrWhiteSpace(qualifiedId))
        {
            return false;
        }

        var sourceId = qualifiedId.Split(':', 2)[0];
        return AppServices.Instance.Settings.Sources.Any(source =>
            source.Id == sourceId && source.Kind is "p115" or "quark");
    }

    /// <summary>
    /// 默认播放版本,优先级:明确选择 &gt; 原记录那一份资源 &gt; 记住的版本 &gt;
    /// 有进度的精确资源 &gt; 当前条目 &gt; 偏好的实际来源 &gt; 第一个可用。
    /// </summary>
    public static VersionPick Resolve(IReadOnlyList<ItemSourceDto> rows, string scope,
        string? currentItemId, string? resumeItemId, ItemSourceDto? explicitPick = null)
    {
        if (rows.Count == 0)
        {
            throw new ArgumentException("rows empty", nameof(rows));
        }

        var available = rows.Where(row => row.Available).ToList();
        if (available.Count == 0)
        {
            return new VersionPick(rows[0], VersionReason.Automatic, false);
        }

        ItemSourceDto? Find(string? id) => string.IsNullOrWhiteSpace(id)
            ? null
            : available.FirstOrDefault(row => row.ItemId == id);

        ItemSourceDto? row = explicitPick is { Available: true } chosen ? chosen : null;
        var reason = VersionReason.Explicit;

        if (row is null && Find(resumeItemId) is { } resumed)
        {
            row = resumed;
            reason = VersionReason.Resume;
        }

        if (row is null && Recall(scope, available) is { } remembered)
        {
            row = remembered;
            reason = VersionReason.Remembered;
        }

        if (row is null && Find(currentItemId) is { } current)
        {
            row = current;
            reason = VersionReason.Current;
        }

        if (row is null && Mode == VersionMode.PreferSource &&
            !string.IsNullOrWhiteSpace(PreferredSourceId) &&
            available.FirstOrDefault(item => item.SourceId == PreferredSourceId) is { } preferred)
        {
            row = preferred;
            reason = VersionReason.Preferred;
        }

        if (row is null)
        {
            row = available[0];
            reason = VersionReason.Automatic;
        }

        var ask = Mode == VersionMode.Ask && explicitPick is null &&
                  reason != VersionReason.Resume && available.Count > 1;
        return new VersionPick(row, reason, ask);
    }

    private static Store Load()
    {
        lock (Gate)
        {
            if (_store is not null)
            {
                return _store;
            }

            try
            {
                if (File.Exists(FilePath))
                {
                    _store = JsonSerializer.Deserialize<Store>(File.ReadAllText(FilePath), Json)
                             ?? new Store();
                    _store.Remembered ??= new Dictionary<string, Entry>();
                    return _store;
                }
            }
            catch (Exception ex)
            {
                Trace.Write("version prefs load failed: " + ex.Message);
            }

            _store = new Store();
            return _store;
        }
    }

    private static void Persist()
    {
        lock (Gate)
        {
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
                var temp = FilePath + ".tmp";
                // 先写临时文件再换名:写到一半崩掉不会留下坏 JSON。
                File.WriteAllText(temp, JsonSerializer.Serialize(_store ?? new Store(), Json));
                File.Move(temp, FilePath, overwrite: true);
            }
            catch (Exception ex)
            {
                Trace.Write("version prefs save failed: " + ex.Message);
            }
        }
    }
}
