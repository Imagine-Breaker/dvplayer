using System.Globalization;
using System.IO;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Xml.Linq;
using DvPlayer.Services;

namespace DvPlayer.Player;

/// <summary>一条弹幕（弹弹play 的 &lt;d p="…"&gt;）。</summary>
public sealed record DanmakuComment(double Time, int Mode, int Size, int Color, string Text);

/// <summary>已排进 ASS 的一条弹幕，自检用它验证同一条轨道上没有重叠。</summary>
public sealed record DanmakuLayoutEvent(
    double Start, double End, int Lane, double TextWidth, bool Fixed, double Velocity);

/// <summary>一次排版的结果：轨道数、显示 / 丢弃条数，以及每条弹幕的落点。</summary>
public sealed record DanmakuLayoutStats(
    int Lanes, int Shown, int Dropped, IReadOnlyList<DanmakuLayoutEvent> Events);

public sealed class DanmakuException : Exception
{
    public DanmakuException(string message) : base(message)
    {
    }
}

/// <summary>
/// 弹弹play 客户端（v2，AppId + 签名鉴权）。
///
/// 只做两件事：按「剧名 + 集号」找 episodeId，再取这一集的弹幕（JSON / XML 都认）。
/// 弹幕最终写成 ASS，交给 mpv 当第二字幕显示（见 <see cref="DanmakuAss"/>）。
/// </summary>
public sealed class DanmakuService
{
    public static DanmakuService Shared { get; } = new();

    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(20) };

    private static string BaseUrl =>
        Environment.GetEnvironmentVariable("DVPLAYER_DANDANPLAY_BASE")
        ?? "https://api.dandanplay.net";

    /// <summary>签名 = Base64(SHA256(AppId + Timestamp + Path + AppSecret))。</summary>
    private static Dictionary<string, string> Headers(string path, string appId, string appSecret)
    {
        var timestamp = DateTimeOffset.UtcNow.ToUnixTimeSeconds().ToString(CultureInfo.InvariantCulture);
        var raw = appId + timestamp + path + appSecret;
        var signature = Convert.ToBase64String(SHA256.HashData(Encoding.UTF8.GetBytes(raw)));
        return new Dictionary<string, string>
        {
            ["X-AppId"] = appId,
            ["X-Timestamp"] = timestamp,
            ["X-Signature"] = signature,
            ["Accept"] = "application/json",
            ["User-Agent"] = "DVPlayer/1.0",
        };
    }

    private async Task<string> GetAsync(string url, string path, string appId, string appSecret,
        CancellationToken token)
    {
        using var request = new HttpRequestMessage(HttpMethod.Get, url);
        foreach (var (key, value) in Headers(path, appId, appSecret))
        {
            request.Headers.TryAddWithoutValidation(key, value);
        }

        using var response = await _http.SendAsync(request, token).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode)
        {
            // 服务器把原因放在 X-Error-Message（Invalid AppId / Invalid Signature …），
            // 凭据是内置的，出问题时这一行比光看状态码有用得多。
            var detail = response.Headers.TryGetValues("X-Error-Message", out var values)
                ? string.Join(" ", values)
                : "";
            throw new DanmakuException(detail.Length == 0
                ? $"弹弹play 返回 HTTP {(int)response.StatusCode}"
                : $"弹弹play 返回 HTTP {(int)response.StatusCode}（{detail}）");
        }

        return await response.Content.ReadAsStringAsync(token).ConfigureAwait(false);
    }

    /// <summary>找这一集的 episodeId（先按集号匹配标题，再按顺序兜底）。</summary>
    public async Task<int> EpisodeIdAsync(string anime, int episode, string appId, string appSecret,
        CancellationToken token)
    {
        using var doc = await SearchAsync(anime, episode, appId, appSecret, token).ConfigureAwait(false);
        if (!doc.RootElement.TryGetProperty("animes", out var animes) ||
            animes.ValueKind != JsonValueKind.Array)
        {
            throw new DanmakuException("弹弹play 没匹配到这一集");
        }

        foreach (var animeItem in animes.EnumerateArray())
        {
            if (!animeItem.TryGetProperty("episodes", out var episodes) ||
                episodes.ValueKind != JsonValueKind.Array)
            {
                continue;
            }

            var list = episodes.EnumerateArray().ToList();
            if (list.Count == 0)
            {
                continue;
            }

            // 优先标题里带「第 N 话 / 集」的。
            foreach (var item in list)
            {
                var title = item.TryGetProperty("episodeTitle", out var t) ? t.GetString() : null;
                if (title is not null &&
                    MatchesEpisode(title, episode) &&
                    item.TryGetProperty("episodeId", out var id))
                {
                    return id.GetInt32();
                }
            }

            if (episode - 1 >= 0 && episode - 1 < list.Count &&
                list[episode - 1].TryGetProperty("episodeId", out var byIndex))
            {
                return byIndex.GetInt32();
            }

            if (list[0].TryGetProperty("episodeId", out var first))
            {
                return first.GetInt32();
            }
        }

        throw new DanmakuException("弹弹play 没匹配到这一集");
    }

    /// <summary>
    /// 电影（剧场版）没有集号：按片名搜一次，只认 <c>type == "movie"</c> 且片名对得上的条目。
    ///
    /// 结果里常有同名 TV 动画（搜「进击的巨人」会带出「进击的巨人 剧场版」），
    /// 挂错弹幕比没有更糟，所以片名不是完全对得上就放弃。
    /// </summary>
    public async Task<int> MovieEpisodeIdAsync(string title, string appId, string appSecret,
        CancellationToken token)
    {
        using var doc = await SearchAsync(title, 1, appId, appSecret, token).ConfigureAwait(false);
        if (!doc.RootElement.TryGetProperty("animes", out var animes) ||
            animes.ValueKind != JsonValueKind.Array)
        {
            throw new DanmakuException("弹弹play 库里没有这部片");
        }

        var wanted = Normalize(title);
        foreach (var animeItem in animes.EnumerateArray())
        {
            if (!animeItem.TryGetProperty("type", out var type) || type.GetString() != "movie")
            {
                continue;
            }

            var name = animeItem.TryGetProperty("animeTitle", out var titleElement)
                ? titleElement.GetString()
                : null;
            if (name is null || Normalize(name) != wanted)
            {
                continue;
            }

            if (animeItem.TryGetProperty("episodes", out var episodes) &&
                episodes.ValueKind == JsonValueKind.Array &&
                episodes.GetArrayLength() > 0 &&
                episodes[0].TryGetProperty("episodeId", out var id))
            {
                return id.GetInt32();
            }
        }

        throw new DanmakuException("弹弹play 库里没有这部片");
    }

    /// <summary>片名比对：去掉空白和标点再比，全半角 / 空格差异不影响。</summary>
    private static string Normalize(string title) =>
        new(title.Where(char.IsLetterOrDigit).Select(char.ToLowerInvariant).ToArray());

    private async Task<JsonDocument> SearchAsync(string anime, int episode, string appId,
        string appSecret, CancellationToken token)
    {
        var path = "/api/v2/search/episodes";
        var url = BaseUrl + path
                  + "?anime=" + Uri.EscapeDataString(anime)
                  + "&episode=" + episode.ToString(CultureInfo.InvariantCulture);
        var body = await GetAsync(url, path, appId, appSecret, token).ConfigureAwait(false);
        return JsonDocument.Parse(body);
    }

    /// <summary>
    /// 标题里是不是这一集。「第1」不能命中「第10」：数字后面还是数字就不算。
    /// 也兼容「第 1 集」这种中间带空格的写法。
    /// </summary>
    private static bool MatchesEpisode(string title, int episode)
    {
        var number = episode.ToString(CultureInfo.InvariantCulture);
        foreach (var prefix in new[] { "第", "第 " })
        {
            var needle = prefix + number;
            var index = 0;

            while ((index = title.IndexOf(needle, index, StringComparison.Ordinal)) >= 0)
            {
                var after = index + needle.Length;
                if (after >= title.Length || !char.IsDigit(title[after]))
                {
                    return true;
                }

                index = after;
            }
        }

        return false;
    }

    /// <summary>取一集的弹幕并解析。</summary>
    public async Task<List<DanmakuComment>> CommentsAsync(int episodeId, string appId,
        string appSecret, CancellationToken token)
    {
        var path = $"/api/v2/comment/{episodeId}";
        var url = BaseUrl + path + "?withRelated=true&chConvert=1";
        var body = await GetAsync(url, path, appId, appSecret, token).ConfigureAwait(false);

        var comments = DanmakuParser.Parse(body);
        if (comments.Count == 0)
        {
            throw new DanmakuException("这一集没有弹幕");
        }

        return comments;
    }
}

