using System.Text.Json;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using DvPlayer.Services;
using static DvPlayer.Views.CloudCatalog;

namespace DvPlayer.Views;

/// <summary>
/// 网盘账号首页：文件、快捷文件夹与网盘媒体库共享首页「我的媒体」库卡体系。
/// 网盘媒体库不再另画一套卡片，直接进入标准 LibraryTemplate / LibraryCollage
/// 拼贴封面流程；这里只负责把服务端的库和素材投影成同一份 LibraryCardItem。
/// </summary>
public partial class LibrariesPage
{
    private string? _catalogScope;
    private string? _homeScopeId;

    /// <summary>
    /// 顶栏切换来源可能复用同一个 LibrariesPage（来源弹层下钻）。这里统一
    /// 记住当前页面属于哪个来源；目标变了就立即清掉旧来源的 Hero、媒体库、
    /// 分区和继续观看，再按新范围重载，避免 Plex 内容残留到 115 账号首页。
    /// </summary>
    private void EnsureHomeScope(string? sourceId)
    {
        var target = string.IsNullOrEmpty(sourceId) ? MainWindow.ScopeAll : sourceId!;
        if (_homeScopeId == target) return;
        var hadScope = _homeScopeId is not null;
        _homeScopeId = target;
        if (hadScope) ResetHomeForScopeSwitch(target);
    }

    private void ResetHomeForScopeSwitch(string target)
    {
        _loadVersion++;
        _catalogGeneration++;
        _heroPoolVersion++;
        _artworkCancellation?.Cancel();
        _snapshot = null;
        _libraries.Clear();
        _resolvedLibraries.Clear();
        _visibleLibraries.Clear();
        _serverLibraryCards.Clear();
        _cloudLibraryCards.Clear();
        _cloudArtworks.Clear();
        _lastSnapshots.Clear();
        _artworkPages.Clear();
        _sections.Clear();
        _heroPool.Clear();
        _heroStepped = false;
        _heroIndex = 0;
        _heroTimer.Stop();
        _shownHeroId = null;
        _shownHeroPath = null;
        HideHeroExtras();
        HeroTitle.Text = "正在读取…";
        HeroMeta.Text = "";
        HeroOverview.Text = "";
        HeroChips.ItemsSource = null;
        HeroChips.Visibility = Visibility.Collapsed;
        HeroDots.ItemsSource = null;
        HeroDots.Visibility = Visibility.Collapsed;
        HeroPrev.Visibility = Visibility.Collapsed;
        HeroNext.Visibility = Visibility.Collapsed;
        HeroBackdropChanged?.Invoke(null);
        CatalogHome.Children.Clear();
        CatalogWall.Children.Clear();
        RefreshResolvedLibraries();
        RebuildHomeLibraryCards();
        ApplySections(_sections);
        ApplyRecords(Array.Empty<PlayRecordDto>(), target, sourceOk: target != MainWindow.ScopeAll);
        StatusText.Text = "正在读取…";
        _loaded = false;
        _loadedSignature = "";
        _reloadPending = false;
        Trace("home scope reset " + target);
        if (_loading)
            _reloadPending = true;
        else
            _overviewTask = LoadOverviewAsync();
    }

    private static IEnumerable<SourceConfig> CloudSources() =>
        AppServices.Instance.Settings.Sources.Where(s => s.Kind is "p115" or "quark");

    /// <summary>侧栏 / 来源选择器直达某个网盘账号的账号首页。</summary>
    internal void OpenCatalogSourceHome(string? sourceId) => OpenSourceHome(sourceId);

    /// <summary>来源选择器直达某个库的海报墙（不经过账号首页）。</summary>
    internal void OpenCatalogLibraryById(long id) => OpenCatalogLibrary(id);

    /// <summary>有库进账号首页；空账号直接进文件浏览（R01）。</summary>
    private async Task RouteSourceHomeAsync(SourceConfig source)
    {
        try
        {
            var data = await Call(new { op = "home" });
            if (ScopedLibraries(data).Any())
            {
                SelectMediaTab();
                await RefreshCatalogHomeAsync();
                return;
            }
        }
        catch (Exception)
        {
            // 首页读不到时仍给文件浏览，入口不能被卡死。
        }
        OpenCloudBrowser(CloudCatalog.Root(source));
    }

    /// <summary>直达某个网盘账号的根目录（文件管理）。</summary>
    internal void OpenCatalogFiles(string? sourceId)
    {
        var source = CloudSources().FirstOrDefault(s => s.Id == sourceId) ?? CloudSources().FirstOrDefault();
        if (source is null) return;
        _catalogScope = source.Id;
        OpenCloudBrowser(CloudCatalog.Root(source));
    }

    /// <summary>直达已固定的快捷目录。</summary>
    internal void OpenCatalogShortcut(JsonElement node)
    {
        if (node.ValueKind != JsonValueKind.Object) return;
        OpenCloudBrowser(node);
    }

