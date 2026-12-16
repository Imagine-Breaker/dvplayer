using System.Text.Json;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using DvPlayer.Services;
using static DvPlayer.Views.CloudCatalog;

namespace DvPlayer.Views;

internal static class CloudMatchDialog
{
    private static readonly SemaphoreSlim Downloads = new(3);

    internal static Task<bool> Show(FrameworkElement owner, long id, JsonElement row, bool postersOnly,
        string? shotPath = null, bool shotSearch = false, string? shotQuery = null)
    {
        var asset = row.GetProperty("asset").GetInt64();
        var revision = row.GetProperty("revision").GetInt64();
        var multiple = row.GetProperty("count").GetInt64() > 1;
        var width = Math.Min(760, SystemParameters.WorkArea.Width * .92);
        var height = Math.Min(780, SystemParameters.WorkArea.Height * .92);
        var root = new Grid();
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var dialog = DialogWindow(owner, postersOnly ? "更换海报" : "匹配影片", root, width, fill: true);
        dialog.Height = height;
        dialog.MinHeight = 460;
        int generation = 0;
        bool busy = false;
        long? chosen = null;
        string? imagePath = null;
        TextBlock status = null!;
        Button retry = null!, search = null!, confirm = null!;
        StackPanel results = new();
        StackPanel flags = new();
        CheckBox? whole = null, lockMatch = null, artwork = null;

        // ── 原始文件：可选中复制，不占一整块卡片 ──────────────────────
        var fileBlock = new StackPanel { Margin = new Thickness(0, 0, 0, 16) };
        fileBlock.Children.Add(Muted("原始文件", 12.5));
        var fileRow = new Grid { Margin = new Thickness(0, 4, 0, 0) };
        fileRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        fileRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var filename = row.GetProperty("node").Text("name");
        var fileText = new TextBox
        {
            Text = filename, IsReadOnly = true, BorderThickness = new Thickness(0),
            Background = Brushes.Transparent, TextWrapping = TextWrapping.Wrap,
            IsTabStop = false, Padding = new Thickness(0), FontSize = 12.5,
            MaxHeight = 46, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
        };
        fileText.SetResourceReference(Control.ForegroundProperty, "MutedBrush");
        fileText.ToolTip = filename;
        fileRow.Children.Add(fileText);
        var copy = IconButton(CopyGlyph, "复制文件名", () =>
        {
            try { Clipboard.SetText(filename); }
            catch (Exception ex) { ShowError(owner, ex); }
            return Task.CompletedTask;
        });
        copy.Width = 30;
        copy.Height = 30;
        copy.Margin = new Thickness(10, 0, 0, 0);
        Grid.SetColumn(copy, 1);
        fileRow.Children.Add(copy);
        fileBlock.Children.Add(fileRow);
        Grid.SetRow(fileBlock, 0);
        root.Children.Add(fileBlock);

        // ── 搜索区：一行输入 + 搜索 + 搜索选项 ───────────────────────
        var searchRow = new Grid();
        searchRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        searchRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        searchRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var searchBox = new CatalogSearch(postersOnly ? "TMDB ID" : "搜索片名或关键词", postersOnly ? 170 : double.NaN);
        searchBox.Root.Margin = new Thickness(0, 0, 8, 0);
        searchRow.Children.Add(searchBox.Root);
        var type = new ComboBox { ItemsSource = new[] { "电影", "剧集" }, SelectedIndex = row.Text("kind") == "tv" ? 1 : 0, Padding = new Thickness(8) };
        type.SetResourceReference(FrameworkElement.StyleProperty, "Select");
        TextBox code;
        TextBox year;
        TextBox name;
        StackPanel options = new() { Visibility = Visibility.Collapsed, Margin = new Thickness(0, 10, 0, 0) };
        string Kind() => type.SelectedIndex == 1 ? "tv" : "movie";
        if (postersOnly)
        {
            code = searchBox.Input;
            code.MaxLength = 12;
            name = new TextBox();
            year = new TextBox();
        }
        else
        {
            name = searchBox.Input;
            name.MaxLength = 256;
            var fields = new StackPanel { Orientation = Orientation.Horizontal };
            TextBox Input(string value, double fieldWidth, int maxLength = 256)
            {
                var box = new TextBox { Text = value, MaxLength = maxLength, Width = fieldWidth };
                box.SetResourceReference(FrameworkElement.StyleProperty, "Input");
                return box;
            }
            FrameworkElement Field(string caption, TextBox box)
            {
                var column = new StackPanel { Margin = new Thickness(0, 0, 10, 0) };
                var label = Muted(caption, 12);
                label.Margin = new Thickness(0, 0, 0, 5);
                column.Children.Add(label);
                column.Children.Add(box);
                return column;
            }
            year = Input(row.GetProperty("year").ToString(), 82, 4);
            code = Input(row.GetProperty("matchedId").ToString(), 140, 12);
            code.MaxLength = 12;
            fields.Children.Add(Field("年份", year));
            fields.Children.Add(Field("TMDB ID", code));
            var typeColumn = new StackPanel { Margin = new Thickness(0, 0, 10, 0) };
            var typeLabel = Muted("类型", 12);
            typeLabel.Margin = new Thickness(0, 0, 0, 5);
            typeColumn.Children.Add(typeLabel);
            typeColumn.Children.Add(type);
            fields.Children.Add(typeColumn);
            options.Children.Add(fields);
            var optionHint = Faint("填写 TMDB ID 会优先按作品 ID 查询。", 12);
            optionHint.Margin = new Thickness(0, 8, 0, 0);
            options.Children.Add(optionHint);
        }
        if (postersOnly) code.Text = row.GetProperty("matchedId").ToString();
        else name.Text = row.Text("title");
        search = ActionButton(postersOnly ? "查询海报" : "搜索", Search);
        search.Padding = new Thickness(14, 7, 14, 7);
        search.Margin = new Thickness(0, 0, 6, 0);
        Grid.SetColumn(search, 1);
        searchRow.Children.Add(search);
        if (!postersOnly)
        {
            var toggleContent = new StackPanel { Orientation = Orientation.Horizontal };
            var filterIcon = Symbol(FilterGlyph, 13);
            filterIcon.SetResourceReference(TextBlock.ForegroundProperty, "MutedBrush");
            toggleContent.Children.Add(filterIcon);
            var toggleText = Label("搜索选项", 12.5, "MutedBrush");
            toggleText.Margin = new Thickness(6, 0, 4, 0);
            toggleContent.Children.Add(toggleText);
            var chevron = Symbol(ChevronDownGlyph, 8);
            chevron.SetResourceReference(TextBlock.ForegroundProperty, "MutedBrush");
            toggleContent.Children.Add(chevron);
            var optionsToggle = DriveButton(toggleContent, () =>
            {
                var show = options.Visibility != Visibility.Visible;
                options.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
                chevron.Text = show ? "\uE70E" : ChevronDownGlyph;
                return Task.CompletedTask;
            });
            optionsToggle.Padding = new Thickness(10, 7, 10, 7);
            optionsToggle.ToolTip = "年份、类型和 TMDB ID";
            AutomationProperties.SetName(optionsToggle, "搜索选项");
            Grid.SetColumn(optionsToggle, 2);
            searchRow.Children.Add(optionsToggle);
        }
        Grid.SetRow(searchRow, 1);
        root.Children.Add(searchRow);
        Grid.SetRow(options, 2);
        root.Children.Add(options);

        // ── 状态与结果区 ────────────────────────────────────────────
        var statusRow = new Grid { Margin = new Thickness(0, 14, 0, 6) };
        statusRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        statusRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        status = Muted("输入片名搜索，或直接在搜索选项中填写 TMDB ID。", 12.5);
        status.TextWrapping = TextWrapping.Wrap;
        status.TextTrimming = TextTrimming.None;
        statusRow.Children.Add(status);
        retry = ActionButton("重新搜索", Search);
        retry.Padding = new Thickness(11, 4, 11, 4);
        retry.FontSize = 12.5;
        retry.Margin = new Thickness(10, 0, 0, 0);
        retry.Visibility = Visibility.Collapsed;
        Grid.SetColumn(retry, 1);
        statusRow.Children.Add(retry);
        Grid.SetRow(statusRow, 3);
        root.Children.Add(statusRow);

        results.VerticalAlignment = VerticalAlignment.Top;
        var resultsScroll = new ScrollViewer
        {
            Content = results, VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Margin = new Thickness(0, 0, 0, 8), Padding = new Thickness(0, 0, 4, 0),
        };
        Grid.SetRow(resultsScroll, 4);
        root.Children.Add(resultsScroll);
        results.Children.Add(EmptyState("搜索并选择匹配的作品", "输入片名、年份或 TMDB ID 后搜索。"));

        // ── 匹配选项与操作 ──────────────────────────────────────────
        flags.Margin = new Thickness(0, 8, 0, 0);
        if (multiple)
        {
            whole = Check(type.SelectedIndex == 1 ? "应用到整部剧" : "应用到所有版本", true);
            whole.Margin = new Thickness(0, 0, 0, 8);
            flags.Children.Add(whole);
        }
        if (!postersOnly)
        {
            lockMatch = Check("锁定匹配结果", true);
            lockMatch.Margin = new Thickness(0, 0, 0, 8);
            artwork = Check("同时更新海报和背景图", true);
            flags.Children.Add(lockMatch);
            flags.Children.Add(artwork);
        }
        Grid.SetRow(flags, 5);
        root.Children.Add(flags);

        var actions = new Grid { Margin = new Thickness(0, 14, 0, 0) };
        actions.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        actions.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        actions.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        if (postersOnly && row.GetProperty("posterLocked").GetBoolean())
        {
            var unlock = ActionButton("解除海报锁定", () => Apply(true));
            unlock.Padding = new Thickness(11, 6, 11, 6);
            unlock.HorizontalAlignment = HorizontalAlignment.Left;
            actions.Children.Add(unlock);
        }
        var cancel = ActionButton("取消", () => { dialog.Close(); return Task.CompletedTask; });
        cancel.Padding = new Thickness(16, 7, 16, 7);
        cancel.Margin = new Thickness(0, 0, 8, 0);
        Grid.SetColumn(cancel, 1);
        actions.Children.Add(cancel);
        confirm = ActionButton(postersOnly ? "使用并锁定海报" : "确认匹配", () => Apply(false), true);
        confirm.Padding = new Thickness(20, 7, 20, 7);
        confirm.IsEnabled = false;
        Grid.SetColumn(confirm, 2);
        actions.Children.Add(confirm);
        Grid.SetRow(actions, 6);
        root.Children.Add(actions);

        void SetStatus(string text, string brush = "MutedBrush")
        {
            status.Text = text;
            status.SetResourceReference(TextBlock.ForegroundProperty, brush);
        }

        void Reset()
        {
            generation++;
            results.Children.Clear();
            chosen = null;
            imagePath = null;
            confirm.IsEnabled = false;
            retry.Visibility = Visibility.Collapsed;
            SetStatus(postersOnly ? "输入 TMDB ID 后查询海报。" : "输入片名搜索，或直接在搜索选项中填写 TMDB ID。");
        }

        name.TextChanged += (_, _) => { if (!postersOnly) { code.Clear(); Reset(); } };
        year.TextChanged += (_, _) => { code.Clear(); Reset(); };
        code.TextChanged += (_, _) => Reset();
        type.SelectionChanged += (_, _) => { if (!postersOnly) { code.Clear(); Reset(); } };

        async Task Apply(bool unlock)
        {
            if (!unlock && chosen == null) return;
            root.IsEnabled = false;
            try
            {
                object request = postersOnly
                    ? new { op = "applyPoster", id, asset, revision, kind = Kind(), tmdb = chosen, path = unlock ? null : imagePath, wholeGroup = multiple && whole?.IsChecked == true }
                    : new { op = "applyMatch", id, asset, revision, kind = Kind(), tmdb = chosen, artwork = artwork?.IsChecked == true, lockMatch = lockMatch?.IsChecked == true, wholeGroup = multiple && whole?.IsChecked == true };
                await Call(request);
                if (dialog.IsVisible) dialog.DialogResult = true;
            }
            catch (Exception ex) { SetStatus(ex.Message, "DangerBrush"); }
            finally { root.IsEnabled = true; }
        }

        async Task Preview(Image image, FrameworkElement fallback, Grid host, string path, int token)
        {
            await Downloads.WaitAsync();
            try
            {
                if (token != generation) return;
                var value = await Call(new { op = "preview", id, asset, path });
                if (token != generation) return;
                var file = value.Text("path");
                var bitmap = await Task.Run(() =>
                {
                    var b = new BitmapImage();
                    b.BeginInit();
                    b.DecodePixelWidth = 160;
                    b.CacheOption = BitmapCacheOption.OnLoad;
                    b.UriSource = new Uri(file, UriKind.Absolute);
                    b.EndInit();
                    b.Freeze();
                    return b;
                });
                if (token != generation) return;
                image.Source = bitmap;
                image.Visibility = Visibility.Visible;
                fallback.Visibility = Visibility.Collapsed;
            }
            catch (Exception ex)
            {
                if (token != generation) return;
                host.Children.Clear();
                var error = Placeholder("movie", null, true, 24);
                error.ToolTip = ex.Message;
                host.Children.Add(error);
            }
            finally { Downloads.Release(); }
        }

        void RenderRows(JsonElement[] rows, int token)
        {
            results.Children.Clear();
            if (rows.Length == 0)
            {
                results.Children.Add(EmptyState("没有找到匹配结果", "试试调整片名、年份，或在搜索选项中填写 TMDB ID。"));
                return;
            }
            var group = "candidate-" + Guid.NewGuid().ToString("N");
            int shown = 0;
            Button? next = null;
            void More()
            {
                if (next != null) results.Children.Remove(next);
                foreach (var hit in rows.Skip(shown).Take(12))
                {
                    shown++;
                    var path = hit.Text(postersOnly ? "path" : "posterPath");
                    var rowGrid = new DockPanel();
                    var thumb = new Border
                    {
                        Width = 64, Height = 96, CornerRadius = new CornerRadius(6),
                        Margin = new Thickness(0, 0, 14, 0), VerticalAlignment = VerticalAlignment.Top,
                    };
                    thumb.SetResourceReference(Border.BackgroundProperty, "SurfaceBrush");
                    ClipRounded(thumb, 6);
                    var thumbGrid = new Grid();
                    var fallback = Placeholder(postersOnly ? "movie" : Kind(), null, false, 22, dim: true);
                    var image = new Image { Stretch = Stretch.UniformToFill, Visibility = Visibility.Collapsed };
                    thumbGrid.Children.Add(fallback);
                    thumbGrid.Children.Add(image);
                    thumb.Child = thumbGrid;
                    rowGrid.Children.Add(thumb);
                    if (path.Length != 0) _ = Preview(image, fallback, thumbGrid, path, token);

                    var summary = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
                    if (postersOnly)
                    {
                        var language = hit.Text("language") switch
                        {
                            "zh" => "中文", "en" => "英语", "ja" => "日语",
                            "" => "无语言标记", var lang => lang,
                        };
                        summary.Children.Add(Label(language, 15.5, "TextBrush", true));
                        var dimensions = $"{(hit.GetProperty("width"))} × {(hit.GetProperty("height"))} px";
                        summary.Children.Add(Muted(dimensions, 12.5));
                    }
                    else
                    {
                        summary.Children.Add(Label(hit.Text("title"), 15.5, "TextBrush", true));
                        var original = hit.Text("originalTitle");
                        if (!string.IsNullOrWhiteSpace(original))
                        {
                            var originalText = Muted(original, 12.5);
                            originalText.Margin = new Thickness(0, 3, 0, 0);
                            summary.Children.Add(originalText);
                        }
                        var meta = new List<string>();
                        if (hit.GetProperty("year").ValueKind == JsonValueKind.Number) meta.Add(hit.GetProperty("year").ToString());
                        var rating = hit.GetProperty("rating");
                        if (rating.ValueKind == JsonValueKind.Number) meta.Add($"{rating.GetDouble():F1} 分");
                        meta.Add($"TMDB {hit.Id()}");
                        var metaText = Muted(string.Join(" · ", meta), 12.5);
                        metaText.Margin = new Thickness(0, 4, 0, 0);
                        summary.Children.Add(metaText);
                        var overview = hit.Text("overview");
                        if (!string.IsNullOrWhiteSpace(overview))
                        {
                            var description = Muted(overview, 12.5);
                            description.TextWrapping = TextWrapping.Wrap;
                            description.TextTrimming = TextTrimming.CharacterEllipsis;
                            description.MaxHeight = 42;
                            description.Margin = new Thickness(0, 6, 0, 0);
                            description.ToolTip = new TextBlock { Text = overview, MaxWidth = 420, TextWrapping = TextWrapping.Wrap };
                            summary.Children.Add(description);
                        }
                    }
                    rowGrid.Children.Add(summary);
                    var option = new RadioButton
                    {
                        Content = rowGrid, GroupName = group, Margin = new Thickness(0, 0, 0, 8),
                    };
                    option.SetResourceReference(FrameworkElement.StyleProperty, "CandidateItem");
                    var display = postersOnly ? $"海报 {hit.Text("language")}" : $"{hit.Text("title")} ({hit.GetProperty("year")})";
                    AutomationProperties.SetName(option, display);
                    option.Checked += (_, _) =>
                    {
                        chosen = postersOnly ? (long?)null : hit.Id();
                        if (postersOnly && long.TryParse(code.Text.Trim(), out var idValue)) chosen = idValue;
                        imagePath = path;
                        confirm.IsEnabled = true;
                    };
                    results.Children.Add(option);
                }
                if (shown < rows.Length)
                {
                    next = ActionButton("显示更多", () => { More(); return Task.CompletedTask; });
                    next.HorizontalAlignment = HorizontalAlignment.Left;
                    next.Padding = new Thickness(12, 5, 12, 5);
                    next.FontSize = 12.5;
                    next.Margin = new Thickness(0, 2, 0, 8);
                    results.Children.Add(next);
                }
            }
            More();
        }

        async Task Search()
        {
            if (busy) return;
            var token = ++generation;
            long? tmdb = null;
            if (code.Text.Trim().Length > 0)
            {
                if (!long.TryParse(code.Text, out var parsed) || parsed <= 0)
                {
                    SetStatus("TMDB ID 必须是正整数", "DangerBrush");
                    return;
                }
                tmdb = parsed;
            }
            if (postersOnly && tmdb == null)
            {
                SetStatus("请先匹配作品，或填写 TMDB ID", "DangerBrush");
                return;
            }
            busy = true;
            search.IsEnabled = false;
            retry.Visibility = Visibility.Collapsed;
            SetStatus("正在搜索 TMDB…");
            try
            {
                var response = await Call(new
                {
                    op = postersOnly ? "posters" : "searchTmdb", id, asset, kind = Kind(), tmdb,
                    title = name.Text.Trim(),
                    year = string.IsNullOrWhiteSpace(year.Text) ? null : year.Text.Trim(),
                });
                if (token != generation) return;
                var rows = response.Rows("items").ToArray();
                chosen = null;
                imagePath = null;
                confirm.IsEnabled = false;
                SetStatus($"匹配结果 · {rows.Length} 项");
                RenderRows(rows, token);
            }
            catch (Exception ex)
            {
                if (token != generation) return;
                SetStatus(ex.Message, "DangerBrush");
                retry.Visibility = Visibility.Visible;
                if (results.Children.Count == 0 || results.Children[0] is not RadioButton)
                {
                    results.Children.Clear();
                    var error = EmptyState("查询失败", ex.Message, "\uE783", true);
                    error.ToolTip = ex.Message;
                    results.Children.Add(error);
                }
            }
            finally
            {
                busy = false;
                search.IsEnabled = true;
            }
        }

        if (shotQuery != null)
        {
            if (postersOnly) code.Text = shotQuery;
            else searchBox.Input.Text = shotQuery;
        }
        if (postersOnly && code.Text.Length > 0)
            dialog.Loaded += async (_, _) => await Search();
        else if (shotPath == null)
            dialog.Loaded += (_, _) => searchBox.Input.Focus();
        if (shotPath != null)
        {
            dialog.Loaded += async (_, _) =>
            {
                await Task.Delay(500);
                if (shotSearch)
                {
                    await Search();
                    await Task.Delay(3000);
                }
                else if (postersOnly)
                {
                    await Task.Delay(3500);
                }
                if (dialog.Content is FrameworkElement content) UiCapture.Save(content, shotPath);
                dialog.Close();
            };
        }
        return Task.FromResult(dialog.ShowDialog() == true);
    }

    private static FrameworkElement EmptyState(string title, string hint, string glyph = SearchGlyph, bool error = false)
    {
        var panel = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 26, 0, 26), MaxWidth = 420 };
        var icon = Symbol(glyph, 26);
        icon.SetResourceReference(TextBlock.ForegroundProperty, error ? "DangerBrush" : "FaintBrush");
        icon.HorizontalAlignment = HorizontalAlignment.Center;
        panel.Children.Add(icon);
        var heading = Label(title, 14.5, "TextBrush", true);
        heading.HorizontalAlignment = HorizontalAlignment.Center;
        heading.TextAlignment = TextAlignment.Center;
        heading.TextWrapping = TextWrapping.Wrap;
        heading.TextTrimming = TextTrimming.None;
        heading.Margin = new Thickness(0, 12, 0, 0);
        panel.Children.Add(heading);
        var body = Muted(hint, 12.5);
        body.HorizontalAlignment = HorizontalAlignment.Center;
        body.TextAlignment = TextAlignment.Center;
        body.TextWrapping = TextWrapping.Wrap;
        body.TextTrimming = TextTrimming.None;
        body.Margin = new Thickness(0, 6, 0, 0);
        panel.Children.Add(body);
        return panel;
    }
}