/// <summary>
/// 弹幕体解析。
///
/// 弹弹play v2 的 <c>/api/v2/comment</c> 现在只回 JSON
/// （<c>{"count":N,"comments":[{"p":"time,mode,color,uid","m":"text"}]}</c>），
/// 老版本回 XML（<c>&lt;i&gt;&lt;d p="time,mode,size,color,…"&gt;text&lt;/d&gt;</c>）。
/// 两种都认：开头是 <c>{</c> 就按 JSON，否则按 XML。
///
/// 之前只认 XML，接口换成 JSON 之后解析出 0 条，表现是「这一集没有弹幕」。
/// </summary>
public static class DanmakuParser
{
    public static List<DanmakuComment> Parse(string body)
    {
        var text = body.TrimStart();
        return text.StartsWith("{", StringComparison.Ordinal)
            ? ParseJson(text)
            : ParseXml(text);
    }

    /// <summary>v2 JSON：<c>p</c> 只有 4 段（时间,模式,颜色,用户），没有字号。</summary>
    private static List<DanmakuComment> ParseJson(string json)
    {
        var comments = new List<DanmakuComment>();

        try
        {
            using var doc = JsonDocument.Parse(json);
            if (!doc.RootElement.TryGetProperty("comments", out var list) ||
                list.ValueKind != JsonValueKind.Array)
            {
                return comments;
            }

            foreach (var item in list.EnumerateArray())
            {
                var raw = item.TryGetProperty("p", out var p) ? p.GetString() : null;
                var text = item.TryGetProperty("m", out var m) ? m.GetString()?.Trim() : null;
                if (raw is null || string.IsNullOrEmpty(text))
                {
                    continue;
                }

                var comment = ParseFields(raw, text);
                if (comment is not null)
                {
                    comments.Add(comment);
                }
            }
        }
        catch (JsonException)
        {
            // 不是合法 JSON 就当成没解析到，交给上层报「这一集没有弹幕」。
        }

        return comments;
    }