    private IEnumerable<JsonElement> ScopedLibraries(JsonElement data) =>
        data.Rows("libraries").Where(lib =>
            _catalogScope is null || lib.Rows("roots").Any(n => n.Text("source") == _catalogScope));

    private IEnumerable<JsonElement> ScopedShortcuts(JsonElement data) =>
        data.Rows("shortcuts").Where(s =>
            _catalogScope is null || s.GetProperty("node").Text("source") == _catalogScope);

    private string? SourceNameOf(string? id) =>
        id is null ? null : AppServices.Instance.Settings.Sources.FirstOrDefault(s => s.Id == id)?.Name;

    private void ClearCloudLibraryCards()
    {
        if (_cloudLibraryCards.Count == 0 && _cloudArtworks.Count == 0) return;
        _cloudLibraryCards.Clear();
        _cloudArtworks.Clear();
        RebuildHomeLibraryCards();
    }

    private static List<(string? Kind, string? Poster, string? Backdrop)> ParseCloudWorks(JsonElement lib)
    {
        var works = new List<(string? Kind, string? Poster, string? Backdrop)>();
        if (lib.TryGetProperty("artworks", out var artworks) && artworks.ValueKind == JsonValueKind.Array)
        {
            foreach (var work in artworks.EnumerateArray())
            {
                if (work.ValueKind != JsonValueKind.Object) continue;
                var poster = work.TryGetProperty("poster", out var p) && p.ValueKind == JsonValueKind.String
                    ? p.GetString() : null;
                var backdrop = work.TryGetProperty("backdrop", out var b) && b.ValueKind == JsonValueKind.String
                    ? b.GetString() : null;
                var kind = work.TryGetProperty("kind", out var k) && k.ValueKind == JsonValueKind.String
                    ? k.GetString() : null;
                if (!string.IsNullOrWhiteSpace(poster) || !string.IsNullOrWhiteSpace(backdrop))
                    works.Add((kind, poster, backdrop));
            }
        }
        if (works.Count == 0 &&
            lib.TryGetProperty("posters", out var posters) && posters.ValueKind == JsonValueKind.Array)
        {
            foreach (var poster in posters.EnumerateArray())
            {
                if (poster.ValueKind == JsonValueKind.String && !string.IsNullOrWhiteSpace(poster.GetString()))
                    works.Add((null, poster.GetString(), null));
            }
        }
        return works;
    }

    /// <summary>
    /// 把网盘媒体库投影成标准 LibraryCardItem：和「我的媒体」的服务器库共用
    /// 同一个 300×150 卡面、拼贴样式设置、来源副标题与点击行为。
    /// </summary>
    private void BuildCloudLibraryCards(JsonElement[] libraries)
    {
        _cloudLibraryCards.Clear();
        _cloudArtworks.Clear();
        if (libraries.Length == 0) return;

        var duplicatedTitles = _catalogScope is null
            ? _resolvedLibraries.Where(r => !r.Hidden).Select(r => r.Title)
                .Concat(libraries.Select(lib => lib.Text("name")))
                .GroupBy(title => title, StringComparer.Ordinal)
                .Where(group => group.Count() > 1)
                .Select(group => group.Key)
                .ToHashSet(StringComparer.Ordinal)
            : new HashSet<string>(StringComparer.Ordinal);

        foreach (var lib in libraries)
        {
            var libraryId = lib.Id();
            if (libraryId <= 0) continue;
            var key = "catalog:" + libraryId;
            var title = lib.Text("name");
            var roots = lib.Rows("roots").ToArray();
            var sourceId = _catalogScope is not null
                ? roots.Select(r => r.Text("source")).FirstOrDefault(s => s == _catalogScope)
                : roots.Select(r => r.Text("source")).FirstOrDefault(s => !string.IsNullOrEmpty(s));
            sourceId ??= _catalogScope ?? CloudSources().FirstOrDefault()?.Id;

            var works = ParseCloudWorks(lib);
            _cloudArtworks[key] = works;
            var card = new LibraryCardItem
            {
                Id = key,
                SourceId = sourceId,
                Title = title,
                SourceLabel = duplicatedTitles.Contains(title) && sourceId is not null
                    ? SourceNameOf(sourceId) ?? ""
                    : "",
                Initial = Palette.InitialOf(title),
                PosterPath = null,
            };
            card.UseGradient(key + title);
            card.ShuffleVisibility = Visibility.Collapsed;
            foreach (var poster in works.Select(work => work.Poster)
                         .Where(p => !string.IsNullOrWhiteSpace(p))
                         .Take(3))
            {
                var art = new LibraryArt { Path = poster, Initial = Palette.InitialOf(title) };
                art.UseGradient(key + ":art:" + poster);
                card.Arts.Add(art);
            }
            _cloudLibraryCards.Add(card);
        }
    }

