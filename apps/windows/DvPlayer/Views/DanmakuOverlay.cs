using System.Globalization;
using System.Windows;
using System.Windows.Media;
using DvPlayer.Player;

namespace DvPlayer.Views;

/// <summary>
/// 弹幕覆盖层：按 <see cref="DanmakuPlan"/> 在视频上层直接画，显示帧率刷新，
/// 两次位置上报之间按锚点外推（口径与 macOS / Android 一致）。
///
/// 不再交给 libass 合成进视频帧：节奏跟显示刷新走，暂停 / seek / 倍速
/// 都不跳。只画在内容矩形里，超出部分裁掉（滚动弹幕从矩形外进出）。
/// </summary>
public sealed class DanmakuOverlayElement : FrameworkElement
{
    /// <summary>排版结果；null = 不画。</summary>
    public DanmakuPlan? Plan { get; set; }

    /// <summary>位置采样（位置 + 墙钟锚点）。</summary>
    public DanmakuPositionSample Sample { get; set; }

    /// <summary>画面比例。</summary>
    public PlayerAspect Aspect { get; set; } = PlayerAspect.Fit;

    /// <summary>视频显示宽高比（0 = 还不知道）。</summary>
    public double VideoAspect { get; set; }

    /// <summary>一串字的几何 + 尺寸缓存：同一句话反复转几何太浪费；
    /// 字号跟着窗口尺寸连续变，按 0.25 DIP 取整做缓存键。</summary>
    private readonly Dictionary<(string Text, string Font, double Size), CachedText>
        _textCache = new();
    private const int CacheLimit = 2048;

    private readonly record struct CachedText(Geometry Geometry, double Width, double Height);

    /// <summary>帧时钟：窗口可见期间按显示刷新率重画；不可见时自动停。</summary>
    private bool _renderHooked;

    protected override void OnInitialized(EventArgs e)
    {
        base.OnInitialized(e);
        Loaded += (_, _) => HookClock();
        Unloaded += (_, _) => UnhookClock();
    }

    private void HookClock()
    {
        if (_renderHooked)
        {
            return;
        }

        _renderHooked = true;
        CompositionTarget.Rendering += OnRendering;
    }

    private void UnhookClock()
    {
        if (!_renderHooked)
        {
            return;
        }

        _renderHooked = false;
        CompositionTarget.Rendering -= OnRendering;
    }

    private void OnRendering(object? sender, EventArgs e)
    {
        // 暂停时画面静止，不必重画；位置采样变了由 Refresh 主动踢一脚。
        if (!Sample.Paused)
        {
            InvalidateVisual();
        }
    }

    /// <summary>换排版 / 换采样 / 暂停恢复时主动重画（暂停期间也靠它刷一次）。</summary>
    public void Refresh() => InvalidateVisual();

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);
        var plan = Plan;
        if (plan is null || ActualWidth <= 1 || ActualHeight <= 1)
        {
            return;
        }

        var rect = DanmakuRect.Content(ActualWidth, ActualHeight, Aspect, VideoAspect);
        if (rect.Width <= 1 || rect.Height <= 1)
        {
            return;
        }

        var scale = rect.Height / 1080.0;
        // 锚点还没打点（刚起播 / 刚换集）：不外推，按上报位置画。
        var seconds = Sample.Paused || Sample.StampedAtMs <= 0
            ? Sample.Position
            : Sample.Position + DanmakuInterpolation.ElapsedMs(
                Sample.StampedAtMs, DanmakuPositionSample.NowMs(), Sample.Speed) / 1000.0;

        var opacity = Math.Clamp(plan.Opacity, 0, 1);
        // 描边以字形轮廓为中心，可见外描边是宽度的一半；和 macOS / Android 同口径。
        var outlineWidth = 2.0 * plan.StrokeWidth * scale;
        var fontName = DanmakuAss.UiFontName(plan.Font);
        var pixelsPerDip = VisualTreeHelper.GetDpi(this).PixelsPerDip;

        dc.PushClip(new RectangleGeometry(new Rect(rect.OffsetX, rect.OffsetY,
            rect.Width, rect.Height)));

        foreach (var ev in plan.Events)
        {
            if (seconds < ev.Start || seconds > ev.End)
            {
                continue;
            }

            // 字号跟着窗口尺寸连续变，按 0.25 DIP 取整做缓存键。
            var fontSize = Math.Round(ev.Size * scale * 4) / 4;
            if (fontSize < 1)
            {
                continue;
            }

            var cached = CachedFor(fontName, ev.Text, fontSize, pixelsPerDip);
            double x;
            double top;
            switch (ev.Mode)
            {
                case 5:
                    // 顶部：文本顶边贴轨道顶边，水平按实际字宽居中（同 \an8）。
                    x = rect.Width / 2 - cached.Width / 2;
                    top = ev.Y * scale;
                    break;
                case 4:
                    // 底部：文本底边贴轨道底边（同 \an2），水平居中。
                    x = rect.Width / 2 - cached.Width / 2;
                    top = (ev.Y + plan.LineHeight) * scale - cached.Height;
                    break;
                default:
                    // 滚动：沿用排版的估算宽度做终点；顶边贴轨道顶边。
                    var estimated = ev.TextWidth * scale;
                    var progress = Math.Clamp(
                        (seconds - ev.Start) / Math.Max(ev.End - ev.Start, 0.001), 0, 1);
                    x = rect.Width - (rect.Width + estimated) * progress;
                    top = ev.Y * scale;
                    break;
            }

            var color = Color.FromRgb(
                (byte)((ev.Color >> 16) & 0xFF),
                (byte)((ev.Color >> 8) & 0xFF),
                (byte)(ev.Color & 0xFF));
            var fill = new SolidColorBrush(Color.FromArgb(
                (byte)(opacity * 255), color.R, color.G, color.B));
            fill.Freeze();

            // FormattedText 的几何原点在文本左上角（y 向下），平移到落点即可。
            var geometry = cached.Geometry.Clone();
            geometry.Transform = new TranslateTransform(x, top);

            if (plan.StrokeWidth > 0)
            {
                var pen = new Pen(new SolidColorBrush(Color.FromArgb(
                    (byte)(opacity * 255), 0, 0, 0)), outlineWidth);
                pen.Freeze();
                dc.DrawGeometry(null, pen, geometry);
            }

            dc.DrawGeometry(fill, null, geometry);
        }

        dc.Pop();
    }

    /// <summary>一串字的几何 + 尺寸；缓存复用，返回可写的几何副本。</summary>
    private CachedText CachedFor(string fontName, string text, double fontSize,
        double pixelsPerDip)
    {
        var key = (text, fontName, fontSize);
        if (_textCache.TryGetValue(key, out var cached))
        {
            return cached with { Geometry = cached.Geometry.Clone() };
        }

        var ft = new FormattedText(text, CultureInfo.GetCultureInfo("zh-CN"),
            FlowDirection.LeftToRight,
            new Typeface(new FontFamily(fontName), FontStyles.Normal, FontWeights.Normal,
                FontStretches.Normal),
            fontSize, Brushes.Black, pixelsPerDip);
        var made = new CachedText(ft.BuildGeometry(new Point(0, 0)),
            ft.WidthIncludingTrailingWhitespace, ft.Height);
        made.Geometry.Freeze();
        if (_textCache.Count >= CacheLimit)
        {
            _textCache.Clear();
        }

        _textCache[key] = made;
        return made with { Geometry = made.Geometry.Clone() };
    }
}