    private static List<DanmakuComment> ParseXml(string xml)
    {
        var comments = new List<DanmakuComment>();

        XDocument doc;
        try
        {
            doc = XDocument.Parse(xml);
        }
        catch (Exception)
        {
            return comments;
        }

        foreach (var element in doc.Descendants("d"))
        {
            var raw = element.Attribute("p")?.Value;
            if (raw is null)
            {
                continue;
            }

            var comment = ParseFields(raw, element.Value.Trim());
            if (comment is not null)
            {
                comments.Add(comment);
            }
        }

        return comments;
    }

    /// <summary>
    /// <c>p</c> 字段。XML 是 8 段（时间,模式,字号,颜色,…），JSON 是 4 段
    /// （时间,模式,颜色,用户）—— 段数不同，字号和颜色的位置也不同。
    /// </summary>
    private static DanmakuComment? ParseFields(string raw, string text)
    {
        if (text.Length == 0)
        {
            return null;
        }

        var fields = raw.Split(',');
        if (fields.Length < 4 ||
            !double.TryParse(fields[0], NumberStyles.Float, CultureInfo.InvariantCulture, out var time) ||
            !int.TryParse(fields[1], out var mode))
        {
            return null;
        }

        int size;
        int color;
        if (fields.Length >= 8)
        {
            // XML：字号在 [2]，颜色在 [3]。
            if (!int.TryParse(fields[2], out size) || !int.TryParse(fields[3], out color))
            {
                return null;
            }
        }
        else
        {
            // JSON：没有字号，颜色在 [2]。
            size = 0;
            if (!int.TryParse(fields[2], out color))
            {
                return null;
            }
        }

        return new DanmakuComment(time, mode, size, color, text);
    }
}

/// <summary>弹幕 → ASS。滚动 / 顶部 / 底部三种，按行错开，避免同一秒叠在一起。</summary>
public static class DanmakuAss
{
    private const double Width = 1920;
    private const double Height = 1080;

    /// <summary>全片均匀取样上限：旧的 Take(3000) 把弹幕全堆在片头，后面整段是空的。</summary>
    private const int MaxComments = 1000;

    /// <summary>100% 速度下滚动弹幕的横向像素速度，平均一条约 9 秒划过一屏。</summary>
    private const double BaseScrollVelocity = 260;