    internal void RenderCatalogHome(JsonElement data, JsonElement[] libraries)
    {
        CatalogHome.Children.Clear();
        CatalogWall.Children.Clear();

        BuildCloudLibraryCards(libraries);
        RebuildHomeLibraryCards();
        _ = ApplyLibraryArtworkAsync(_artworkPages);
        var arts = _cloudLibraryCards.SelectMany(card => card.Arts)
            .Where(art => !string.IsNullOrWhiteSpace(art.Path))
            .ToArray();
        if (arts.Length > 0)
            _ = Task.WhenAll(arts.Select(art => art.ApplyPosterAsync(art.Path)));

        var files = CloudSources().Where(s => _catalogScope is null || s.Id == _catalogScope).ToArray();
        if (files.Length > 0)
        {
            var filesHeading = Label("我的文件", 16, "TextBrush", true);
            filesHeading.Margin = new Thickness(0, 14, 0, 10);
            CatalogHome.Children.Add(filesHeading);
            var filesRow = new WrapPanel();
            foreach (var source in files)
            {
                filesRow.Children.Add(FilesTile(source));
            }
            CatalogHome.Children.Add(filesRow);
        }

        var shortcuts = ScopedShortcuts(data).ToArray();
        if (shortcuts.Length == 0) return;

        var header = new Grid { Margin = new Thickness(0, 14, 0, 10) };
        header.Children.Add(Label("快捷文件夹", 16, "TextBrush", true));
        var manage = ActionButton("管理", async () =>
        {
            ManageShortcuts(shortcuts);
            await RefreshCatalogHomeAsync();
        });
        manage.Padding = new Thickness(10, 4, 10, 4);
        manage.FontSize = 12.5;
        manage.HorizontalAlignment = HorizontalAlignment.Right;
        AutomationProperties.SetName(manage, "管理快捷文件夹");
        header.Children.Add(manage);
        CatalogHome.Children.Add(header);

        var rowShortcuts = new WrapPanel();
        foreach (var s in shortcuts.Where(s => !s.GetProperty("hidden").GetBoolean()))
        {
            var node = s.GetProperty("node");
            var source = SourceNameOf(node.Text("source"));
            var button = FileTile("folder", s.Text("name"), () =>
            {
                OpenCloudBrowser(node);
                return Task.CompletedTask;
            }, source);
            button.Width = 300;
            button.Margin = new Thickness(0, 0, 16, 4);
            button.ToolTip = node.Text("name");
            rowShortcuts.Children.Add(button);
        }
        CatalogHome.Children.Add(rowShortcuts);
    }

    /// <summary>2:1 功能入口卡：与标准库卡同宽高、圆角与下方文字层级。</summary>
    private FrameworkElement FilesTile(SourceConfig source)
    {
        var face = new Grid
        {
            Width = 300, Height = 150,
            Background = Palette.GradientFor("files:" + source.Id),
            Cursor = Cursors.Hand,
            Tag = source.Id,
        };
        var icon = GlyphPath("folder", 68, "OnImageTextBrush");
        icon.Opacity = .22;
        icon.HorizontalAlignment = HorizontalAlignment.Right;
        icon.VerticalAlignment = VerticalAlignment.Center;
        icon.Margin = new Thickness(0, 0, 26, 0);
        face.Children.Add(icon);
        var coverTitle = Label("我的文件", 14.5, "TextBrush", true);
        coverTitle.Foreground = Brushes.White;
        coverTitle.VerticalAlignment = VerticalAlignment.Bottom;
        coverTitle.HorizontalAlignment = HorizontalAlignment.Left;
        coverTitle.Margin = new Thickness(12, 0, 12, 10);
        face.Children.Add(coverTitle);
        ClipRounded(face, 12);
        AutomationProperties.SetName(face, "我的文件");
        face.MouseLeftButtonUp += async (_, _) =>
        {
            try
            {
                _catalogScope = source.Id;
                OpenCloudBrowser(CloudCatalog.Root(source));
            }
            catch (Exception ex)
            {
                ShowError(face, ex);
            }
            await Task.CompletedTask;
        };

        var panel = new StackPanel { Width = 300, Margin = new Thickness(0, 0, 16, 4), ToolTip = "我的文件 · 浏览目录、管理文件" };
        panel.Children.Add(face);
        // 与生成拼贴封面一致：标题已经烙在封面里，下面保留占位行高度。
        var title = Label("我的文件", 12.5, "TextBrush");
        title.Margin = new Thickness(2, 7, 0, 1);
        title.Visibility = Visibility.Hidden;
        panel.Children.Add(title);
        var showSource = CloudSources().Count() > 1 || _catalogScope is null;
        var subtitle = Label(showSource ? source.Name : "", 10.5, "FaintBrush");
        subtitle.Margin = new Thickness(2, 1, 0, 0);
        subtitle.MinHeight = 14;
        subtitle.TextTrimming = TextTrimming.CharacterEllipsis;
        panel.Children.Add(subtitle);
        return panel;
    }
}
