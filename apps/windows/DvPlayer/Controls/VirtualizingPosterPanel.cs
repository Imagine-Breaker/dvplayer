using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace DvPlayer.Controls;

/// <summary>
/// 行式虚拟化面板：Measure 按可用宽算列数分行、返回全部行总高保 extent；
/// Arrange 只排视口内行 ± overscan，带外行不排（WPF 不绘制未 Arrange 的视觉）。
///
/// 视口经祖先 ScrollViewer 获取。滚动时先判可见带是否移动（越行才触发重排）；
/// 重排时逐子元素与上次已排状态比对，目标未变的跳过重复 Arrange——平滑滚动
/// 每次只真正排进出带的行，布局代价与卡片总数无关。
/// 卡片尺寸由 PosterGrid 的 CardWidth/CardHeight/CardSlot DP 驱动，
/// 面板自身只做行列划分与可见性裁剪。
///
/// 已知局限：ItemsControl 的容器生成机制不变——ContentPresenter 仍全量生成，
/// 可视化树节点数不降；降的是 Measure/Arrange/绘制到视口量级。
/// </summary>
public class VirtualizingPosterPanel : Panel
{
    /// <summary>视口外多排的行数，防快滚边缘空白。</summary>
    private const int OverscanRows = 2;

    // 行划分缓存（MeasureOverride 写入，ArrangeOverride 读取）
    private int _columns;
    private double _slotWidth;
    private double _rowHeight;
    private int _totalRows;

    // 已排状态缓存：滚动时视口带只移动一两行，绝大多数子元素目标位置不变，
    // 比对后跳过重复 Arrange。Measure（结构 / 宽度变化）时整体作废。
    private struct ArrangedState
    {
        public bool LaidOut; // 是否已排过（含排到零尺寸）
        public bool Visible; // 目标位置是否在可见带内
        public double X;
        public double Y;
    }

    private ArrangedState[] _arranged = Array.Empty<ArrangedState>();

    // 上次重排的可见带：滚动未越行界时据此跳过重排
    private int _bandFirst = -1;
    private int _bandLast = -1;

    // 滚动监听
    private ScrollViewer? _scrollViewer;
    private bool _scrollHooked;

    protected override Size MeasureOverride(Size availableSize)
    {
        var grid = FindAncestor<PosterGrid>();
        // 与 PosterGrid.Update 的列数下限口径对齐（Math.Max(40, …)），
        // 避免 MinCardWidth 被设得过小时面板与 Update 的列数出现分歧。
        double minCardWidth = Math.Max(40, grid?.MinCardWidth ?? 175);
        double gap = PosterGrid.Gap;

        int columns;
        if (double.IsInfinity(availableSize.Width) || availableSize.Width <= 0)
        {
            columns = 1;
            _slotWidth = minCardWidth + gap;
        }
        else
        {
            columns = Math.Max(1, (int)Math.Floor(availableSize.Width / (minCardWidth + gap)));
            _slotWidth = Math.Floor(availableSize.Width / columns * 100) / 100;
        }

        var constraint = new Size(_slotWidth, double.PositiveInfinity);
        foreach (UIElement child in InternalChildren)
        {
            child.Measure(constraint);
        }

        _rowHeight = InternalChildren.Count > 0
            ? InternalChildren[0].DesiredSize.Height
            : 0;
        _columns = columns;
        _totalRows = InternalChildren.Count > 0
            ? (InternalChildren.Count + columns - 1) / columns
            : 0;

        // 结构 / 宽度变了：行列划分与可见带都按新值重算，已排缓存整体作废
        Array.Clear(_arranged, 0, _arranged.Length);
        _bandFirst = _bandLast = -1;

        EnsureScrollHooked();

        double width = double.IsInfinity(availableSize.Width)
            ? _slotWidth * columns
            : availableSize.Width;
        double height = _totalRows * _rowHeight;
        return new Size(width, height);
    }

    protected override Size ArrangeOverride(Size finalSize)
    {
        if (_columns < 1 || _totalRows < 1 || _rowHeight <= 0)
            return finalSize;

        double viewportTop = 0;
        double viewportBottom = double.PositiveInfinity;

        var sv = _scrollViewer ?? FindAncestor<ScrollViewer>();
        if (sv is not null)
        {
            _scrollViewer = sv;
            viewportTop = sv.VerticalOffset;
            viewportBottom = sv.VerticalOffset + sv.ViewportHeight;
        }

        int firstRow = Math.Max(0, (int)(viewportTop / _rowHeight) - OverscanRows);
        int lastRow = double.IsInfinity(viewportBottom)
            ? _totalRows - 1
            : Math.Min(_totalRows - 1, (int)(viewportBottom / _rowHeight) + OverscanRows);
        _bandFirst = firstRow;
        _bandLast = lastRow;

        var children = InternalChildren;
        if (_arranged.Length < children.Count)
        {
            Array.Resize(ref _arranged, children.Count);
        }

        for (int i = 0; i < children.Count; i++)
        {
            int row = i / _columns;
            bool wantVisible = row >= firstRow && row <= lastRow;

            ref var state = ref _arranged[i];
            if (state.LaidOut && state.Visible == wantVisible
                && (!wantVisible || (state.X == (i % _columns) * _slotWidth
                                     && state.Y == row * _rowHeight)))
            {
                continue;
            }

            if (wantVisible)
            {
                children[i].Arrange(new Rect((i % _columns) * _slotWidth,
                    row * _rowHeight, _slotWidth, _rowHeight));
            }
            else
            {
                children[i].Arrange(new Rect(0, 0, 0, 0));
            }

            state.LaidOut = true;
            state.Visible = wantVisible;
            state.X = (i % _columns) * _slotWidth;
            state.Y = row * _rowHeight;
        }

        return new Size(finalSize.Width, _totalRows * _rowHeight);
    }

    private void EnsureScrollHooked()
    {
        if (_scrollHooked)
            return;

        var sv = FindAncestor<ScrollViewer>();
        if (sv is not null)
        {
            _scrollViewer = sv;
            sv.ScrollChanged += OnScrollChanged;
            _scrollHooked = true;
        }
    }

    private void OnScrollChanged(object sender, ScrollChangedEventArgs e)
    {
        if (_columns < 1 || _rowHeight <= 0)
            return; // 还没量过，首次布局会排全部

        // 可见带没越行界时子元素排布不变，跳过这次重排
        int first = Math.Max(0, (int)(e.VerticalOffset / _rowHeight) - OverscanRows);
        int last = Math.Min(_totalRows - 1,
            (int)((e.VerticalOffset + e.ViewportHeight) / _rowHeight) + OverscanRows);
        if (first == _bandFirst && last == _bandLast)
            return;

        InvalidateArrange();
    }

    private T? FindAncestor<T>() where T : DependencyObject
    {
        DependencyObject? current = VisualTreeHelper.GetParent(this);
        while (current is not null)
        {
            if (current is T match)
                return match;
            current = VisualTreeHelper.GetParent(current);
        }
        return null;
    }
}
