using System;
using System.Windows;
using System.Windows.Controls;

namespace DvPlayer.Controls;

/// <summary>
/// 服务器卡片网格：列数按可用宽度算，列宽均分，行高取这一行最高的卡片。
///
/// 和 macOS 的 `SourcesPage` 一致（`GridItem(.adaptive(minimum: 300))`）：
/// 窗口越宽列越多，卡片跟着变宽，不再固定 320。卡片模板不要再写宽度和间距，
/// 由这里统一给（<see cref="Gap"/>）。
/// </summary>
public class ServerGrid : Panel
{
    /// <summary>卡片最小宽度：放不下就减一列。</summary>
    public static readonly DependencyProperty MinCardWidthProperty = DependencyProperty.Register(
        nameof(MinCardWidth), typeof(double), typeof(ServerGrid),
        new PropertyMetadata(300d, OnLayoutChanged));

    /// <summary>卡片之间的横向 / 纵向间距。</summary>
    public static readonly DependencyProperty GapProperty = DependencyProperty.Register(
        nameof(Gap), typeof(double), typeof(ServerGrid),
        new PropertyMetadata(16d, OnLayoutChanged));

    public double MinCardWidth
    {
        get => (double)GetValue(MinCardWidthProperty);
        set => SetValue(MinCardWidthProperty, value);
    }

    public double Gap
    {
        get => (double)GetValue(GapProperty);
        set => SetValue(GapProperty, value);
    }

    private static void OnLayoutChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
        => ((ServerGrid)d).InvalidateMeasure();

    protected override Size MeasureOverride(Size availableSize)
    {
        var (columns, cardWidth) = Metrics(availableSize.Width);
        double total = 0;
        double rowHeight = 0;
        var inRow = 0;

        foreach (UIElement child in InternalChildren)
        {
            child.Measure(new Size(cardWidth, double.PositiveInfinity));
            rowHeight = Math.Max(rowHeight, child.DesiredSize.Height);

            if (++inRow == columns)
            {
                total += rowHeight + Gap;
                rowHeight = 0;
                inRow = 0;
            }
        }

        if (inRow > 0)
        {
            total += rowHeight;
        }

        var width = double.IsInfinity(availableSize.Width) ? cardWidth : availableSize.Width;
        return new Size(width, total);
    }

    protected override Size ArrangeOverride(Size finalSize)
    {
        var (columns, cardWidth) = Metrics(finalSize.Width);
        double y = 0;
        var index = 0;

        while (index < InternalChildren.Count)
        {
            var end = Math.Min(index + columns, InternalChildren.Count);
            double rowHeight = 0;
            for (var i = index; i < end; i++)
            {
                rowHeight = Math.Max(rowHeight, InternalChildren[i].DesiredSize.Height);
            }

            for (var i = index; i < end; i++)
            {
                var x = (i - index) * (cardWidth + Gap);
                InternalChildren[i].Arrange(new Rect(x, y, cardWidth, rowHeight));
            }

            y += rowHeight + Gap;
            index = end;
        }

        var height = InternalChildren.Count == 0 ? 0 : Math.Max(0, y - Gap);
        return new Size(finalSize.Width, height);
    }

    /// <summary>列数与每列宽度：`floor((宽 + 间距) / (最小宽 + 间距))`。</summary>
    private (int Columns, double Width) Metrics(double available)
    {
        var min = Math.Max(120, MinCardWidth);
        var gap = Math.Max(0, Gap);
        if (double.IsInfinity(available) || available <= 0)
        {
            return (1, min);
        }

        var columns = Math.Max(1, (int)Math.Floor((available + gap) / (min + gap)));
        var width = (available - gap * (columns - 1)) / columns;
        return (columns, Math.Max(0, width));
    }
}
