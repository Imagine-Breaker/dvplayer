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
///
/// 绘制路径零克隆：字形几何按（文本, 字体, 字号）缓存一份冻结几何，
/// 每帧只做 PushTransform 平移 + DrawGeometry；画刷 / 描边笔 / 裁剪框
/// 同样缓存复用。每帧每条的分配只剩一个平移变换，几何克隆与新建画刷
/// 的高密度分配（曾达百 MB 级每秒）就此消灭。
/// </summary>
public sealed class DanmakuOverlayElement : FrameworkElement
{
    private DanmakuPlan? _plan;

    /// <summary>排版结果；null = 不画。置空即停帧时钟（关闭态每帧成本归零）。</summary>
    public DanmakuPlan? Plan
    {
        get => _plan;
        set
        {
            _plan = value;
            UpdateClock();
        }
    }

    /// <summary>位置采样（位置 + 墙钟锚点）。</summary>
    public DanmakuPositionSample Sample { get; set; }

    /// <summary>画面比例。</summary>
    public PlayerAspect Aspect { get; set; } = PlayerAspect.Fit;

    /// <summary>视频显示宽高比（0 = 还不知道）。</summary>
    public double VideoAspect { get; set; }

    /// <summary>一串字的几何 + 尺寸缓存：同一句话反复转几何太浪费；
    /// 字号跟着窗口尺寸连续变，按 0.25 DIP 取整做缓存键。几何冻结后
    /// 跨帧共享，绘制时用变换平移，不再克隆。</summary>
    private readonly Dictionary<(string Text, string Font, double Size), CachedText>
        _textCache = new();
    private const int CacheLimit = 2048;

    private readonly record struct CachedText(Geometry Geometry, double Width, double Height);

    /// <summary>填充画刷缓存：键是（颜色, 不透明度）合成的 ARGB，值冻结复用。</summary>
    private readonly Dictionary<int, SolidColorBrush> _brushCache = new();
    private const int BrushCacheLimit = 256;

    /// <summary>描边笔缓存：（宽度, 黑色 alpha）不变就一直复用。</summary>
    private Pen? _strokePen;
    private (double Width, int Alpha) _strokePenKey;

    /// <summary>内容矩形裁剪框：窗口尺寸不变就复用同一个冻结几何。</summary>
    private RectangleGeometry? _clipGeometry;
    private Rect _clipRect = new(double.NaN, double.NaN, double.NaN, double.NaN);

    /// <summary>帧时钟：窗口可见且有排版期间按显示刷新率重画；否则自动停。</summary>
    private bool _renderHooked;
    private bool _loaded;

    protected override void OnInitialized(EventArgs e)
    {
        base.OnInitialized(e);
        Loaded += (_, _) =>
        {
            _loaded = true;
            UpdateClock();
        };
        Unloaded += (_, _) =>
        {
            _loaded = false;
            UnhookClock();
        };
    }

    /// <summary>排版 / 加载状态变化后刷新时钟挂接：有排版且窗口可见才挂。</summary>
    private void UpdateClock()
    {
        if (DanmakuOverlayPolicy.ClockShouldRun(_loaded, _plan is not null))
        {
            HookClock();
        }
        else
        {
            UnhookClock();
        }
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

        dc.PushClip(CachedClip(rect));

        // 描边笔一帧一支就够（宽度与黑色 alpha 全帧恒定），缓存跨帧复用。
        var stroke = plan.StrokeWidth > 0 ? StrokePenFor(outlineWidth, opacity) : null;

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

            var fill = FillFor(ev.Color, opacity);

            // FormattedText 的几何原点在文本左上角（y 向下）：缓存几何不动，
            // 用变换推到落点。几何冻结共享，每帧零克隆。
            dc.PushTransform(new TranslateTransform(x, top));
            if (stroke is not null)
            {
                dc.DrawGeometry(null, stroke, cached.Geometry);
            }

            dc.DrawGeometry(fill, null, cached.Geometry);
            dc.Pop();
        }

        dc.Pop();
    }

    /// <summary>一串字的几何 + 尺寸；缓存复用，几何冻结后直接共享（不克隆）。</summary>
    private CachedText CachedFor(string fontName, string text, double fontSize,
        double pixelsPerDip)
    {
        var key = (text, fontName, fontSize);
        if (_textCache.TryGetValue(key, out var cached))
        {
            return cached;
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
        return made;
    }

    /// <summary>填充画刷：按（颜色, 不透明度）的 ARGB 键缓存，冻结复用。</summary>
    private SolidColorBrush FillFor(int rgb, double opacity)
    {
        var argb = DanmakuOverlayPolicy.FillArgb(rgb, opacity);
        if (_brushCache.TryGetValue(argb, out var brush))
        {
            return brush;
        }

        var made = new SolidColorBrush(Color.FromArgb(
            (byte)(argb >> 24), (byte)(argb >> 16), (byte)(argb >> 8), (byte)argb));
        made.Freeze();
        if (_brushCache.Count >= BrushCacheLimit)
        {
            _brushCache.Clear();
        }

        _brushCache[argb] = made;
        return made;
    }

    /// <summary>描边笔：宽度或 alpha 变了才重建，否则复用同一支冻结笔。</summary>
    private Pen StrokePenFor(double width, double opacity)
    {
        var alpha = (byte)(Math.Clamp(opacity, 0, 1) * 255);
        if (_strokePen is not null && _strokePenKey == (width, alpha))
        {
            return _strokePen;
        }

        var pen = new Pen(FillFor(0x000000, opacity), width);
        pen.Freeze();
        _strokePen = pen;
        _strokePenKey = (width, alpha);
        return pen;
    }

    /// <summary>内容矩形裁剪几何：矩形不变就复用。</summary>
    private Geometry CachedClip(DanmakuContentRect rect)
    {
        var next = new Rect(rect.OffsetX, rect.OffsetY, rect.Width, rect.Height);
        if (_clipGeometry is null || _clipRect != next)
        {
            _clipGeometry = new RectangleGeometry(next);
            _clipGeometry.Freeze();
            _clipRect = next;
        }

        return _clipGeometry;
    }
}