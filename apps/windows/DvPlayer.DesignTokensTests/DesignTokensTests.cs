using System.Globalization;
using System.Text.RegularExpressions;
using System.Xml.Linq;
using Xunit;

namespace DvPlayer.DesignTokensTests;

/// <summary>
/// 设计令牌对账（UI-DESIGN v4 §11）：数值单一来源是共享核心
/// `core/media/src/layout.rs` 的 `Tokens`；Windows 端 `Themes/AppTheme.xaml`
/// 头部的 sys:Double 令牌登记块逐项镜像它。这边改了一个数而核心没改
/// （或反过来），这里直接红。
///
/// 与 macOS 的 DesignTokensTests 不同：Windows 测试工程不引 WPF 外壳、
/// 也不链原生库，核心值直接解析 layout.rs 源码的 `Tokens::default()`
/// 字面量（与 Android 的 DesignTokensTests 同一套路）。
///
/// 外加源码扫尾硬规则（v4 §1 字号阶梯 / §11.6 圆角档位）：
///  - 字号禁裸 12 / 13 / 15；IconFont 字形尺寸豁免（字形不是文本）。
///  - 圆角只有 14 / 12 / 9 / 6 四档 + Capsule 99；细条 / 发丝线的圆头
///    （≤3，半径 = 条宽一半，属 Capsule 族）豁免。
///  - AppTheme.xaml 是令牌定义本身，扫尾规则对它豁免（与 Android
///    DvTheme.kt 同一处理）。DvPlayer.Windows 是 FEL 验证骨架，不属
///    产品 UI，不在扫描范围。
/// </summary>
public class DesignTokensTests
{
    // ---------------------------------------------------------------- 解析

