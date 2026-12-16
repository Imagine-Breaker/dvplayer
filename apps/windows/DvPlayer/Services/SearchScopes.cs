using System;
using System.Collections.Generic;
using System.Linq;

namespace DvPlayer.Services;

/// <summary>全局搜索 / 浏览范围的取值：全部、单个源、单个库、自定义聚合。</summary>
public static class SearchScopeKinds
{
    public const string All = "all";
    public const string Source = "source";
    public const string Library = "library";
    public const string Aggregate = "aggregate";
}

/// <summary>
/// 当前选中的搜索范围：跟着设置落盘，重启后接着上次的范围。
/// 库范围同时记源与库引用（服务端完整 id 或 catalog:&lt;n&gt;），
/// 不同源的同名库不会互相覆盖。
/// </summary>
public sealed class SearchScopeSelection
{
    public string Kind { get; set; } = SearchScopeKinds.All;

    public string? SourceId { get; set; }

    /// <summary>库引用：服务端完整库 id，或网盘的 catalog:&lt;编号&gt;。</summary>
    public string? LibraryId { get; set; }

    public string? AggregateId { get; set; }

    /// <summary>显示名；库被删后仍能拿它提示「范围失效」。</summary>
    public string? Title { get; set; }
}

/// <summary>聚合范围的一个成员：整个源（不带库）或某个库。</summary>
public sealed class SearchScopeMember
{
    public string SourceId { get; set; } = "";

    /// <summary>空 = 整个源；否则是库引用。</summary>
    public string? LibraryId { get; set; }

    public string Title { get; set; } = "";
}

/// <summary>
/// 自定义聚合范围：只引用本机已存在的源 / 库，不复制任何数据，
/// 也不能嵌套聚合（避免环）。
/// </summary>
public sealed class SearchAggregate
{
    public string Id { get; set; } = "";

    public string Name { get; set; } = "";

    public List<SearchScopeMember> Members { get; set; } = new();
}

/// <summary>
/// 一次查询真正传给核心的范围。sources 与 libraries 是并集语义，
/// 两者都空才表示「全部」——空聚合绝不能落到这个分支。
/// </summary>
public sealed record SearchScopePlan(string[] Sources, string[] Libraries, string Title, bool CrossSource, bool Empty);

public static class SearchScopes
{
    public static SearchAggregate? Find(AppSettings settings, string? id) =>
        id is { Length: > 0 } found
            ? settings.SearchAggregates?.FirstOrDefault(aggregate => aggregate.Id == found)
            : null;

    /// <summary>聚合 id 只在本机唯一，不和已删的撞号。</summary>
    public static string NewAggregateId(List<SearchAggregate> list)
    {
        for (var i = 1; ; i++)
        {
            var id = "agg" + i;
            if (list.All(aggregate => aggregate.Id != id))
            {
                return id;
            }
        }
    }

    public static void Move(AppSettings settings, string id, int delta)
    {
        var list = settings.SearchAggregates ??= new List<SearchAggregate>();
        var index = list.FindIndex(aggregate => aggregate.Id == id);
        var target = index + delta;
        if (index < 0 || target < 0 || target >= list.Count)
        {
            return;
        }

        var item = list[index];
        list.RemoveAt(index);
        list.Insert(target, item);
    }

