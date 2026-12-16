using System.Text.Json;
using DvPlayer.Services;

namespace DvPlayer.Views;

/// <summary>范围条 / 源胶囊共用的库条目：服务端库或网盘媒体库（catalog:编号）。</summary>
internal sealed record ScopeLibrary(string SourceId, string SourceName, string LibraryId, string Title, bool Cloud);

/// <summary>网盘固定快捷文件夹：直接对应 catalog 节点的快照。</summary>
internal sealed record ScopeShortcut(string SourceId, string SourceName, string Title, JsonElement Node);

/// <summary>
/// 库清单的唯一来源：服务端库问核心（Emby / 飞牛），网盘库问 catalog home。
/// 两个来源都可能没连上，失败时返回空清单，界面提示「还没有媒体库」即可。
/// </summary>
internal static class ScopeCatalog
{
    /// <summary>全部可用的库：服务端在前，网盘在后。</summary>
    internal static async Task<List<ScopeLibrary>> LibrariesAsync()
    {
        var libraries = await ServerLibrariesAsync().ConfigureAwait(true);
        var (cloud, _) = await CloudEntriesAsync().ConfigureAwait(true);
        libraries.AddRange(cloud);
        return libraries;
    }

    /// <summary>服务端的库（核心列出的库，网盘类不算在这里）。</summary>
    internal static async Task<List<ScopeLibrary>> ServerLibrariesAsync()
    {
        var libraries = new List<ScopeLibrary>();
        var core = AppServices.Instance.Core;
        if (core is null)
        {
            return libraries;
        }

        try
        {
            var result = await Task.Run(() => core.Libraries()).ConfigureAwait(true);
            if (!result.Ok || result.Data is null)
            {
                return libraries;
            }

            foreach (var library in result.Data)
            {
                if (library.Category == "cloud")
                {
                    continue;
                }

                libraries.Add(new ScopeLibrary(
                    library.SourceId, SourceName(library.SourceId), library.Id, library.Title, false));
            }
        }
        catch (Exception ex)
        {
            Trace.Write("scope server libraries: " + ex.Message);
        }

        return libraries;
    }

    /// <summary>网盘媒体库与快捷文件夹；sourceId 为 null 时返回全部网盘源。</summary>
    internal static async Task<(List<ScopeLibrary> Libraries, List<ScopeShortcut> Shortcuts)>
        CloudEntriesAsync(string? sourceId = null)
    {
        var libraries = new List<ScopeLibrary>();
        var shortcuts = new List<ScopeShortcut>();
        var settings = AppServices.Instance.Settings;
        if (!settings.Sources.Any(source => source.Kind is "p115" or "quark"))
        {
            return (libraries, shortcuts);
        }

        JsonElement home;
        try
        {
            home = await CloudCatalog.Call(new { op = "home" }).ConfigureAwait(true);
        }
        catch (Exception ex)
        {
            Trace.Write("scope catalog home: " + ex.Message);
            return (libraries, shortcuts);
        }

        foreach (var library in Rows(home, "libraries"))
        {
            var title = library.Text("name");
            var reference = "catalog:" + library.Id();
            foreach (var root in Rows(library, "roots"))
            {
                var owner = root.Text("source");
                if (sourceId is not null && owner != sourceId)
                {
                    continue;
                }

                if (libraries.Any(item => item.LibraryId == reference && item.SourceId == owner))
                {
                    continue;
                }

                libraries.Add(new ScopeLibrary(owner, SourceName(owner), reference, title, true));
            }
        }

        foreach (var shortcut in Rows(home, "shortcuts"))
        {
            if (shortcut.ValueKind != JsonValueKind.Object ||
                !shortcut.TryGetProperty("node", out var node) ||
                node.ValueKind != JsonValueKind.Object)
            {
                continue;
            }

            var owner = node.Text("source");
            if (sourceId is not null && owner != sourceId)
            {
                continue;
            }

            shortcuts.Add(new ScopeShortcut(owner, SourceName(owner), node.Text("name"), node.Clone()));
        }

        return (libraries, shortcuts);
    }

    /// <summary>缺字段就当空清单：catalog 版本不同不该让整页打不开。</summary>
    private static IEnumerable<JsonElement> Rows(JsonElement element, string key)
    {
        if (!element.TryGetProperty(key, out var rows) || rows.ValueKind != JsonValueKind.Array)
        {
            return Array.Empty<JsonElement>();
        }

        return rows.EnumerateArray();
    }

    private static string SourceName(string sourceId) =>
        AppServices.Instance.Settings.Sources.FirstOrDefault(source => source.Id == sourceId)?.Name
        ?? "媒体源";
}