    /// <summary>同一条轨道上前后两条滚动弹幕之间至少留的像素空隙。</summary>
    private const double GapWidth = 72;

    /// <summary>排版版本：算法变了就换缓存名，旧缓存不能再被读到。</summary>
    private const int LayoutVersion = 2;

    public static string CacheFolder
    {
        get
        {
            var dir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "dvplayer", "cache", "danmaku");
            Directory.CreateDirectory(dir);
            return dir;
        }
    }

    /// <summary>
    /// 写进缓存目录，返回文件路径。缓存名带区域 / 字号 / 速度：
    /// 任意一项变了就是另一份 ASS，不会读到旧设置的文件。
    /// </summary>
    public static string Write(IReadOnlyList<DanmakuComment> comments, int episodeId,
        int areaPercent = 50, int fontPercent = 100, int speedPercent = 100)
    {
        var area = Math.Clamp(areaPercent, 10, 100);
        var font = Math.Clamp(fontPercent, 70, 150);
        var speed = Math.Clamp(speedPercent, 50, 200);
        var path = Path.Combine(CacheFolder,
            $"DVPlayer-danmaku-{episodeId}-v{LayoutVersion}-a{area}-f{font}-s{speed}.ass");
        var (ass, stats) = Layout(comments, area, font, speed);
        File.WriteAllText(path, ass, new UTF8Encoding(false));
        CleanupOlderCaches(episodeId, path);
        // 密集段落丢了几条、用了多少轨道，写进日志才能区分「丢了」和「还在叠」。
        Trace.Write($"danmaku ass area={area} font={font} speed={speed} " +
                    $"lanes={stats.Lanes} shown={stats.Shown} dropped={stats.Dropped} " +
                    $"file={Path.GetFileName(path)}");
        return path;
    }

    /// <summary>同一集的旧参数文件删掉，别让缓存目录随调设置越积越多。</summary>
    private static void CleanupOlderCaches(int episodeId, string current)
    {
        try
        {
            foreach (var file in Directory.EnumerateFiles(
                         CacheFolder, $"DVPlayer-danmaku-{episodeId}-*.ass"))
            {
                if (!string.Equals(file, current, StringComparison.OrdinalIgnoreCase))
                {
                    File.Delete(file);
                }
            }

            // 0.1.15 之前的名字，没有参数后缀。
            var legacy = Path.Combine(CacheFolder, $"DVPlayer-danmaku-{episodeId}.ass");
            if (File.Exists(legacy))
            {
                File.Delete(legacy);
            }
        }
        catch (Exception)
        {
            // 旧文件被占用 / 没权限不影响本次播放。
        }
    }

    public static string Build(IReadOnlyList<DanmakuComment> comments, int areaPercent = 50,
        int fontPercent = 100, int speedPercent = 100)
        => Layout(comments, areaPercent, fontPercent, speedPercent).Ass;

    /// <summary>自检用：和 ASS 一起返回排版统计（轨道数、显示 / 丢弃条数、每条落点）。</summary>
    public static (string Ass, DanmakuLayoutStats Stats) BuildDetailed(
        IReadOnlyList<DanmakuComment> comments, int areaPercent = 50,
        int fontPercent = 100, int speedPercent = 100)
        => Layout(comments, areaPercent, fontPercent, speedPercent);

    /// <summary>
    /// 统一轨道排版：滚动 / 顶部 / 底部共用同一份轨道。
    ///
    /// 固定弹幕先排（每次占 4 秒），滚动弹幕再绕开这些窗口；
    /// 滚动弹幕按恒定像素速度移动，同一条轨道上前后两条不会追尾。
    /// 轨道占满时丢弃这一条，不再回落到第 0 轨硬叠。
    /// </summary>
    private static (string Ass, DanmakuLayoutStats Stats) Layout(
        IReadOnlyList<DanmakuComment> comments, int areaPercent, int fontPercent,
        int speedPercent)
    {
        var area = Math.Clamp(areaPercent, 10, 100);
        var scale = area / 100.0;
        // 只用画面上方这一条带：B 站的 1/4 / 半屏 / 3/4 / 全屏就是按高度收缩。
        // 区域只收缩可用高度，不再连带缩小字号——字号由单独设置控制，
        // 否则 1/4 屏会把弹幕缩成一半大（用户看到的「过小」就是这个原因）。
        var usableHeight = Height * scale;
        var fontScale = Math.Clamp(fontPercent, 70, 150) / 100.0;
        var lineHeight = (int)Math.Clamp(Math.Round(62 * fontScale), 40, 108);
        var scrollInset = (int)Math.Clamp(Math.Round(30 * scale), 6, 30);

        var sb = new StringBuilder();
        sb.AppendLine("[Script Info]");
        sb.AppendLine("ScriptType: v4.00+");
        sb.AppendLine($"PlayResX: {(int)Width}");
        sb.AppendLine($"PlayResY: {(int)Height}");
        sb.AppendLine("WrapStyle: 2");
        sb.AppendLine("ScaledBorderAndShadow: yes");
        sb.AppendLine();
        sb.AppendLine("[V4+ Styles]");
        sb.AppendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding");
        sb.AppendLine("Style: DM,Microsoft YaHei,48,&H00FFFFFF,&H00FFFFFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2,1,7,0,0,0,1");
        sb.AppendLine();
        sb.AppendLine("[Events]");
        sb.AppendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text");

        var lanes = Math.Max(1,
            (int)((usableHeight - scrollInset - lineHeight * 0.5) / lineHeight));

        // 字号 / 颜色的组合就那么几种，缓存整段 {\fs..\c..}，别让 1000 条各格式化一次。
        var styleCache = new Dictionary<(int Size, int Color), string>();
        var items = new List<(double Start, int Mode, int Size, string Text, string Style)>();
        foreach (var comment in Sample(comments))
        {
            var text = Sanitize(comment.Text);
            if (text.Length == 0)
            {
                continue;
            }

            // 基准字号来自弹幕本身（XML 的 25 → 50）；区域不再参与缩放，
            // 只按用户的字号设置放大 / 缩小。
            var nominal = comment.Size > 0 ? Math.Clamp(comment.Size * 2, 28, 64) : 48;
            var size = (int)Math.Clamp(Math.Round(nominal * fontScale), 20, 100);
            var styleKey = (size, comment.Color);
            if (!styleCache.TryGetValue(styleKey, out var style))
            {
                style = "{\\fs" + size.ToString(CultureInfo.InvariantCulture)
                        + "\\c" + AssColor(comment.Color) + "}";
                styleCache[styleKey] = style;
            }

            items.Add((Math.Max(0, comment.Time), comment.Mode, size, text, style));
        }

        // 固定弹幕优先：先给顶部 / 底部排 4 秒的轨道窗口，滚动弹幕再绕开。
        // 否则密集滚动会一直占满每条轨道，顶部 / 底部弹幕几乎永远轮不到显示。
        var fixedWindows = new List<(double Start, double End)>[lanes];
        for (var i = 0; i < lanes; i++)
        {
            fixedWindows[i] = new List<(double Start, double End)>();
        }

        var events = new List<DanmakuLayoutEvent>();
        var shown = 0;
        var dropped = 0;

        foreach (var item in items)
        {
            if (item.Mode is not (4 or 5))
            {
                continue;
            }

            var isTop = item.Mode == 5;
            var fixedLane = -1;
            for (var i = 0; i < lanes; i++)
            {
                // 顶部从最上面一条往下找，底部从最下面一条往上找：
                // 同一秒的顶 / 底弹幕自然分散在不同行。
                var index = isTop ? i : lanes - 1 - i;
                var windows = fixedWindows[index];
                var freeAt = windows.Count == 0 ? 0 : windows[^1].End;
                if (freeAt <= item.Start)
                {
                    fixedLane = index;
                    break;
                }
            }

            if (fixedLane < 0)
            {
                dropped++;
                continue;
            }

            var end = item.Start + 4;
            var yTop = scrollInset + fixedLane * lineHeight;
            var position = isTop
                ? "{\\an8\\pos(" + (int)(Width / 2) + "," + (int)yTop + ")}"
                : "{\\an2\\pos(" + (int)(Width / 2) + "," + (int)(yTop + lineHeight) + ")}";
            AppendDialogue(sb, item.Start, end, position + item.Text, item.Style);
            events.Add(new DanmakuLayoutEvent(item.Start, end, fixedLane, 0, true, 0));
            fixedWindows[fixedLane].Add((item.Start, end));
            shown++;
        }

        // 滚动弹幕：恒定像素速度（100% 平均约 9 秒一屏，50% 更慢，200% 更快）。
        // 前一条尾巴进屏并留出空隙后，同一条轨道才放下一条；固定弹幕的 4 秒窗口整段避开。
        var velocity = BaseScrollVelocity * Math.Clamp(speedPercent, 50, 200) / 100.0;
        var gap = GapWidth * fontScale;
        var scrollFreeAt = new double[lanes];

        foreach (var item in items)
        {
            if (item.Mode is 4 or 5)
            {
                continue;
            }

            var textWidth = item.Text.Length * item.Size * 0.95;
            // 尾巴完全进屏并留出 gap 之后，才允许下一条进同一条轨道。
            var releaseAfter = (textWidth + gap) / velocity;
            // 整条完全离开左边屏幕的时间。
            var clearAfter = (Width + textWidth) / velocity;
            var end = item.Start + clearAfter;
            var scrollLane = -1;
            for (var lane = 0; lane < lanes; lane++)
            {
                if (scrollFreeAt[lane] > item.Start)
                {
                    continue;
                }

                if (FixedWindowOverlaps(fixedWindows[lane], item.Start, end))
                {
                    continue;
                }

                scrollLane = lane;
                break;
            }

            if (scrollLane < 0)
            {
                dropped++;
                continue;
            }

            var laneY = scrollInset + scrollLane * lineHeight;
            scrollFreeAt[scrollLane] = item.Start + releaseAfter;
            var effect = "{\\move(" + (int)Width + "," + (int)laneY + "," + (int)-textWidth + "," + (int)laneY + ")}";
            AppendDialogue(sb, item.Start, end, effect + item.Text, item.Style);
            events.Add(new DanmakuLayoutEvent(item.Start, end, scrollLane, textWidth, false, velocity));
            shown++;
        }

        return (sb.ToString(), new DanmakuLayoutStats(lanes, shown, dropped, events));
    }

    /// <summary>滚动弹幕的整段轨迹会不会撞上这条轨道上已经排好的固定弹幕。</summary>
    private static bool FixedWindowOverlaps(
        List<(double Start, double End)> windows, double start, double end)
    {
        foreach (var (windowStart, windowEnd) in windows)
        {
            if (windowStart >= end)
            {
                break;
            }

            if (windowEnd > start)
            {
                return true;
            }
        }

        return false;
    }

    /// <summary>
    /// 按时间排序后全片均匀取样，最多 <see cref="MaxComments"/> 条。
    /// 索引严格递增：不重复、时间顺序不变；Count 不够时保留全部。
    /// </summary>
    private static IEnumerable<DanmakuComment> Sample(IReadOnlyList<DanmakuComment> comments)
    {
        if (comments.Count <= MaxComments)
        {
            foreach (var comment in comments.OrderBy(c => c.Time))
            {
                yield return comment;
            }

            yield break;
        }

        var ordered = comments.OrderBy(c => c.Time).ToList();
        for (var i = 0; i < MaxComments; i++)
        {
            yield return ordered[(int)((long)i * ordered.Count / MaxComments)];
        }
    }

    private static void AppendDialogue(StringBuilder sb, double start, double end, string text,
        string style)
        => sb.AppendLine($"Dialogue: 0,{Timestamp(start)},{Timestamp(end)},DM,,0,0,0,,"
                         + style + text);

    private static string Timestamp(double seconds)
    {
        var total = Math.Max(0, seconds);
        var hours = (int)total / 3600;
        var minutes = (int)total % 3600 / 60;
        var secs = total - Math.Floor(total) + (int)total % 60;
        return string.Create(CultureInfo.InvariantCulture, $"{hours}:{minutes:00}:{secs:00.00}");
    }

    /// <summary>ASS 颜色是 &amp;HAABBGGRR。</summary>
    private static string AssColor(int rgb)
    {
        var r = (rgb >> 16) & 0xFF;
        var g = (rgb >> 8) & 0xFF;
        var b = rgb & 0xFF;
        return $"&H00{b:X2}{g:X2}{r:X2}&";
    }

    /// <summary>ASS 的 {} 是样式指令、\ 是转义符；弹幕文本里全换成全角 / 全角斜线。</summary>
    private static string Sanitize(string text) => text
        .Replace("\r", " ")
        .Replace("\n", " ")
        .Replace("{", "｛")
        .Replace("}", "｝")
        .Replace("\\", "／")
        .Trim();
}