    /// <summary>
    /// 把设置里的范围翻成 Discover 参数。失效的范围（源 / 库 / 聚合被删）
    /// 退到全部；但「关闭跨源」时最多只查当前源，聚合与全部都不再跨源（R29）。
    /// </summary>
    public static SearchScopePlan Resolve(AppSettings settings)
    {
        var scope = settings.SearchScope ??= new SearchScopeSelection();
        var configured = settings.Sources.Select(source => source.Id).ToHashSet(StringComparer.Ordinal);

        switch (scope.Kind)
        {
            case SearchScopeKinds.Source when scope.SourceId is { Length: > 0 } sourceId &&
                                              configured.Contains(sourceId):
                return new SearchScopePlan(new[] { sourceId }, Array.Empty<string>(),
                    SourceName(settings, sourceId), false, false);

            case SearchScopeKinds.Library when scope.LibraryId is { Length: > 0 } libraryId &&
                                               scope.SourceId is { Length: > 0 } owner &&
                                               configured.Contains(owner):
                return new SearchScopePlan(Array.Empty<string>(), new[] { libraryId },
                    string.IsNullOrWhiteSpace(scope.Title) ? libraryId : scope.Title!, false, false);

            case SearchScopeKinds.Aggregate when !settings.DisableCrossSource &&
                                                 Find(settings, scope.AggregateId) is { } aggregate:
                var sources = aggregate.Members
                    .Where(member => member.LibraryId is not { Length: > 0 } && configured.Contains(member.SourceId))
                    .Select(member => member.SourceId)
                    .Distinct(StringComparer.Ordinal)
                    .ToArray();
                var libraries = aggregate.Members
                    .Where(member => member.LibraryId is { Length: > 0 } && configured.Contains(member.SourceId))
                    .Select(member => member.LibraryId!)
                    .Distinct(StringComparer.Ordinal)
                    .ToArray();
                if (sources.Length + libraries.Length == 0)
                {
                    return new SearchScopePlan(Array.Empty<string>(), Array.Empty<string>(),
                        aggregate.Name, false, true);
                }

                return new SearchScopePlan(sources, libraries, aggregate.Name, true, false);
        }

        if (settings.DisableCrossSource)
        {
            var single = FallbackSource(settings, configured);
            return single is null
                ? new SearchScopePlan(Array.Empty<string>(), Array.Empty<string>(), "全部媒体库", false, true)
                : new SearchScopePlan(new[] { single }, Array.Empty<string>(),
                    SourceName(settings, single), false, false);
        }

        return new SearchScopePlan(Array.Empty<string>(), Array.Empty<string>(), "所有媒体库", true, false);
    }

    /// <summary>关闭跨源时退到哪个源：上次选的 → 第一个配置过的。</summary>
    public static string? FallbackSource(AppSettings settings, HashSet<string>? configured = null)
    {
        configured ??= settings.Sources.Select(source => source.Id).ToHashSet(StringComparer.Ordinal);
        if (settings.LastSourceId is { Length: > 0 } last && configured.Contains(last))
        {
            return last;
        }

        return settings.Sources.FirstOrDefault()?.Id;
    }

    public static string SourceName(AppSettings settings, string? id) =>
        settings.Sources.FirstOrDefault(source => source.Id == id)?.Name is { Length: > 0 } name
            ? name
            : "媒体源";

    /// <summary>加载配置时收拾一遍：聚合成员去空去重，范围类型归一。</summary>
    public static void Normalize(AppSettings settings)
    {
        settings.SearchAggregates = (settings.SearchAggregates ?? new List<SearchAggregate>())
            .Where(aggregate => aggregate is not null && aggregate.Id is { Length: > 0 })
            .Select(aggregate =>
            {
                aggregate.Name = string.IsNullOrWhiteSpace(aggregate.Name)
                    ? "未命名聚合"
                    : aggregate.Name.Trim();
                aggregate.Members = (aggregate.Members ?? new List<SearchScopeMember>())
                    .Where(member => member is not null && member.SourceId is { Length: > 0 })
                    .GroupBy(member => (member.SourceId, member.LibraryId))
                    .Select(group => group.First())
                    .ToList();
                return aggregate;
            })
            .ToList();

        settings.SearchScope ??= new SearchScopeSelection();
        if (settings.SearchScope.Kind is not (SearchScopeKinds.All or SearchScopeKinds.Source
            or SearchScopeKinds.Library or SearchScopeKinds.Aggregate))
        {
            settings.SearchScope.Kind = SearchScopeKinds.All;
        }
    }
}