    private static string RepoRoot()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir != null)
        {
            if (File.Exists(Path.Combine(dir.FullName, "core/media/src/layout.rs")))
                return dir.FullName;
            dir = dir.Parent;
        }
        throw new FileNotFoundException("找不到 core/media/src/layout.rs（自 " + AppContext.BaseDirectory + " 向上）");
    }

    private static string AppDir => Path.Combine(RepoRoot(), "apps/windows/DvPlayer");

    /// layout.rs `impl Default for Tokens` 块里的 `字段: 数值` 表。
    private static Dictionary<string, double> CoreTokens()
    {
        var text = File.ReadAllText(Path.Combine(RepoRoot(), "core/media/src/layout.rs"));
        var block = Regex.Match(text, @"impl Default for Tokens \{.*?\}", RegexOptions.Singleline);
        Assert.True(block.Success, "layout.rs 里找不到 impl Default for Tokens");
        var map = new Dictionary<string, double>();
        foreach (Match m in Regex.Matches(block.Value, @"(\w+):\s*([0-9]+(?:\.[0-9]+)?)\s*,"))
            map[m.Groups[1].Value] = double.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture);
        Assert.True(map.Count >= 30, $"layout.rs Tokens 解析结果异常（字段太少）：{map.Count}");
        return map;
    }

    /// AppTheme.xaml 头部的令牌登记块（x:Key 以 Token 开头）。
    /// 字号 / 间距 / 控件尺寸是 sys:Double；圆角四档 + Capsule 登记为
    /// CornerRadius 结构体（WPF 不会把 sys:Double 隐式转成 CornerRadius，
    /// 属性直接引用 sys:Double 会在运行时抛 XamlParseException）。
    private static Dictionary<string, double> AppThemeTokens()
    {
        var xaml = XNamespace.Get("http://schemas.microsoft.com/winfx/2006/xaml");
        var doc = XDocument.Load(Path.Combine(AppDir, "Themes/AppTheme.xaml"));
        var map = new Dictionary<string, double>();
        foreach (var el in doc.Descendants())
        {
            var key = el.Attribute(xaml + "Key")?.Value;
            if (key == null || !key.StartsWith("Token")) continue;
            if (el.Name.LocalName == "Double")
            {
                map[key] = double.Parse(el.Value.Trim(), CultureInfo.InvariantCulture);
            }
            else if (el.Name.LocalName == "CornerRadius")
            {
                var corners = new[] { "TopLeft", "TopRight", "BottomLeft", "BottomRight" }
                    .Select(name => double.Parse(el.Attribute(name)!.Value, CultureInfo.InvariantCulture))
                    .ToArray();
                Assert.True(corners.Distinct().Count() == 1,
                    $"圆角令牌 {key} 四角不同值：{string.Join(",", corners)}");
                map[key] = corners[0];
            }
        }
        Assert.True(map.Count >= 30, $"AppTheme 令牌登记块解析结果异常：{map.Count}");
        return map;
    }

    /// 核心字段 ↔ AppTheme 登记键的完整镜像表（v4 §11 全表）。
    private static readonly (string Field, string Key)[] TokenPairs =
    {
        ("type_page", "TokenTypePage"),
        ("type_display", "TokenTypeDisplay"),
        ("type_display_android", "TokenTypeDisplayAndroid"),
        ("type_section", "TokenTypeSection"),
        ("type_card", "TokenTypeCard"),
        ("type_control", "TokenTypeControl"),
        ("type_caption", "TokenTypeCaption"),
        ("type_micro", "TokenTypeMicro"),
        ("type_numeral", "TokenTypeNumeral"),
        ("type_badge", "TokenTypeBadge"),
        ("type_badge_android", "TokenTypeBadgeAndroid"),
        ("radius_card", "TokenRadiusCard"),
        ("radius_poster", "TokenRadiusPoster"),
        ("radius_control", "TokenRadiusControl"),
        ("radius_badge", "TokenRadiusBadge"),
        ("radius_capsule", "TokenRadiusCapsule"),
        ("space_gutter", "TokenSpaceGutter"),
        ("space_gutter_android", "TokenSpaceGutterAndroid"),
        ("space_card_pad", "TokenSpaceCardPad"),
        ("space_card_pad_android", "TokenSpaceCardPadAndroid"),
        ("space_row_gap", "TokenSpaceRowGap"),
        ("space_row_gap_android", "TokenSpaceRowGapAndroid"),
        ("space_divider_margin", "TokenSpaceDividerMargin"),
        ("ctrl_input_h", "TokenCtrlInputHeight"),
        ("ctrl_switch_track_w", "TokenCtrlSwitchTrackWidth"),
        ("ctrl_switch_track_h", "TokenCtrlSwitchTrackHeight"),
        ("ctrl_switch_knob", "TokenCtrlSwitchKnob"),
        ("ctrl_menu_item_h", "TokenCtrlMenuItemHeight"),
        ("panel_width", "TokenPanelWidth"),
        ("panel_width_ratio", "TokenPanelWidthRatio"),
        ("panel_max_h", "TokenPanelMaxHeight"),
        ("panel_max_h_ratio", "TokenPanelMaxHeightRatio"),
        ("chrome_top_h", "TokenChromeTopHeight"),
    };

    // ---------------------------------------------------------------- 对账

    [Fact]
    public void TokensMatchCoreLayout()
    {
        var core = CoreTokens();
        var theme = AppThemeTokens();
        foreach (var (field, key) in TokenPairs)
        {
            Assert.True(core.ContainsKey(field), $"核心 tokens 缺少字段 {field}");
            Assert.True(theme.ContainsKey(key), $"AppTheme 令牌登记缺少 {key}");
            Assert.Equal(core[field], theme[key], 4);
        }
    }

    [Fact]
    public void TokenRegistrationIsOneToOneWithCore()
    {
        // 双向钉死：核心每个字段都有登记键，登记块里也没有表外的多余项。
        var core = CoreTokens();
        var theme = AppThemeTokens();
        var paired = TokenPairs.Select(p => p.Key).ToHashSet();
        var problems = theme.Keys.Except(paired).OrderBy(k => k)
            .Select(k => $"AppTheme 令牌 {k} 不在对账表里（核心无对应字段或漏登记）")
            .Concat(core.Keys.Except(TokenPairs.Select(p => p.Field)).OrderBy(f => f)
                .Select(f => $"核心字段 {f} 没有对应的 AppTheme 登记键"))
            .ToList();
        Assert.True(problems.Count == 0, string.Join("\n", problems));
        Assert.Equal(paired.Count, theme.Count);
    }

    [Fact]
    public void RadiusTokensAreFourTiersPlusCapsule()
    {
        // §11.6：四档 + Capsule，数值钉死。
        var theme = AppThemeTokens();
        var radii = new[]
        {
            theme["TokenRadiusCard"], theme["TokenRadiusPoster"],
            theme["TokenRadiusControl"], theme["TokenRadiusBadge"],
            theme["TokenRadiusCapsule"],
        }.OrderBy(v => v).ToArray();
        Assert.Equal(new[] { 6.0, 9.0, 12.0, 14.0, 99.0 }, radii);
    }

    [Fact]
    public void ChromeTopHeightIsPinnedAt48()
    {
        // §11.5 裁决：播放顶栏高三端统一 48。
        Assert.Equal(48.0, CoreTokens()["chrome_top_h"], 4);
        Assert.Equal(48.0, AppThemeTokens()["TokenChromeTopHeight"], 4);
    }

    [Fact]
    public void CardPadThicknessMirrorsCardPad()
    {
        // Padding 属性需要 Thickness 类型的资源（sys:Double 不能隐式转）；
        // TokenSpaceCardPadThickness 这个副本必须与 TokenSpaceCardPad 同值，
        // 两者都对应核心 space_card_pad。
        var xaml = XNamespace.Get("http://schemas.microsoft.com/winfx/2006/xaml");
        var doc = XDocument.Load(Path.Combine(AppDir, "Themes/AppTheme.xaml"));
        var thickness = doc.Descendants().FirstOrDefault(
            el => el.Attribute(xaml + "Key")?.Value == "TokenSpaceCardPadThickness");
        Assert.NotNull(thickness);
        var pad = double.Parse(thickness!.Value.Trim(), CultureInfo.InvariantCulture);
        Assert.Equal(AppThemeTokens()["TokenSpaceCardPad"], pad, 4);
        Assert.Equal(CoreTokens()["space_card_pad"], pad, 4);
    }

    // ---------------------------------------------------------------- 扫尾硬规则

    private static readonly HashSet<string> RadiusAllowed = new()
        { "14", "12", "9", "6", "99", "0", "1", "1.5", "2", "3" };

    private static readonly HashSet<double> RadiusAllowedValues = new()
        { 14, 12, 9, 6, 99, 0, 1, 1.5, 2, 3 };

    private static readonly HashSet<string> ForbiddenFontSizes = new() { "12", "13", "15" };

    private List<string> XamlSources()
    {
        var outList = new List<string>();
        foreach (var file in Directory.EnumerateFiles(AppDir, "*.xaml", SearchOption.AllDirectories))
        {
            if (file.Contains(Path.Combine("Themes", "AppTheme.xaml"))) continue; // 令牌定义本身
            outList.Add(file);
        }
        Assert.True(outList.Count > 20, "XAML 源码目录没扫到文件");
        return outList.OrderBy(f => f).ToList();
    }

    private List<string> CsSources()
    {
        var outList = new List<string>();
        foreach (var file in Directory.EnumerateFiles(AppDir, "*.cs", SearchOption.AllDirectories))
        {
            var segments = file.Split(Path.DirectorySeparatorChar);
            if (segments.Contains("bin") || segments.Contains("obj")) continue;
            outList.Add(file);
        }
        Assert.True(outList.Count > 50, "cs 源码目录没扫到文件");
        return outList.OrderBy(f => f).ToList();
    }

    private static string Rel(string path) => Path.GetRelativePath(RepoRoot(), path);

    private static bool RadiusOk(string value)
    {
        // 令牌引用（{StaticResource …}）永远合法，只查裸字面量。
        if (value.StartsWith("{")) return true;
        return value.Split(',').All(part => RadiusAllowed.Contains(part.Trim()));
    }

    [Fact]
    public void NoForbiddenBareFontSizesInXaml()
    {
        // 禁档 12 / 13 / 15（§1，全端）；IconFont 字形尺寸豁免。
        var offenders = new List<string>();
        foreach (var file in XamlSources())
        {
            var doc = XDocument.Load(file);
            foreach (var el in doc.Descendants())
            {
                var size = el.Attribute("FontSize")?.Value;
                if (size == null || !ForbiddenFontSizes.Contains(size)) continue;
                var family = el.Attribute("FontFamily")?.Value ?? "";
                if (family.Contains("IconFont")) continue;
                offenders.Add($"{Rel(file)}: <{el.Name.LocalName}> FontSize={size}");
            }
            foreach (var setter in doc.Descendants().Where(e => e.Name.LocalName == "Setter"))
            {
                if (setter.Attribute("Property")?.Value != "FontSize") continue;
                var size = setter.Attribute("Value")?.Value;
                if (size != null && ForbiddenFontSizes.Contains(size))
                    offenders.Add($"{Rel(file)}: Setter FontSize={size}");
            }
        }
        Assert.True(offenders.Count == 0,
            "裸字号越档（禁 12/13/15，走 TokenType* 令牌）：\n" + string.Join("\n", offenders));
    }

    [Fact]
    public void NoOffTierBareCornerRadiiInXaml()
    {
        // 四档 + Capsule 走 TokenRadius* 令牌；细条圆头（≤3）豁免。
        var offenders = new List<string>();
        foreach (var file in XamlSources())
        {
            var doc = XDocument.Load(file);
            foreach (var el in doc.Descendants())
            {
                var radius = el.Attribute("CornerRadius")?.Value;
                if (radius != null && !RadiusOk(radius))
                    offenders.Add($"{Rel(file)}: <{el.Name.LocalName}> CornerRadius={radius}");
            }
            foreach (var setter in doc.Descendants().Where(e => e.Name.LocalName == "Setter"))
            {
                if (setter.Attribute("Property")?.Value != "CornerRadius") continue;
                var radius = setter.Attribute("Value")?.Value;
                if (radius != null && !RadiusOk(radius))
                    offenders.Add($"{Rel(file)}: Setter CornerRadius={radius}");
            }
        }
        Assert.True(offenders.Count == 0,
            "裸圆角越档（四档+Capsule 走 TokenRadius* 令牌）：\n" + string.Join("\n", offenders));
    }

    [Fact]
    public void NoForbiddenBareFontSizesInCodeBehind()
    {
        // 同一禁档规则查 code-behind；IconFont 字形（勾选 / 状态图标）豁免，
        // 以赋值点 ±5 行内出现 IconFont 引用为判据。
        var bare = new Regex(@"FontSize\s*=\s*(12|13|15)(?![\d.])");
        var offenders = new List<string>();
        foreach (var file in CsSources())
        {
            var lines = File.ReadAllLines(file);
            for (var i = 0; i < lines.Length; i++)
            {
                if (!bare.IsMatch(lines[i])) continue;
                var from = Math.Max(0, i - 5);
                var context = string.Join("\n", lines[from..Math.Min(lines.Length, i + 4)]);
                if (context.Contains("IconFont")) continue;
                offenders.Add($"{Rel(file)}:{i + 1}: {lines[i].Trim()}");
            }
        }
        Assert.True(offenders.Count == 0,
            "code-behind 裸字号越档（禁 12/13/15）：\n" + string.Join("\n", offenders));
    }

    [Fact]
    public void NoOffTierBareCornerRadiiInCodeBehind()
    {
        var bare = new Regex(@"CornerRadius\(\s*([0-9]+(?:\.[0-9]+)?)\s*\)");
        var offenders = new List<string>();
        foreach (var file in CsSources())
        {
            var lines = File.ReadAllLines(file);
            for (var i = 0; i < lines.Length; i++)
            {
                foreach (Match m in bare.Matches(lines[i]))
                {
                    var value = m.Groups[1].Value;
                    if (RadiusAllowedValues.Contains(double.Parse(value, CultureInfo.InvariantCulture)))
                        continue;
                    offenders.Add($"{Rel(file)}:{i + 1}: CornerRadius({value})");
                }
            }
        }
        Assert.True(offenders.Count == 0,
            "code-behind 裸圆角越档（四档+Capsule）：\n" + string.Join("\n", offenders));
    }
}