using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using DvPlayer.Services;
using static DvPlayer.Views.CloudCatalog;

namespace DvPlayer.Views;

internal static class ScrapePreferencesDialog
{
    internal static bool AutoNew => !AppServices.Instance.Settings.ScrapePreferences.TryGetValue("autoNew", out var value) || value.ValueKind == JsonValueKind.True;

    internal static void Global(FrameworkElement owner) => Edit(owner, null, default);

    internal static void GlobalForShot(FrameworkElement owner, string path) => Edit(owner, null, default, path);

    internal static async Task ShowLibraryForShotAsync(FrameworkElement owner, long id, string path)
    {
        var data = await Call(new { op = "preferences", id });
        if (owner.IsLoaded) Edit(owner, id, data, path);
    }

    internal static async Task EditLibrary(FrameworkElement owner, long id)
    {
        var data = await Call(new { op = "preferences", id });
        if (owner.IsLoaded) Edit(owner, id, data);
    }

    private static void Edit(FrameworkElement owner, long? id, JsonElement data, string? shotPath = null)
    {
        var settings = AppServices.Instance.Settings;
        var panel = new StackPanel();
        var dialog = Dialog(owner, id == null ? "自动刮削与图片偏好" : "媒体库刮削设置", panel, 660);
        var prefs = id == null ? JsonSerializer.SerializeToElement(settings.ScrapePreferences) : data.GetProperty("prefs");
        var fields = new StackPanel();
        var values = new Dictionary<string, Func<object>>();
        CheckBox Toggle(Panel target, string label, bool enabled)
        {
            var check = Check(label, enabled);
            check.Margin = new Thickness(0, 5, 0, 5);
            target.Children.Add(check);
            return check;
        }
        void Flag(string key, string label)
        {
            var check = Toggle(fields, label, !prefs.TryGetProperty(key, out var v) || v.ValueKind == JsonValueKind.True);
            values[key] = () => check.IsChecked == true;
        }
        void Select(string key, string label, string initial, params (string Key, string Label)[] options)
        {
            var row = new Grid { Margin = new Thickness(0, 5, 0, 5) };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(160) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.Children.Add(Label(label, 13));
            var current = prefs.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? initial : initial;
            var combo = new ComboBox
            {
                ItemsSource = options.Select(o => o.Label).ToArray(),
                SelectedIndex = Math.Max(0, Array.FindIndex(options, o => o.Key == current)),
                Height = 34, MinWidth = 210, MaxWidth = 320, HorizontalAlignment = HorizontalAlignment.Left,
            };
            combo.SetResourceReference(FrameworkElement.StyleProperty, "Select");
            Grid.SetColumn(combo, 1);
            row.Children.Add(combo);
            fields.Children.Add(row);
            values[key] = () => options[combo.SelectedIndex].Key;
        }

        CheckBox? online = null, inherit = null;
        if (id != null)
        {
            var scope = new StackPanel { Margin = new Thickness(0, 0, 0, 4) };
            online = Toggle(scope, "允许这个库自动联网刮削", data.GetProperty("online").GetBoolean());
            online.IsEnabled = !data.GetProperty("home").GetBoolean();
            inherit = Toggle(scope, "使用全局偏好", data.GetProperty("inherit").GetBoolean());
            panel.Children.Add(scope);
            fields.Visibility = inherit.IsChecked == true ? Visibility.Collapsed : Visibility.Visible;
            inherit.Checked += (_, _) => fields.Visibility = Visibility.Collapsed;
            inherit.Unchecked += (_, _) => fields.Visibility = Visibility.Visible;
        }

        fields.Children.Add(SectionText("自动刮削"));
        if (id == null) Flag("autoNew", "新建电影、剧集或混合库时默认勾选联网刮削");
        Flag("autoAdded", "扫描后自动补充新增资源的资料");
        Select("read", "保存资料的范围", "low", ("low", "只记身份，打开时再取详情"), ("full", "扫描时取详情、海报和剧照"));
        Flag("nfo", "优先读取网盘同目录的 NFO");
        Flag("localPoster", "优先使用同目录的海报");
        Flag("skipLocked", "批量刮削时跳过已锁定的匹配");

        fields.Children.Add(SectionText("标题与语言"));
        Select("language", "标题和简介", "zh-CN", ("zh-CN", "简体中文"), ("zh-TW", "繁体中文"), ("en-US", "英语"), ("ja-JP", "日语"), ("ko-KR", "韩语"));
        (string, string)[] languages = [("zh", "中文"), ("en", "英语"), ("ja", "日语"), ("ko", "韩语"), ("original", "作品原语言"), ("any", "不限语言")];
        Select("posterLanguage", "首选海报", "zh", languages);
        Select("fallback", "备用海报", "en", languages);
        Select("last", "均无匹配时", "original", ("original", "优先作品原语言"), ("any", "不限语言"));

        fields.Children.Add(SectionText("图片质量"));
        (string, string)[] sizes = [("w342", "省流 · 342 px"), ("w500", "标准 · 500 px"), ("w780", "高清 · 780 px"), ("original", "原图")];
        Select("movieSize", "电影海报", "w780", sizes);
        Select("tvSize", "剧集海报", "w780", sizes);
        Select("backdropSize", "背景图", "w1280", ("w780", "780 px"), ("w1280", "1280 px"), ("original", "原图"));
        Select("stillSize", "分集缩略图", "w300", ("w185", "185 px"), ("w300", "300 px"), ("original", "原图"));
        var note = Faint("图片宽度取决于原图。偏好在下次刮削时生效。", 12);
        note.Margin = new Thickness(0, 10, 0, 0);
        note.TextWrapping = TextWrapping.Wrap;
        note.TextTrimming = TextTrimming.None;
        fields.Children.Add(note);
        panel.Children.Add(fields);

        var actions = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 18, 0, 0) };
        var cancel = ActionButton("取消", () => { dialog.Close(); return Task.CompletedTask; });
        cancel.Padding = new Thickness(14, 7, 14, 7);
        cancel.Margin = new Thickness(0, 0, 8, 0);
        actions.Children.Add(cancel);
        var save = ActionButton("保存", async () =>
        {
            var saved = values.ToDictionary(p => p.Key, p => JsonSerializer.SerializeToElement(p.Value()));
            if (id == null)
            {
                settings.ScrapePreferences = saved;
                settings.Save();
            }
            else
            {
                await Call(new { op = "savePreferences", id, online = online!.IsChecked == true, inherit = inherit!.IsChecked == true, prefs = saved });
            }
            dialog.DialogResult = true;
        }, true);
        save.Padding = new Thickness(18, 7, 18, 7);
        actions.Children.Add(save);
        panel.Children.Add(actions);
        if (shotPath != null)
        {
            dialog.Loaded += async (_, _) =>
            {
                await Task.Delay(600);
                if (dialog.Content is FrameworkElement content) UiCapture.Save(content, shotPath);
                dialog.Close();
            };
        }
        dialog.ShowDialog();
    }
}
